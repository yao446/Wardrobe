package com.example.wardrobe.ui

import android.app.Dialog
import android.content.Context
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import android.os.Handler
import android.os.Looper
import android.view.*
import android.widget.*
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.R
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.domain.ImageCropGeometry as Geometry
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.min

class ImageCropDialogFragment : DialogFragment() {
    companion object {
        const val RESULT_KEY = "wardrobe_crop_result"
        internal const val AVATAR_RESULT_KEY = "wardrobe_avatar_crop_result"
        internal fun forAvatar(uri: Uri?) = ImageCropDialogFragment().apply {
            arguments = Bundle().apply {
                putBoolean("avatar", true)
                putString("source", uri?.toString())
            }
        }
        fun newInstance(source: String) = ImageCropDialogFragment().apply {
            arguments = Bundle().apply { putString("source", source) }
        }
    }
    // Shared with the profile editor. Never parcel full bitmaps through fragment arguments.
    internal class AvatarDraft : ViewModel() {
        var camera: Bitmap? = null
        var cropped: Bitmap? = null
    }
    private val avatarDraft by lazy { ViewModelProvider(requireParentFragment())[AvatarDraft::class.java] }
    private lateinit var state: CropState
    private var ui: Ui? = null
    private data class Ui(val crop: CropView, val save: Button, val rotate: Button, val reset: Button,
        val retry: Button, val progress: ProgressBar, val hint: TextView, val ratios: List<Pair<Float, Button>>)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        state = ViewModelProvider(this)[CropState::class.java]
        if (!state.initialized) {
            state.initialized = true
            state.source = savedInstanceState?.getString("source") ?: requireArguments().getString("source").orEmpty()
            state.turns = ((savedInstanceState?.getInt("turns") ?: 0) % 4 + 4) % 4
            state.avatarMode = requireArguments().getBoolean("avatar")
            state.ratio = if (state.avatarMode) 1f else
                savedInstanceState?.getFloat("ratio")?.takeIf { it.isFinite() && it >= 0f } ?: 0f
            savedInstanceState?.getFloatArray("rect")?.takeIf { it.size == 4 }?.let {
                state.rect = Geometry.constrained(Geometry.Rect(it[0], it[1], it[2], it[3]))
            }
            if (!state.avatarMode) {
                state.result = savedInstanceState?.getString("result")
                state.delivered = savedInstanceState?.getBoolean("delivered") ?: false
            }
        }
        if (state.bitmap == null && !state.finished) {
            if (state.avatarMode && state.source.isBlank()) {
                state.attachCamera(avatarDraft.camera)
                avatarDraft.camera = null
            } else state.load(requireContext().applicationContext)
        }
        isCancelable = !state.busy
    }

    override fun onCreateDialog(savedInstanceState: Bundle?) = Dialog(requireContext()).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCanceledOnTouchOutside(false)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#FFF9FB"))
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val heading = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        top.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        WardrobeUi.header(heading, if (state.avatarMode) "裁剪头像" else "裁剪图片", onBack = ::requestClose)
        val save = button(if (state.avatarMode) "完成" else "保存", "primary").apply {
            WardrobeUi.buttonIcon(this, R.drawable.ic_save)
            setOnClickListener { state.save(context.applicationContext) }
        }
        top.addView(save, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        val hint = TextView(context).apply {
            textSize = 13f; setTextColor(WardrobeUi.muted); setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        root.addView(hint, LinearLayout.LayoutParams(-1, -2))
        val progress = ProgressBar(context)
        root.addView(progress, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(6)
        })
        val crop = CropView(context, state.avatarMode).apply {
            onCropChanged = { state.rect = it }
            contentDescription = "裁剪区域：拖动框内移动，拖动四角调整，双指缩放裁剪框"
        }
        root.addView(crop, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(8) })
        val retry = button("重新加载图片").apply {
            WardrobeUi.buttonIcon(this, R.drawable.ic_image_upload)
            setOnClickListener { state.load(context.applicationContext) }
        }
        root.addView(retry, LinearLayout.LayoutParams(-1, -2))
        val ratiosRow = LinearLayout(context)
        val ratios = if (state.avatarMode) emptyList() else listOf("自由" to 0f, "1:1" to 1f, "3:4" to 0.75f, "4:3" to (4f / 3f)).map { (label, value) ->
            val control = button(label).apply {
                WardrobeUi.styleSelection(this)
                textSize = 13f
                setOnClickListener { state.setAspect(value) }
            }
            ratiosRow.addView(control, weighted()); value to control
        }
        if (!state.avatarMode) root.addView(ratiosRow, LinearLayout.LayoutParams(-1, -2))
        val actions = LinearLayout(context)
        val rotate = button("顺时针 90°").apply { setOnClickListener { state.rotate() } }
        val reset = button("重置").apply { setOnClickListener { state.reset() } }
        actions.addView(rotate, weighted()); actions.addView(reset, weighted())
        root.addView(actions, LinearLayout.LayoutParams(-1, -2))
        ui = Ui(crop, save, rotate, reset, retry, progress, hint, ratios)
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        state.changes.observe(viewLifecycleOwner) { render(); deliverResult() }
        render()
    }
    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.parseColor("#FFF9FB")))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        dialog?.setCanceledOnTouchOutside(false)
    }
    override fun onResume() { super.onResume(); deliverResult() }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("source", state.source); outState.putInt("turns", state.turns); outState.putFloat("ratio", state.ratio)
        outState.putFloatArray("rect", floatArrayOf(state.rect.left, state.rect.top, state.rect.right, state.rect.bottom))
        outState.putString("result", state.result); outState.putBoolean("delivered", state.delivered)
    }
    override fun onDestroyView() { ui?.crop?.release(); ui = null; super.onDestroyView() }

    private fun render() {
        val views = ui ?: return
        val editable = !state.busy && state.bitmap != null && !state.finished
        isCancelable = !state.busy
        views.crop.bind(state.bitmap, state.turns, state.rect, state.ratio)
        views.crop.isEnabled = editable; views.save.isEnabled = editable
        views.rotate.isEnabled = editable; views.reset.isEnabled = editable
        views.progress.visibility = if (state.busy) View.VISIBLE else View.GONE
        val canRetry = !state.busy && state.bitmap == null && !state.finished &&
            (!state.avatarMode || state.source.isNotBlank())
        views.retry.visibility = if (canRetry) View.VISIBLE else View.GONE
        views.hint.text = when {
            state.saving && state.avatarMode -> "正在生成头像，请稍候…"
            state.saving -> "正在保存裁剪结果，请稍候…"
            state.loading -> "正在加载图片，请稍候…"
            state.error != null -> state.error
            state.avatarMode -> "拖动圆内移动头像区域，拖动四角或双指缩放。"
            else -> "拖动框内移动，拖动四角调整，双指缩放裁剪框。"
        }
        views.ratios.forEach { (value, control) ->
            control.isEnabled = editable
            control.isSelected = value == state.ratio
            control.alpha = if (editable) 1f else 0.45f
            control.contentDescription = control.text.toString() + if (control.isSelected) "，已选中" else ""
        }
    }
    private fun deliverResult() {
        if (!state.finished) return
        if (!isResumed || !isAdded || parentFragmentManager.isStateSaved) return
        val manager = parentFragmentManager
        if (!state.delivered) {
            state.delivered = true
            if (state.avatarMode) {
                avatarDraft.cropped = state.avatarResult
                manager.setFragmentResult(AVATAR_RESULT_KEY, Bundle.EMPTY)
            } else {
                manager.setFragmentResult(RESULT_KEY, Bundle().apply {
                    putString("source", state.source); putString("name", state.result)
                })
            }
        }
        if (isAdded && !manager.isStateSaved) dismiss()
    }
    private fun requestClose() {
        if (state.busy) Toast.makeText(requireContext(), "图片处理中，请稍候", Toast.LENGTH_SHORT).show()
        else if (!parentFragmentManager.isStateSaved) dismiss()
    }
    private fun button(label: String, role: String = "secondary") = Button(requireContext()).apply {
        text = label; WardrobeUi.styleButton(this, role); textSize = 13f
        minimumWidth = 0; minWidth = 0; minimumHeight = dp(48); setSingleLine(false); maxLines = 2
    }
    private fun weighted() = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), dp(8), dp(4), 0) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    class CropState : ViewModel() {
        var initialized = false
        var source = ""
        var avatarMode = false
        var avatarResult: Bitmap? = null
        val finished get() = result != null || avatarResult != null
        var turns = 0
        var ratio = 0f
        var rect = Geometry.Rect()
        var bitmap: Bitmap? = null
        var loading = false
        var saving = false
        var error: String? = null
        var result: String? = null
        var delivered = false
        val busy get() = loading || saving
        val changes = MutableLiveData(0)
        private val executor = Executors.newSingleThreadExecutor()
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var cleared = false
        private fun changed() { changes.value = (changes.value ?: 0) + 1 }

        fun attachCamera(image: Bitmap?) {
            if (image == null || image.isRecycled) {
                error = "拍照预览已失效，请返回重新拍照。"
                return
            }
            bitmap = image
            fitAspect()
        }

        fun load(context: Context) {
            if (busy || bitmap != null || finished || cleared) return
            if (source.isBlank()) { error = "未找到需要裁剪的图片。"; changed(); return }
            loading = true; error = null; changed()
            val original = source
            executor.execute {
                try {
                    val store = ImageStore(context.applicationContext)
                    val loaded = if (avatarMode) store.loadAvatarPreview(original.toUri()) else store.loadCropPreview(original)
                    main.post {
                        if (!cleared) {
                            bitmap = loaded
                            if (avatarMode) fitAspect()
                            loading = false; error = null; changed()
                        } else loaded.recycle()
                    }
                } catch (exception: Exception) {
                    main.post { if (!cleared) { loading = false; error = "图片加载失败：" + (exception.message ?: "请重试"); changed() } }
                }
            }
        }
        fun save(context: Context) {
            val image = bitmap ?: return
            if (busy || finished || cleared) return
            saving = true; error = null; changed()
            val original = source
            val rotation = turns
            val selection = Geometry.constrained(rect)
            executor.execute {
                try {
                    val store = ImageStore(context.applicationContext)
                    val avatar = if (avatarMode) store.cropAvatar(image, rotation, selection) else null
                    val name = if (avatarMode) null else store.cropImage(original, rotation, selection)
                    main.post { if (!cleared) { avatarResult = avatar; result = name; saving = false; changed() } }
                } catch (exception: Exception) {
                    main.post { if (!cleared) { saving = false; error = "裁剪保存失败：" + (exception.message ?: "请重试"); changed() } }
                }
            }
        }
        fun setAspect(value: Float) {
            if (avatarMode || busy || bitmap == null || finished || ratio == value) return
            ratio = value
            if (ratio > 0f) { rect = Geometry.Rect(); fitAspect() }
            error = null; changed()
        }
        fun rotate() {
            if (busy || bitmap == null || finished) return
            rect = Geometry.rotateClockwise(rect); turns = (turns + 1) % 4
            if (ratio > 0f) ratio = 1f / ratio
            error = null; changed()
        }
        fun reset() {
            if (busy || bitmap == null || finished) return
            turns = 0; ratio = if (avatarMode) 1f else 0f; rect = Geometry.Rect()
            if (avatarMode) fitAspect()
            error = null; changed()
        }
        private fun fitAspect() {
            val image = bitmap ?: return
            if (ratio <= 0f) return
            val width = if (turns % 2 == 0) image.width else image.height
            val height = if (turns % 2 == 0) image.height else image.width
            rect = Geometry.fitAspect(rect, ratio, width, height)
        }
        override fun onCleared() { cleared = true; executor.shutdown(); bitmap = null; super.onCleared() }
    }

    private class CropView(context: Context, private val avatarMode: Boolean) : View(context) {
        var onCropChanged: ((Geometry.Rect) -> Unit)? = null
        private var image: Bitmap? = null
        private var turns = 0
        private var ratio = 0f
        private var crop = Geometry.Rect()
        private val bounds = RectF()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val density = resources.displayMetrics.density
        private var corner: Geometry.Corner? = null
        private var moving = false
        private var multiplePointers = false
        private var lastX = 0f
        private var lastY = 0f
        private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector) = isEnabled && image != null && !bounds.isEmpty && multiplePointers
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                if (!factor.isFinite() || factor <= 0f) return false
                change(Geometry.scale(crop, factor)); return true
            }
        })
        init { setBackgroundColor(Color.parseColor("#F9E9EF")) }
        fun bind(bitmap: Bitmap?, rotation: Int, selection: Geometry.Rect, aspect: Float) {
            image = bitmap; turns = rotation; crop = selection; ratio = aspect; updateBounds(); invalidate()
        }
        fun release() { image = null; onCropChanged = null }
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh); updateBounds()
        }
        private fun updateBounds() {
            val bitmap = image
            val inset = 12f * density
            if (bitmap == null || width <= inset * 2 || height <= inset * 2) { bounds.setEmpty(); return }
            val imageWidth = if (turns % 2 == 0) bitmap.width else bitmap.height
            val imageHeight = if (turns % 2 == 0) bitmap.height else bitmap.width
            val factor = min((width - inset * 2) / imageWidth, (height - inset * 2) / imageHeight)
            val w = imageWidth * factor; val h = imageHeight * factor
            bounds.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        }
        private fun selection() = RectF(bounds.left + crop.left * bounds.width(), bounds.top + crop.top * bounds.height(),
            bounds.left + crop.right * bounds.width(), bounds.top + crop.bottom * bounds.height())
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bitmap = image ?: return
            if (bounds.isEmpty) return
            val rotatedWidth = if (turns % 2 == 0) bitmap.width else bitmap.height
            val factor = bounds.width() / rotatedWidth
            canvas.save(); canvas.translate(bounds.centerX(), bounds.centerY()); canvas.rotate(turns * 90f); canvas.scale(factor, factor)
            paint.style = Paint.Style.FILL; paint.color = Color.WHITE
            canvas.drawBitmap(bitmap, -bitmap.width / 2f, -bitmap.height / 2f, paint); canvas.restore()
            val selected = selection()
            val mask = Path().apply {
                fillType = Path.FillType.EVEN_ODD; addRect(bounds, Path.Direction.CW)
                if (avatarMode) addOval(selected, Path.Direction.CW) else addRect(selected, Path.Direction.CW)
            }
            paint.color = 0x77000000; canvas.drawPath(mask, paint)
            paint.color = 0x99FFFFFF.toInt(); paint.strokeWidth = density
            if (!avatarMode) for (i in 1..2) {
                val x = selected.left + selected.width() * i / 3f; val y = selected.top + selected.height() * i / 3f
                canvas.drawLine(x, selected.top, x, selected.bottom, paint)
                canvas.drawLine(selected.left, y, selected.right, y, paint)
            }
            paint.style = Paint.Style.STROKE; paint.color = WardrobeUi.accent; paint.strokeWidth = 2f * density
            if (avatarMode) canvas.drawOval(selected, paint) else canvas.drawRect(selected, paint)
            handles(selected).forEach { (_, point) ->
                paint.style = Paint.Style.FILL; paint.color = Color.WHITE; canvas.drawCircle(point.x, point.y, 6f * density, paint)
                paint.style = Paint.Style.STROKE; paint.color = WardrobeUi.accent; canvas.drawCircle(point.x, point.y, 6f * density, paint)
            }
        }
        private fun handles(rect: RectF) = listOf(
            Geometry.Corner.TOP_LEFT to PointF(rect.left, rect.top), Geometry.Corner.TOP_RIGHT to PointF(rect.right, rect.top),
            Geometry.Corner.BOTTOM_LEFT to PointF(rect.left, rect.bottom), Geometry.Corner.BOTTOM_RIGHT to PointF(rect.right, rect.bottom))
        private fun change(value: Geometry.Rect) { crop = value; onCropChanged?.invoke(value); invalidate() }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!isEnabled || image == null || bounds.isEmpty) return false
            if (event.actionMasked == MotionEvent.ACTION_DOWN) multiplePointers = false
            if (event.pointerCount > 1) multiplePointers = true
            scale.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true); lastX = event.x; lastY = event.y
                    val selected = selection()
                    corner = handles(selected).minByOrNull { hypot(event.x - it.second.x, event.y - it.second.y) }
                        ?.takeIf { hypot(event.x - it.second.x, event.y - it.second.y) <= 28f * density }?.first
                    moving = corner == null && selected.contains(event.x, event.y)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!multiplePointers && !scale.isInProgress) {
                        val dx = (event.x - lastX) / bounds.width(); val dy = (event.y - lastY) / bounds.height()
                        val activeCorner = corner; val bitmap = image ?: return true
                        if (activeCorner != null) {
                            val w = if (turns % 2 == 0) bitmap.width else bitmap.height
                            val h = if (turns % 2 == 0) bitmap.height else bitmap.width
                            change(Geometry.resize(crop, activeCorner, dx, dy, ratio.takeIf { it > 0f }, w, h))
                        } else if (moving) change(Geometry.move(crop, dx, dy))
                    }
                    lastX = event.x; lastY = event.y
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    corner = null; moving = false; parent?.requestDisallowInterceptTouchEvent(false)
                    if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                }
            }
            return true
        }
        override fun performClick(): Boolean { super.performClick(); return true }
    }
}
