package com.example.wardrobe.ui

import android.app.Application
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.R
import com.example.wardrobe.data.ImageStore
import java.util.concurrent.Executors

class ImagePreviewDialogFragment : DialogFragment() {
    private val model: PreviewModel by lazy { ViewModelProvider(this)[PreviewModel::class.java] }
    val currentSource: String get() = model.currentSource
    private val documentLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.completePicker(it.resultCode, it.data?.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model.initialize(requireArguments().getString(ARG_NAME).orEmpty(), requireArguments().getBoolean(ARG_MAIN))
        isCancelable = model.state.value?.working != true
        childFragmentManager.setFragmentResultListener(ImageCropDialogFragment.RESULT_KEY, this) { _, result ->
            val source = result.getString("source") ?: return@setFragmentResultListener
            val name = result.getString("name") ?: return@setFragmentResultListener
            if (model.replaceFromCrop(source, name)) {
                parentFragmentManager.setFragmentResult(RESULT_REPLACE, Bundle().apply {
                    putString("source", source); putString("name", name)
                })
            }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?) = Dialog(requireContext(), theme).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCanceledOnTouchOutside(false)
        window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(BACKGROUND)
        }
        root.addView(TextView(context).apply {
            text = "照片预览"; textSize = 18f; setTextColor(WardrobeUi.ink)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER; setPadding(dp(20), dp(16), dp(20), dp(12))
        })
        val photo = ImageView(context).apply {
            contentDescription = "收藏照片"; scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true; setPadding(dp(10), 0, dp(10), dp(14))
        }
        root.addView(photo, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(10), dp(8), dp(12))
            background = GradientDrawable().apply {
                setColor(WardrobeUi.soft)
                val r = dp(24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        val status = TextView(context).apply {
            textSize = 13f; setTextColor(WardrobeUi.muted); gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), dp(8)); visibility = View.GONE
        }
        bar.addView(status)
        val main = actionButton("设为主图", R.drawable.ic_check, true)
        val edit = actionButton("编辑", R.drawable.ic_edit)
        val save = actionButton("保存图片", R.drawable.ic_save)
        val close = actionButton("关闭", R.drawable.ic_close)
        val buttons = listOf(main, edit, save, close)
        val columns = if (resources.configuration.fontScale > 1.2f || resources.configuration.screenWidthDp < 360) 2 else 4
        buttons.chunked(columns).forEach { group ->
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            group.forEach { row.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }) }
            bar.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(bar)
        main.setOnClickListener {
            if (model.markMain()) parentFragmentManager.setFragmentResult(RESULT_MAIN,
                Bundle().apply { putString("name", model.currentSource) })
        }
        edit.setOnClickListener {
            if (childFragmentManager.isStateSaved || childFragmentManager.findFragmentByTag("image_crop") != null)
                return@setOnClickListener
            model.beginCrop()?.let { ImageCropDialogFragment.newInstance(it).show(childFragmentManager, "image_crop") }
        }
        save.setOnClickListener { model.save() }
        close.setOnClickListener {
            if (model.state.value?.working != true && !parentFragmentManager.isStateSaved) dismiss()
        }
        root.tag = PreviewViews(photo, main, buttons, status)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
        }
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val views = view.tag as PreviewViews
        var loaded: String? = null
        model.state.observe(viewLifecycleOwner) { state ->
            isCancelable = !state.working
            views.buttons.forEach { it.isEnabled = !state.working; it.alpha = if (it.isEnabled) 1f else 0.5f }
            views.main.text = if (state.isMain) "已是主图" else "设为主图"
            views.main.isEnabled = !state.working && !state.isMain
            views.main.alpha = if (views.main.isEnabled) 1f else 0.6f
            views.status.text = when {
                state.busy -> "正在保存图片…"
                state.picking -> "请选择图片保存位置"
                else -> ""
            }
            views.status.visibility = if (state.working) View.VISIBLE else View.GONE
            if (state.source.isNotBlank() && state.source != loaded) {
                loaded = state.source
                ImageStore(requireContext().applicationContext).loadInto(state.source, views.photo)
                views.photo.scaleType = ImageView.ScaleType.FIT_CENTER
            }
        }
        model.notices.observe(viewLifecycleOwner) { event ->
            event.take()?.let { Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show() }
        }
        model.pickerRequests.observe(viewLifecycleOwner) { event ->
            val request = event.take() ?: return@observe
            if (!model.markPickerLaunched(request.source)) return@observe
            try {
                documentLauncher.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = request.mimeType
                    putExtra(Intent.EXTRA_TITLE, request.fileName)
                })
            } catch (_: Exception) { model.pickerLaunchFailed() }
        }
        ViewCompat.requestApplyInsets(view)
    }

    @Suppress("DEPRECATION")
    override fun onStart() {
        super.onStart()
        dialog?.window?.let {
            it.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            it.setBackgroundDrawable(ColorDrawable(BACKGROUND))
            it.statusBarColor = Color.TRANSPARENT; it.navigationBarColor = Color.TRANSPARENT
            WindowCompat.getInsetsController(it, it.decorView).apply {
                isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true
            }
        }
    }

    fun applyMainState(isMain: Boolean) { model.applyMainState(isMain) }

    private fun actionButton(label: String, icon: Int, primary: Boolean = false) = Button(requireContext()).apply {
        text = label; textSize = 12f; isAllCaps = false; maxLines = 2; gravity = Gravity.CENTER
        minWidth = 0; minimumWidth = 0; minHeight = dp(68); minimumHeight = dp(68)
        setPadding(dp(4), dp(10), dp(4), dp(10)); backgroundTintList = null
        val color = if (primary) Color.WHITE else WardrobeUi.accent
        setTextColor(color)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = GradientDrawable().apply {
            setColor(if (primary) WardrobeUi.accent else Color.WHITE)
            cornerRadius = dp(18).toFloat()
            if (!primary) setStroke(dp(1), WardrobeUi.border)
        }
        val drawable = requireContext().getDrawable(icon)?.mutate()?.apply {
            setBounds(0, 0, dp(18), dp(18)); setTint(color)
        }
        setCompoundDrawablesRelative(null, drawable, null, null)
        compoundDrawablePadding = dp(6)
        elevation = 0f; stateListAnimator = null
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private data class PreviewViews(val photo: ImageView, val main: Button, val buttons: List<Button>, val status: TextView)
    data class PreviewState(val source: String, val isMain: Boolean, val busy: Boolean = false, val picking: Boolean = false) {
        val working get() = busy || picking
    }
    data class PickerRequest(val source: String, val mimeType: String, val fileName: String)
    class Event<T>(private val value: T) {
        private var consumed = false
        fun take(): T? { if (consumed) return null; consumed = true; return value }
    }

    class PreviewModel(application: Application, private val saved: SavedStateHandle) : AndroidViewModel(application) {
        private val store = ImageStore(application.applicationContext)
        private val worker = Executors.newSingleThreadExecutor()
        private val handler = Handler(Looper.getMainLooper())
        @Volatile private var cleared = false
        val currentSource: String get() = saved.get<String>(STATE_SOURCE).orEmpty()
        private val pendingSource: String? get() = saved.get<String>(STATE_PENDING)
        private val mutableState = MutableLiveData(PreviewState(currentSource, saved.get<Boolean>(STATE_MAIN) ?: false, picking = pendingSource != null))
        val state: LiveData<PreviewState> = mutableState
        private val mutableNotices = MutableLiveData<Event<String>>()
        val notices: LiveData<Event<String>> = mutableNotices
        private val mutableRequests = MutableLiveData<Event<PickerRequest>>()
        val pickerRequests: LiveData<Event<PickerRequest>> = mutableRequests
        init {
            pendingSource?.let { if (saved.get<Boolean>(STATE_LAUNCHED) != true) preparePicker(it) }
        }
        fun initialize(name: String, isMain: Boolean) {
            if (currentSource.isBlank()) {
                saved[STATE_SOURCE] = name; saved[STATE_MAIN] = isMain
                update { it.copy(source = name, isMain = isMain) }
            }
        }
        fun applyMainState(isMain: Boolean) { saved[STATE_MAIN] = isMain; update { it.copy(isMain = isMain) } }
        fun markMain(): Boolean {
            val current = mutableState.value ?: return false
            if (current.working || current.isMain || current.source.isBlank()) return false
            applyMainState(true); return true
        }
        fun beginCrop(): String? {
            val current = mutableState.value ?: return null
            if (current.working || current.source.isBlank()) return null
            saved[STATE_CROP_SOURCE] = current.source
            return current.source
        }
        fun replaceFromCrop(source: String, name: String): Boolean {
            if (name.isBlank() || source != currentSource || source != saved.get<String>(STATE_CROP_SOURCE)) return false
            saved.remove<String>(STATE_CROP_SOURCE); saved[STATE_SOURCE] = name
            update { it.copy(source = name) }; return true
        }
        fun save() {
            val current = mutableState.value ?: return
            if (current.working || current.source.isBlank()) return
            val source = current.source
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                update { it.copy(busy = true) }
                runTask({ store.saveToGallery(source) }) { result ->
                    update { it.copy(busy = false) }
                    notice(if (result.isSuccess) "已保存到相册" else "保存失败，请重试")
                }
            } else {
                saved[STATE_PENDING] = source; saved[STATE_LAUNCHED] = false; preparePicker(source)
            }
        }
        private fun preparePicker(source: String) {
            update { it.copy(busy = true, picking = true) }
            runTask({ store.exportInfo(source) }) { result ->
                if (pendingSource != source) return@runTask
                result.fold(onSuccess = {
                    update { state -> state.copy(busy = false, picking = true) }
                    mutableRequests.value = Event(PickerRequest(source, it.mimeType, it.fileName))
                }, onFailure = { clearPicker(); notice("无法读取图片，请重试") })
            }
        }
        fun markPickerLaunched(source: String): Boolean {
            if (source != pendingSource || saved.get<Boolean>(STATE_LAUNCHED) == true) return false
            saved[STATE_LAUNCHED] = true; return true
        }
        fun pickerLaunchFailed() { clearPicker(); notice("无法打开保存位置，请重试") }
        fun completePicker(resultCode: Int, uri: Uri?) {
            val source = pendingSource ?: return
            clearPicker()
            if (resultCode != android.app.Activity.RESULT_OK) return
            if (uri == null) { notice("未获取保存位置，请重试"); return }
            update { it.copy(busy = true) }
            runTask({ store.copyToDocument(source, uri) }) { result ->
                update { it.copy(busy = false) }; notice(if (result.isSuccess) "图片已保存" else "保存失败，请重试")
            }
        }
        private fun clearPicker() {
            saved.remove<String>(STATE_PENDING); saved.remove<Boolean>(STATE_LAUNCHED)
            update { it.copy(busy = false, picking = false) }
        }
        private fun update(transform: (PreviewState) -> PreviewState) { mutableState.value = transform(requireNotNull(mutableState.value)) }
        private fun notice(message: String) { mutableNotices.value = Event(message) }
        private fun <T> runTask(task: () -> T, complete: (Result<T>) -> Unit) {
            worker.execute { val result = runCatching(task); handler.post { if (!cleared) complete(result) } }
        }
        override fun onCleared() { cleared = true; worker.shutdown(); handler.removeCallbacksAndMessages(null); super.onCleared() }
    }
    companion object {
        const val RESULT_REPLACE = "image_preview_replace"
        const val RESULT_MAIN = "image_preview_main"
        private const val ARG_NAME = "name"
        private const val ARG_MAIN = "is_main"
        private const val STATE_SOURCE = "preview_source"
        private const val STATE_MAIN = "preview_main"
        private const val STATE_CROP_SOURCE = "preview_crop_source"
        private const val STATE_PENDING = "preview_pending_export"
        private const val STATE_LAUNCHED = "preview_picker_launched"
        private val BACKGROUND = Color.parseColor("#FFF9FB")
        fun newInstance(name: String, isMain: Boolean) = ImagePreviewDialogFragment().apply {
            arguments = Bundle().apply { putString(ARG_NAME, name); putBoolean(ARG_MAIN, isMain) }
        }
    }
}
