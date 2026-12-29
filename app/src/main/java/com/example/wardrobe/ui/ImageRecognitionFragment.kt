package com.example.wardrobe.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RotateDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.MainActivity
import com.example.wardrobe.R
import com.example.wardrobe.data.AppExecutors
import com.example.wardrobe.data.CategoryCatalog
import com.example.wardrobe.data.ImageStore
import java.io.IOException

class ImageRecognitionFragment : Fragment(R.layout.fragment_image_recognition) {
    private val host: MainActivity get() = requireActivity() as MainActivity
    private val form: ImageInfoState by lazy { ViewModelProvider(this)[ImageInfoState::class.java] }
    private var fields: Fields? = null
    private var renderedPhotoName: String? = null
    private val choosePhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && isAdded) form.importUri(requireContext().applicationContext, uri)
    }
    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null && isAdded) form.importBitmap(requireContext().applicationContext, bitmap)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        form.restore(savedInstanceState, arguments?.getString(ARG_PHOTO))
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.visibility = View.INVISIBLE
        host.whenReady(viewLifecycleOwner) {
            form.category = wardrobeCategory()
            bindView(view)
            view.visibility = View.VISIBLE
        }
    }
    private fun bindView(view: View) {
        val ui = Fields(view); fields = ui
        WardrobeUi.styleNavigation(requireActivity().findViewById(R.id.bottom_navigation))
        WardrobeUi.header(ui.header, "识图添加", "选一张照片，再补充收藏信息",
            onBack = { requireActivity().onBackPressedDispatcher.onBackPressed() })
        WardrobeUi.surface(ui.photoFrame, soft = true, radius = 22); ui.photoFrame.clipToOutline = true
        WardrobeUi.surface(ui.notice, soft = true, radius = 16); WardrobeUi.surface(ui.formCard, radius = 20)
        listOf(ui.category, ui.dynasty, ui.shape, ui.name, ui.color, ui.status).forEach { WardrobeUi.styleInput(it) }
        WardrobeUi.styleButton(ui.choose); WardrobeUi.styleButton(ui.camera); WardrobeUi.styleButton(ui.crop, "text")
        WardrobeUi.styleButton(ui.clear, "text"); WardrobeUi.styleButton(ui.confirm, "primary")
        WardrobeUi.buttonIcon(ui.choose, R.drawable.ic_image_upload)
        WardrobeUi.buttonIcon(ui.camera, R.drawable.ic_camera)
        WardrobeUi.buttonIcon(ui.crop, R.drawable.ic_edit)
        WardrobeUi.buttonIcon(ui.confirm, R.drawable.ic_check)
        listOf(ui.choose, ui.camera, ui.crop, ui.confirm).forEach { it.setSingleLine(false); it.maxLines = 2 }
        ui.crop.layoutParams = (ui.crop.layoutParams as ViewGroup.MarginLayoutParams).apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT; topMargin = dp(8)
        }
        ui.category.apply {
            keyListener = null
            isFocusable = false
            isCursorVisible = false
            setOnClickListener { if (wardrobeCategory().isEmpty()) editWardrobeType() }
        }
        configureDropdown(ui.dynasty, CategoryCatalog.dynasties)
        configureDropdown(ui.status, CategoryCatalog.entryStatuses); ui.status.keyListener = null
        bindFields()
        watch(ui.dynasty) { form.dynasty = it }; watch(ui.shape) { form.shape = it }
        watch(ui.name) { form.name = it }; watch(ui.color) { form.color = it }; watch(ui.status) { form.status = it }
        ui.choose.setOnClickListener {
            if (!form.importing && !form.sending) try { choosePhoto.launch("image/*") }
            catch (_: Exception) { form.showMessage("暂时无法打开相册，请稍后重试。") }
        }
        ui.camera.setOnClickListener {
            if (!form.importing && !form.sending) try { takePhoto.launch(null) }
            catch (_: Exception) { form.showMessage("暂时无法打开相机，可以从相册选择照片。") }
        }
        childFragmentManager.setFragmentResultListener(ImageCropDialogFragment.RESULT_KEY, viewLifecycleOwner) { _, result ->
            val source = result.getString("source")
            val name = result.getString("name")
            if (source != null && !name.isNullOrBlank()) form.acceptCrop(source, name)
        }
        childFragmentManager.setFragmentResultListener(NewEntryBottomSheetFragment.RESULT_WARDROBE, viewLifecycleOwner) { _, result ->
            if (result.getString("wardrobeId") == arguments?.getString(ARG_WARDROBE)) {
                syncWardrobeCategory()
                refreshUi()
            }
        }
        ui.crop.setOnClickListener {
            val source = form.photoName
            if (source != null && !form.importing && !form.sending &&
                childFragmentManager.findFragmentByTag("image_crop") == null)
                ImageCropDialogFragment.newInstance(source).show(childFragmentManager, "image_crop")
        }
        ui.clear.setOnClickListener {
            if (!form.importing && !form.sending) { form.clearFields(); form.category = wardrobeCategory(); bindFields(); host.toast("填写信息已清空，照片已保留") }
        }
        ui.confirm.setOnClickListener { complete() }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                requestLeave {
                    isEnabled = false
                    try { requireActivity().onBackPressedDispatcher.onBackPressed() } finally { isEnabled = true }
                }
            }
        })
        form.updates.observe(viewLifecycleOwner) { refreshUi() }
        refreshUi()
    }
    override fun onSaveInstanceState(outState: Bundle) { form.saveSnapshot(outState); super.onSaveInstanceState(outState) }
    override fun onDestroyView() {
        listOfNotNull(fields?.category, fields?.dynasty, fields?.shape, fields?.status).forEach { it.dismissDropDown() }
        fields = null; renderedPhotoName = null
        super.onDestroyView()
    }
    fun requestLeave(onLeave: () -> Unit) {
        if (form.importing) { if (isAdded) host.toast("图片正在保存，请完成后再离开"); return }
        onLeave()
    }
    private fun wardrobeCategory(): String = host.currentState.wardrobes
        .firstOrNull { it.id == arguments?.getString(ARG_WARDROBE) }?.category
        ?.takeIf(CategoryCatalog::isWardrobeType).orEmpty()

    private fun editWardrobeType() {
        if (form.importing || form.sending || childFragmentManager.isStateSaved) return
        val id = arguments?.getString(ARG_WARDROBE)
        if (id == null || host.currentState.wardrobes.none { it.id == id }) {
            host.toast("请返回选择或新建一个衣柜")
            return
        }
        if (childFragmentManager.findFragmentByTag(NewEntryBottomSheetFragment.TAG) == null)
            NewEntryBottomSheetFragment.newInstance(id, wardrobeOnly = true, editWardrobeId = id)
                .show(childFragmentManager, NewEntryBottomSheetFragment.TAG)
    }

    private fun syncWardrobeCategory() {
        val ui = fields ?: return
        form.category = wardrobeCategory()
        ui.category.setText(form.category, false)
        ui.category.hint = if (form.category.isEmpty()) "先设置衣柜类型，点击补选" else "跟随所属衣柜"
        ui.category.contentDescription = if (form.category.isEmpty()) "衣柜类型未设置，点击补选"
            else "商品类型：" + form.category + "，跟随所属衣柜"
        ui.category.error = null
        ui.category.isClickable = form.category.isEmpty()
        ui.notice.text = if (form.category.isEmpty())
            "识图服务暂未接入。请先点击类型栏设置衣柜类型，当前照片和填写内容会保留。"
            else "识图服务暂未接入，可先手动填写；商品类型跟随所属衣柜。"
        updateShapeSuggestions()
    }

    private fun complete() {
        if (form.importing) { host.toast("图片正在保存，请稍候"); return }
        if (form.sending) return
        val ui = fields ?: return
        val category = wardrobeCategory()
        if (category.isEmpty()) {
            ui.category.error = "请先设置所属衣柜的类型"
            editWardrobeType()
            return
        }
        form.category = category
        val shape = form.shape.trim()
        val attributes = HashMap<String, String>()
        form.dynasty.trim().takeIf { category == "汉服" && it.isNotEmpty() }?.let { attributes["朝代参考"] = it }
        if (shape.isNotEmpty() && category in listOf("Lolita", "小物"))
            attributes[if (category == "Lolita") "类型" else "小物类型"] = shape
        val result = Bundle().apply {
            form.photoName?.takeIf { it.isNotBlank() }?.let { putString("photo", it) }
            form.cropOriginalSource?.let { putString("replacesPhoto", it) }
            category.takeIf { it.isNotEmpty() }?.let { putString("category", it) }
            form.name.trim().takeIf { it.isNotEmpty() }?.let { putString("name", it) }
            form.color.trim().takeIf { it.isNotEmpty() }?.let { putString("color", it) }
            form.status.trim().takeIf { it.isNotEmpty() }?.let { putString("status", it) }
            putSerializable("attributes", attributes)
        }
        form.sending = true; refreshUi()
        try {
            if (arguments?.getBoolean(ARG_FROM_EDITOR) == true) {
                parentFragmentManager.setFragmentResult(RESULT_KEY, result)
                parentFragmentManager.popBackStack()
            } else host.showEditorFromImage(arguments?.getString(ARG_WARDROBE), result)
        } catch (_: Exception) {
            form.sending = false; form.showMessage("暂时无法继续填写，当前照片与信息已保留，请重试。")
        }
    }
    private fun bindFields() {
        val ui = fields ?: return
        syncWardrobeCategory()
        ui.dynasty.setText(form.dynasty, false)
        ui.shape.setText(form.shape, false); ui.name.setText(form.name); ui.color.setText(form.color)
        ui.status.setText(form.status, false); updateShapeSuggestions()
    }
    private fun updateShapeSuggestions() {
        val ui = fields ?: return
        val lolita = form.category.trim().equals("Lolita", true)
        val accessory = form.category.trim() == "小物"
        val hanfu = form.category.trim() == "汉服"
        configureDropdown(ui.shape, if (lolita) CategoryCatalog.lolitaTypes else if (accessory) CategoryCatalog.accessoryTypes else emptyList())
        ui.shapeLabel.text = "款式"
        ui.shapeLabel.visibility = if (lolita || accessory) View.VISIBLE else View.GONE
        ui.shape.visibility = ui.shapeLabel.visibility
        ui.dynasty.visibility = if (hanfu) View.VISIBLE else View.GONE
        ui.dynastyLabel.visibility = ui.dynasty.visibility
        ui.shape.hint = "选择或填写款式"

    }
    private fun configureDropdown(input: AutoCompleteTextView, choices: List<String>) {
        input.setDropDownBackgroundDrawable(GradientDrawable().apply {
            setColor(Color.WHITE); cornerRadius = dp(12).toFloat()
            setStroke(dp(1), WardrobeUi.border)
        })
        val arrow = RotateDrawable().apply {
            drawable = requireContext().getDrawable(R.drawable.ic_back)?.mutate()
            fromDegrees = -90f; toDegrees = -90f
            setBounds(0, 0, dp(14), dp(14)); setTint(WardrobeUi.accent)
        }
        input.setCompoundDrawablesRelative(null, null, arrow, null)
        input.compoundDrawablePadding = dp(8)
        input.dropDownVerticalOffset = dp(6)
        input.setAdapter(object : ArrayAdapter<String>(requireContext(), android.R.layout.simple_dropdown_item_1line, choices) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    val value = getItem(position).orEmpty()
                    val selected = value == input.text.toString()
                    text = value; textSize = 14f; minHeight = dp(48)
                    layoutParams = (layoutParams ?: AbsListView.LayoutParams(-1, -2)).apply {
                        height = ViewGroup.LayoutParams.WRAP_CONTENT
                    }
                    setSingleLine(false); maxLines = Int.MAX_VALUE; ellipsize = null
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    setTextColor(if (selected) WardrobeUi.selectionPink else WardrobeUi.selectionMuted)
                    setBackgroundColor(if (selected) WardrobeUi.soft else Color.WHITE)
                    val mark = requireContext().getDrawable(R.drawable.ic_check)?.mutate()?.apply {
                        setBounds(0, 0, dp(18), dp(18))
                        setTint(if (selected) WardrobeUi.selectionPink else Color.TRANSPARENT)
                    }
                    setCompoundDrawablesRelative(null, null, mark, null)
                    compoundDrawablePadding = dp(8)
                    contentDescription = value + if (selected) "，已选中" else ""
                }
        })
        input.threshold = 0; input.setOnClickListener { input.showDropDown() }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun watch(input: EditText, update: (String) -> Unit) {
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { update(s?.toString().orEmpty()) }
        })
    }
    private fun refreshUi() {
        val ui = fields ?: return
        syncWardrobeCategory()
        val busy = form.importing || form.sending
        listOf(ui.choose, ui.camera, ui.crop, ui.clear, ui.confirm).forEach { it.isEnabled = !busy; it.alpha = if (busy) 0.5f else 1f }
        ui.progress.visibility = if (form.importing) View.VISIBLE else View.GONE
        ui.error.text = form.message.orEmpty(); ui.error.visibility = if (form.message.isNullOrBlank()) View.GONE else View.VISIBLE
        ui.choose.text = if (form.photoName == null) "选择照片" else "换一张照片"
        ui.crop.visibility = if (form.photoName == null) View.GONE else View.VISIBLE
        val photoName = form.photoName
        ui.placeholder.visibility = if (photoName == null) View.VISIBLE else View.GONE
        ui.photo.visibility = if (photoName == null) View.GONE else View.VISIBLE
        if (photoName != null && photoName != renderedPhotoName) {
            renderedPhotoName = photoName
            ImageStore(requireContext()).loadInto(photoName, ui.photo)
            WardrobeUi.surface(ui.photo, soft = true, radius = 22)
            ui.photo.clipToOutline = true; ui.photo.scaleType = ImageView.ScaleType.FIT_CENTER
        }
    }
    private class Fields(view: View) {
        val header: LinearLayout = view.findViewById(R.id.recognition_header)
        val photoFrame: FrameLayout = view.findViewById(R.id.recognition_photo_frame)
        val photo: ImageView = view.findViewById(R.id.recognition_photo)
        val placeholder: TextView = view.findViewById(R.id.recognition_photo_placeholder)
        val choose: Button = view.findViewById(R.id.recognition_choose_photo)
        val camera: Button = view.findViewById(R.id.recognition_take_photo)
        val crop: Button = view.findViewById(R.id.recognition_crop)
        val dynastyLabel: TextView = view.findViewById(R.id.recognition_dynasty_label)
        val clear: Button = view.findViewById(R.id.recognition_clear)
        val confirm: Button = view.findViewById(R.id.recognition_confirm)
        val progress: View = view.findViewById(R.id.recognition_import_progress)
        val error: TextView = view.findViewById(R.id.recognition_import_error)
        val notice: TextView = view.findViewById(R.id.recognition_service_notice)
        val formCard: LinearLayout = view.findViewById(R.id.recognition_form_card)
        val category: AutoCompleteTextView = view.findViewById(R.id.recognition_category)
        val dynasty: AutoCompleteTextView = view.findViewById(R.id.recognition_dynasty)
        val shapeLabel: TextView = view.findViewById(R.id.recognition_shape_label)
        val shape: AutoCompleteTextView = view.findViewById(R.id.recognition_shape)
        val name: EditText = view.findViewById(R.id.recognition_name)
        val color: EditText = view.findViewById(R.id.recognition_color)
        val status: AutoCompleteTextView = view.findViewById(R.id.recognition_status)
    }
    class ImageInfoState : ViewModel() {
        private var initialized = false
        var photoName: String? = null
        var cropOriginalSource: String? = null
            private set
        var category = ""; var dynasty = ""; var shape = ""; var name = ""; var color = ""; var status = ""
        var importing = false
            private set
        var sending = false
        var message: String? = null
            private set
        val updates = MutableLiveData(0L)
        @Volatile private var cleared = false
        fun restore(saved: Bundle?, initialPhoto: String?) {
            if (initialized) return
            initialized = true
            photoName = saved?.getString("image_photo") ?: initialPhoto
            cropOriginalSource = saved?.getString("crop_original_source")
            category = saved?.getString("image_category").orEmpty(); dynasty = saved?.getString("image_dynasty").orEmpty()
            shape = saved?.getString("image_shape").orEmpty(); name = saved?.getString("image_name").orEmpty()
            color = saved?.getString("image_color").orEmpty(); status = saved?.getString("image_status").orEmpty()
            message = saved?.getString("image_message")
            if (saved?.getBoolean("image_importing") == true) message = "上次图片保存已中断，请重新选择。填写的信息已保留。"
        }
        fun saveSnapshot(out: Bundle) {
            out.putString("crop_original_source", cropOriginalSource)
            out.putString("image_photo", photoName); out.putString("image_category", category); out.putString("image_dynasty", dynasty)
            out.putString("image_shape", shape); out.putString("image_name", name); out.putString("image_color", color)
            out.putString("image_status", status); out.putString("image_message", message); out.putBoolean("image_importing", importing)
        }
        fun acceptCrop(source: String, replacement: String) {
            if (cleared || importing || sending || photoName != source) return
            if (cropOriginalSource == null) cropOriginalSource = source
            photoName = replacement; message = null; publish()
        }
        fun clearFields() { category = ""; dynasty = ""; shape = ""; name = ""; color = ""; status = ""; message = null; publish() }
        fun showMessage(value: String) { message = value; publish() }
        fun importUri(context: Context, uri: Uri) {
            val app = context.applicationContext
            runImport { ImageStore(app).importImage(uri) }
        }
        fun importBitmap(context: Context, bitmap: Bitmap) {
            val app = context.applicationContext
            if (cleared || importing || sending) { bitmap.recycle(); return }
            runImport {
                try { ImageStore(app).importCapture(bitmap) }
                finally { bitmap.recycle() }
            }
        }
        private fun runImport(action: () -> String) {
            if (cleared || importing || sending) return
            importing = true; message = null; publish()
            try {
                AppExecutors.images.execute {
                    val result = runCatching { action().also { if (it.isBlank()) throw IOException("未获得有效图片") } }
                    AppExecutors.main.execute {
                        if (!cleared) {
                            importing = false
                            result.onSuccess { photoName = it; cropOriginalSource = null }.onFailure {
                                message = if (photoName == null) "图片保存失败，请重新选择或拍照。" else "图片保存失败，原图片已保留，请重试。"
                            }
                            publish()
                        }
                    }
                }
            } catch (_: Exception) { importing = false; message = "图片暂时无法保存，当前信息已保留，请重试。"; publish() }
        }
        private fun publish() { updates.value = (updates.value ?: 0L) + 1L }
        override fun onCleared() { cleared = true; super.onCleared() }
    }
    companion object {
        const val RESULT_KEY = "wardrobe_image_info"
        private const val ARG_WARDROBE = "image_wardrobe_id"
        private const val ARG_PHOTO = "image_initial_photo"
        private const val ARG_FROM_EDITOR = "image_from_editor"
        fun newInstance(wardrobeId: String?, photoName: String?, fromEditor: Boolean) = ImageRecognitionFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_WARDROBE, wardrobeId); putString(ARG_PHOTO, photoName); putBoolean(ARG_FROM_EDITOR, fromEditor)
            }
        }
    }
}
