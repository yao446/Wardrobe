package com.example.wardrobe

import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.SystemClock
import android.widget.AbsListView
import android.widget.GridView
import android.widget.ImageView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.model.WardrobeItem
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in with -e verifyWardrobe true. Reads the displayed wardrobe, never creates test records. */
@RunWith(AndroidJUnit4::class)
class WardrobeDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun waitUntil(label: String, ready: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12000
        while (!ready()) {
            if (SystemClock.elapsedRealtime() > deadline) fail(label)
            SystemClock.sleep(40)
        }
    }

    @Test fun visibleCoversReturnAfterFastFlingsAndRecreation() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("verifyWardrobe") == "true")
        val seen = mutableSetOf<String>()
        var checks = 0
        var count = 0
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            fun waitForGrid() = waitUntil("衣柜网格未显示") {
                var ready = false
                screen.onActivity { activity ->
                    val grid = activity.findViewById<GridView>(R.id.wardrobe_grid)
                    ready = grid != null && grid.isShown && grid.childCount > 0 && grid.count > grid.childCount
                    if (ready) count = grid.count
                }
                ready
            }

            fun checkEdge(bottom: Boolean, middle: Boolean = false) {
                val direction = if (bottom) 1 else -1
                waitUntil("滑动未到达目标边缘 bottom=$bottom") {
                    var reached = false
                    screen.onActivity { activity ->
                        val grid = activity.findViewById<GridView>(R.id.wardrobe_grid)
                        reached = grid.childCount > 0 && if (middle) {
                            grid.firstVisiblePosition <= count / 2 && grid.lastVisiblePosition >= count / 2
                        } else !grid.canScrollList(direction)
                    }
                    reached
                }
                waitUntil("停止后照片未完成回填 bottom=$bottom") {
                    var complete = false
                    screen.onActivity { activity ->
                        val grid = activity.findViewById<GridView>(R.id.wardrobe_grid)
                        if (grid.childCount == 0 || (!middle && grid.canScrollList(direction))) return@onActivity
                        val store = ImageStore(activity)
                        var verified = 0
                        for (i in 0 until grid.childCount) {
                            val position = grid.firstVisiblePosition + i
                            val item = grid.getItemAtPosition(position) as WardrobeItem
                            val name = item.photos.firstOrNull() ?: continue
                            val photo = grid.getChildAt(i).findViewById<ImageView>(R.id.item_photo)
                            assertTrue("可见卡片绑定了错误的照片", photo.tag == name)
                            val displayed = (photo.drawable as? BitmapDrawable)?.bitmap ?: return@onActivity
                            // A drawable alone can be a placeholder. Check against the exact cache key.
                            val probe = ImageView(activity)
                            store.loadThumbnail(name, probe, maxOf(photo.layoutParams.height, grid.columnWidth))
                            val expected = (probe.drawable as? BitmapDrawable)?.bitmap
                            store.clear(probe)
                            if (expected !== displayed) return@onActivity
                            seen.add(item.id)
                            verified++
                        }
                        complete = verified > 0
                        if (complete) checks += verified
                    }
                    complete
                }
            }

            waitForGrid()
            checkEdge(false)
            repeat(12) { pass ->
                val bottom = pass % 2 == 0
                val idle = java.util.concurrent.CountDownLatch(1)
                screen.onActivity {
                    val grid = it.findViewById<GridView>(R.id.wardrobe_grid)
                    grid.setOnScrollListener(object : AbsListView.OnScrollListener {
                        override fun onScroll(v: AbsListView, first: Int, visible: Int, total: Int) = Unit
                        override fun onScrollStateChanged(v: AbsListView, state: Int) {
                            if (state == AbsListView.OnScrollListener.SCROLL_STATE_IDLE) idle.countDown()
                        }
                    })
                    grid.fling(if (bottom) 18000 else -18000)
                }
                assertTrue("第 ${pass + 1} 次快速滑动未停止", idle.await(8, java.util.concurrent.TimeUnit.SECONDS))
                screen.onActivity {
                    val grid = it.findViewById<GridView>(R.id.wardrobe_grid)
                    grid.setOnScrollListener(null)
                    instrumentation.sendStatus(2, Bundle().apply {
                        putString("stream", "Pass ${pass + 1} rows=${grid.firstVisiblePosition}..${grid.lastVisiblePosition}\n")
                    })
                }
                checkEdge(bottom)
            }
            screen.onActivity { it.findViewById<GridView>(R.id.wardrobe_grid).setSelection(count / 2) }
            checkEdge(false, middle = true)
            screen.onActivity { it.findViewById<GridView>(R.id.wardrobe_grid).setSelection(0) }
            checkEdge(false)
            screen.recreate()
            waitForGrid()
            checkEdge(false)
        }
        instrumentation.sendStatus(2, Bundle().apply {
            putString("stream", "Grid flings=12, recreation=1, items=$count, distinct covers=${seen.size}, verified bindings=$checks\n")
        })
    }
}
