package com.example.wardrobe

import android.os.Bundle
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.model.WardrobeState
import com.example.wardrobe.viewmodel.MainViewModel
import com.example.wardrobe.viewmodel.MainViewModel.Destination
import com.example.wardrobe.viewmodel.MainViewModel.Target
import com.example.wardrobe.ui.ItemDetailFragment
import com.example.wardrobe.ui.ItemEditorFragment
import com.example.wardrobe.ui.ImageRecognitionFragment
import com.example.wardrobe.ui.TailPlanFragment
import com.example.wardrobe.ui.SceneFragment
import com.example.wardrobe.ui.MyFragment
import com.example.wardrobe.ui.WardrobeFragment
import com.example.wardrobe.ui.NewEntryBottomSheetFragment
import com.google.android.material.bottomnavigation.BottomNavigationView

class MainActivity : AppCompatActivity() {
    private val model by lazy { ViewModelProvider(this)[MainViewModel::class.java] }
    val currentState: WardrobeState get() = model.state

    fun whenReady(owner: LifecycleOwner, action: () -> Unit) {
        if (model.updates.value != null) {
            action()
            return
        }
        model.updates.observe(owner, object : Observer<WardrobeState> {
            override fun onChanged(value: WardrobeState) {
                model.updates.removeObserver(this)
                action()
            }
        })
    }

    private lateinit var navigation: BottomNavigationView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
        navigation = findViewById(R.id.bottom_navigation)
        if (savedInstanceState == null) model.retryFailedOpen()
        if (model.updates.value == null) {
            val container = findViewById<FrameLayout>(R.id.page_container)
            val loading = ProgressBar(this).apply { contentDescription = "正在读取衣柜" }
            container.addView(loading, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            whenReady(this) { container.removeView(loading) }
        }
        model.loadError.observe(this) { readError ->
            if (readError == null) return@observe
            MaterialAlertDialogBuilder(this)
                .setTitle("暂时无法读取衣柜")
                .setMessage("原有数据已保留，请勿清除应用数据。\n" + (readError.message ?: "读取失败"))
                .setCancelable(false)
                .setPositiveButton("关闭") { _, _ -> finish() }
                .show()
        }
        supportFragmentManager.setFragmentResultListener(NewEntryBottomSheetFragment.RESULT_ACTION, this) { _, result ->
            val id = result.getString("wardrobeId") ?: return@setFragmentResultListener
            val action = result.getString("action")
            if (action !in listOf("normal", "recognition") || supportFragmentManager.isStateSaved)
                return@setFragmentResultListener
            whenReady(this) {
                if (!model.hasWardrobe(id)) {
                    toast("这个衣柜已不存在，请重新选择")
                    return@whenReady
                }
                if (supportFragmentManager.isStateSaved) return@whenReady
                (supportFragmentManager.findFragmentByTag(NewEntryBottomSheetFragment.TAG) as? NewEntryBottomSheetFragment)?.dismiss()
                leaveEditor(Destination(if (action == "normal") Target.EDIT else Target.RECOGNITION, id))
            }
        }
        supportFragmentManager.setFragmentResultListener(NewEntryBottomSheetFragment.RESULT_WARDROBE, this) { _, result ->
            val page = supportFragmentManager.findFragmentById(R.id.page_container)
            if (page is WardrobeFragment || page is ItemEditorFragment)
                page.childFragmentManager.setFragmentResult(NewEntryBottomSheetFragment.RESULT_WARDROBE, result)
        }
        navigation.setOnItemSelectedListener { item ->
            if (model.updates.value == null) return@setOnItemSelectedListener false
            when (item.itemId) {
                R.id.nav_new -> {
                    if (!supportFragmentManager.isStateSaved &&
                        supportFragmentManager.findFragmentByTag(NewEntryBottomSheetFragment.TAG) == null) {
                        val current = supportFragmentManager.findFragmentById(R.id.page_container)
                        val page = current as? WardrobeFragment
                        if (page != null && !page.readyForAction()) return@setOnItemSelectedListener false
                        val sourceId = page?.displayedWardrobeId ?: (current as? SceneFragment)?.displayedWardrobeId
                        NewEntryBottomSheetFragment.newInstance(sourceId ?: model.selectedWardrobeId)
                            .show(supportFragmentManager, NewEntryBottomSheetFragment.TAG)
                    }
                    false
                }
                R.id.nav_wardrobes -> { leaveEditor(Destination(Target.WARDROBES)); false }
                R.id.nav_plan -> { leaveEditor(Destination(Target.PLAN)); false }
                R.id.nav_scene -> { leaveEditor(Destination(Target.SCENE)); false }
                R.id.nav_my -> { leaveEditor(Destination(Target.MY)); false }
                else -> false
            }
        }
        onBackPressedDispatcher.addCallback(this) {
            if (model.updates.value == null) {
                // A restored editor (possibly behind the camera page) still has unsaved input.
                val page = supportFragmentManager.findFragmentById(R.id.page_container)
                if (page is WardrobeFragment && supportFragmentManager.backStackEntryCount == 0) finish()
                else toast("正在读取衣柜，请稍候")
                return@addCallback
            }
            leaveEditor(Destination(Target.BACK))
        }
        if (savedInstanceState == null) showWardrobes()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        // Called before child controls receive a touch. Never intercept their clicks or drags.
        (supportFragmentManager.findFragmentById(R.id.page_container) as? TailPlanFragment)?.cancelScrollRestore()
    }

