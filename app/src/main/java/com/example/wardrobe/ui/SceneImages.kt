package com.example.wardrobe.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.appcompat.widget.AppCompatImageView
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.data.LatestTask
import kotlin.math.abs

/** Main-thread bindings. Keep only the visible scene and its immediate neighbours. */
internal class SceneImages(context: Context, private val onReady: () -> Unit) {
    private val app = context.applicationContext
    private val store = ImageStore(app)
    private val edge = if (Runtime.getRuntime().maxMemory() <= 128L * 1024 * 1024) 384 else 600
    private val ready = mutableMapOf<String, Bitmap>()
    private val failed = mutableSetOf<String>()
    private val active = mutableMapOf<String, Request>()
    private var wanted: Set<String> = emptySet()
    private var closed = false

    fun request(names: List<String>) {
        if (closed) return
        wanted = names.asSequence().filter { it.isNotBlank() }.distinct().take(16).toCollection(linkedSetOf())
        ready.keys.retainAll(wanted)
        failed.retainAll(wanted)
        active.keys.filterNot { it in wanted }.forEach { active.remove(it)?.cancel() }
        pump()
    }

    fun get(name: String?): Bitmap? = if (name == null) null else ready[name]

    fun close() {
        closed = true
        active.values.forEach { it.cancel() }
        active.clear()
        ready.clear()
        failed.clear()
        wanted = emptySet()
    }

    private fun pump() {
        while (!closed && active.size < 2) {
            val name = wanted.firstOrNull { it !in ready && it !in active && it !in failed } ?: break
            val request = Request(name)
            active[name] = request
            store.loadThumbnail(name, request.target, edge)
        }
    }

    private inner class Request(private val name: String) {
        private val task = LatestTask<Bitmap>()

        // Use the store's bounded decoder and EXIF handling. Only the bitmap goes to the canvas.
        val target = object : AppCompatImageView(app) {
            override fun setImageResource(resId: Int) {
                if (resId == android.R.drawable.stat_notify_error) finish(null)
            }

            override fun setImageBitmap(bitmap: Bitmap?) {
                if (bitmap == null || active[name] !== this@Request) return
                store.clear(this)
                task.submit({ cutout(bitmap) }, ::finish)
            }
        }

        fun cancel() {
            store.clear(target)
            task.cancel()
        }

        private fun finish(bitmap: Bitmap?) {
            if (closed || active[name] !== this) return
            active.remove(name)
            if (bitmap == null) failed.add(name) else ready[name] = bitmap
            pump()
            onReady()
        }
    }

    private fun cutout(source: Bitmap): Bitmap {
        try {
            val w = source.width
            val h = source.height
            val pixels = IntArray(w * h)
            source.getPixels(pixels, 0, w, 0, 0, w, h)
            val transparent = source.hasAlpha() && pixels.any { it ushr 24 != 255 }
            if (!transparent && !SceneMatte.remove(pixels, w, h)) return source
            var left = w
            var right = -1
            var top = h
            var bottom = -1
            for (y in 0 until h) for (x in 0 until w) {
                if (pixels[y * w + x] ushr 24 == 0) continue
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = y
            }
            if (right < left) return source
            val width = right - left + 1
            val height = bottom - top + 1
            if (transparent) return Bitmap.createBitmap(source, left, top, width, height)
            return Bitmap.createBitmap(pixels, top * w + left, w, width, height, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            return source
        } catch (_: RuntimeException) {
            return source
        }
    }
}

/** Conservative edge-connected background removal. The input stays intact on every rejection. */
internal object SceneMatte {
    fun remove(pixels: IntArray, width: Int, height: Int): Boolean {
        if (width < 8 || height < 8 || width.toLong() * height != pixels.size.toLong()) return false
        if (pixels.any { it ushr 24 != 255 }) return false

        val border = IntArray(2 * (width + height - 2))
        var n = 0
        for (x in 0 until width) {
            border[n++] = x
            border[n++] = pixels.size - width + x
        }
        for (y in 1 until height - 1) {
            border[n++] = y * width
            border[n++] = (y + 1) * width - 1
        }

        fun median(shift: Int): Int {
            val channel = IntArray(n) { (pixels[border[it]] ushr shift) and 255 }
            channel.sort()
            return channel[n / 2]
        }
        val red = median(16)
        val green = median(8)
        val blue = median(0)
        fun distance(color: Int) = maxOf(abs(((color ushr 16) and 255) - red),
            abs(((color ushr 8) and 255) - green), abs((color and 255) - blue))

        val deviation = IntArray(n) { distance(pixels[border[it]]) }
        deviation.sort()
        val noise = deviation[n * 9 / 10]
        if (noise > 14 || deviation[n * 19 / 20] > 24) return false
        // Compare against the fixed border colour, never a drifting neighbour on a white garment.
        val tolerance = (noise + 5).coerceAtMost(17)
        val background = BooleanArray(pixels.size)
        val queue = IntArray(pixels.size)
        var tail = 0
        fun visit(index: Int) {
            if (!background[index] && distance(pixels[index]) <= tolerance) {
                background[index] = true
                queue[tail++] = index
            }
        }
        for (index in border) visit(index)
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            if (i % width > 0) visit(i - 1)
            if (i % width < width - 1) visit(i + 1)
            if (i >= width) visit(i - width)
            if (i < pixels.size - width) visit(i + width)
        }

        val foreground = pixels.size - tail
        if (foreground < pixels.size * 0.06 || tail < pixels.size * 0.07) return false
        var contrast = 0
        var fringe = 0
        for (i in pixels.indices) {
            if (background[i]) continue
            if (distance(pixels[i]) >= tolerance + 22) contrast++
            if ((i % width > 0 && background[i - 1]) ||
                (i % width < width - 1 && background[i + 1]) ||
                (i >= width && background[i - width]) ||
                (i < pixels.size - width && background[i + width])) {
                // Reuse the flood queue to collect only the one-pixel foreground contour.
                queue[fringe++] = i
            }
        }
        if (contrast < foreground * 0.10 || fringe > (width + height) * 6) return false

        for (i in pixels.indices) if (background[i]) pixels[i] = 0
        for (j in 0 until fringe) {
            val i = queue[j]
            val alpha = ((distance(pixels[i]) - tolerance) * 14).coerceIn(48, 255)
            pixels[i] = (pixels[i] and 0x00ffffff) or (alpha shl 24)
        }
        return true
    }
}