    private fun leaveEditor(destination: Destination) {
        when (val page = supportFragmentManager.findFragmentById(R.id.page_container)) {
            is ItemEditorFragment -> {
                if (!page.savingDraftNavigation) model.draftDestination = destination
                page.requestLeave { navigate(destination) }
            }
            is ImageRecognitionFragment -> page.requestLeave { navigate(destination) }
            else -> navigate(destination)
        }
    }

    // A configuration change invalidates the editor's original Activity callback.
    internal fun finishDraftNavigation() = navigate(model.draftDestination ?: Destination(Target.BACK))

    private fun navigate(destination: Destination) {
        if (supportFragmentManager.isStateSaved) return
        model.draftDestination = null
        when (destination.target) {
            Target.WARDROBES -> showWardrobes()
            Target.MY -> showMy()
            Target.PLAN -> showPlan()
            Target.SCENE -> showScene()
            Target.EDIT -> showEditor(wardrobeId = destination.wardrobeId)
            Target.RECOGNITION -> showRecognition(wardrobeId = destination.wardrobeId)
            Target.BACK -> {
                if (supportFragmentManager.backStackEntryCount > 0) {
                    supportFragmentManager.popBackStackImmediate()
                } else if (supportFragmentManager.findFragmentById(R.id.page_container).let { it is MyFragment || it is TailPlanFragment || it is SceneFragment }) {
                    showWardrobes()
                } else {
                    finish()
                }
            }
        }
    }

    private fun replace(fragment: Fragment, backStack: Boolean = false) {
        if (supportFragmentManager.isStateSaved) return
        val transaction = supportFragmentManager.beginTransaction()
            .replace(R.id.page_container, fragment)
        if (backStack) transaction.addToBackStack(null)
        transaction.commit()
        supportFragmentManager.executePendingTransactions()
    }

    fun showWardrobes() {
        supportFragmentManager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        replace(WardrobeFragment.newInstance())
        navigation.menu.findItem(R.id.nav_wardrobes).isChecked = true
    }

    fun showCloset(id: String) {
        if (navigation.selectedItemId == R.id.nav_scene &&
            supportFragmentManager.findFragmentById(R.id.page_container) is ItemDetailFragment &&
            supportFragmentManager.popBackStackImmediate()) return
        supportFragmentManager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        replace(WardrobeFragment.newInstance(id))
        navigation.menu.findItem(R.id.nav_wardrobes).isChecked = true
    }

    fun showItem(id: String) {
        val current = supportFragmentManager.findFragmentById(R.id.page_container)
        if (current is ItemEditorFragment) supportFragmentManager.popBackStackImmediate()
        val isDetail = supportFragmentManager.findFragmentById(R.id.page_container) is ItemDetailFragment
        replace(ItemDetailFragment.newInstance(id), !isDetail)
    }

    fun showEditor(
        itemId: String? = null,
        wardrobeId: String? = null,
        draftId: String? = null,
        copyFromId: String? = null
    ) {
        replace(ItemEditorFragment.newInstance(itemId, wardrobeId ?: model.selectedWardrobeId, draftId, copyFromId), true)
    }

    fun showRecognition(wardrobeId: String? = null, photoName: String? = null, fromEditor: Boolean = false) {
        replace(ImageRecognitionFragment.newInstance(wardrobeId ?: model.selectedWardrobeId, photoName, fromEditor), true)
    }

    fun showEditorFromImage(wardrobeId: String?, result: Bundle) {
        supportFragmentManager.popBackStackImmediate()
        val editor = ItemEditorFragment.newInstance(wardrobeId = wardrobeId ?: model.selectedWardrobeId)
        editor.arguments?.putBundle("imageInfo", Bundle(result))
        replace(editor, true)
    }

    private fun showPlan() {
        supportFragmentManager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        replace(TailPlanFragment())
        navigation.menu.findItem(R.id.nav_plan).isChecked = true
    }

    private fun showScene() {
        supportFragmentManager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        if (supportFragmentManager.findFragmentById(R.id.page_container) !is SceneFragment) replace(SceneFragment())
        navigation.menu.findItem(R.id.nav_scene).isChecked = true
    }

    private fun showMy() {
        supportFragmentManager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        replace(MyFragment())
        navigation.menu.findItem(R.id.nav_my).isChecked = true
    }

    fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
