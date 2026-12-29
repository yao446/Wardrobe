package com.example.wardrobe.ui

import androidx.appcompat.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.fragment.app.Fragment
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.MainActivity
import com.example.wardrobe.R
import com.example.wardrobe.data.CategoryCatalog
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.domain.ReleaseDate
import com.example.wardrobe.domain.TailPlanCalculator
import com.example.wardrobe.model.ItemPart
import com.example.wardrobe.model.PaymentEntry
import com.example.wardrobe.model.PurchaseGroup
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.viewmodel.EditorChange
import com.example.wardrobe.viewmodel.EditorRules
import com.example.wardrobe.viewmodel.EditorResult
import com.example.wardrobe.viewmodel.EditorSnapshot
import com.example.wardrobe.viewmodel.EditorTotals
import com.example.wardrobe.viewmodel.ItemEditorViewModel

class ItemEditorFragment : Fragment() {
    private val host: MainActivity get() = requireActivity() as MainActivity
    private val model by lazy { ViewModelProvider(this)[ItemEditorViewModel::class.java] }
    private var formReady = false
    private var afterDraft: (() -> Unit)? = null
    private val disabledOnSave = mutableListOf<View>()
    private var partsDialog: AlertDialog? = null
    private var pendingForm: EditorSnapshot? = null
    private lateinit var working: WardrobeItem
    private lateinit var financial: WardrobeItem
    private var initialGoods: Long? = null
    private lateinit var partInfo: EditorResult.Parts
    private lateinit var fields: LinearLayout
    private lateinit var photoRow: FrameLayout
    private val photoStore by lazy { ImageStore(requireContext()) }
    private val photoViews = mutableMapOf<Int, ImageView>()
    private lateinit var wardrobeButton: Button
    private lateinit var categoryDetails: LinearLayout
    private lateinit var categoryValue: TextView
    private lateinit var wardrobeTypeButton: Button
    private lateinit var releaseDateButton: Button
    private lateinit var compositionButton: Button
    private lateinit var componentPriceGroup: LinearLayout
    private lateinit var componentPriceSummary: TextView
    private lateinit var paymentModeButton: Button
    private val partCache = linkedMapOf<String, ItemPart>()
    private lateinit var attributesGroup: LinearLayout
    private lateinit var partsSection: LinearLayout
    private lateinit var partsGroup: LinearLayout
    private lateinit var paymentGroup: LinearLayout
    private lateinit var wholePriceGroup: LinearLayout
    private lateinit var singleSizeGroup: LinearLayout
    private var splitSizing = false
    private lateinit var shippingGroup: LinearLayout
    private lateinit var paymentSummary: TextView
    private lateinit var progress: ProgressBar
    private val inputs = linkedMapOf<String, EditText>()
    private val attributeInputs = linkedMapOf<String, EditText>()
    private val attributeCache = linkedMapOf<String, String>()
    private val partRows = mutableListOf<PartRow>()
    private val paymentRows = mutableListOf<PaymentRow>()
    private var linkedPriceRows = emptyList<PaymentRow>()
    private val purchaseGroups = mutableListOf<PurchaseGroup>()
    private var activePurchaseGroupId: String? = null
    private lateinit var purchasePartButton: Button
    private val photos = mutableListOf<String>()
    private val rawValues = hashMapOf<String, String>()
    private var pendingUris = arrayListOf<String>()
    private var pendingCapture: String? = null
    private var selectedWardrobeId = ""
    private var selectedCategory = ""
    private var selectedStatus = "待入定"
    private var selectedPricing = "整套计价"
    private var selectedShipping = "待确认"
    private var isSet = false
    private var dirty = false
    private var building = true
    private val importing get() = model.importing
    private val saving get() = model.saving
    internal val savingDraftNavigation get() = model.saving
    private var loadedDraftId: String? = null
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) model.importPhotos(uris)
    }

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) model.importPhotos(emptyList(), bitmap)
    }

    @Suppress("DEPRECATION", "UNCHECKED_CAST")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadedDraftId = savedInstanceState?.getString("loadedDraftId") ?: arguments?.getString("draftId")
        pendingForm = savedInstanceState?.getSerializable("editorCapture") as? EditorSnapshot
        (savedInstanceState?.getSerializable("editorItem") as? WardrobeItem)?.let { working = it }
        val copyId = arguments?.getString("copyFromId")
        dirty = savedInstanceState?.getBoolean("editorDirty") ?: (copyId != null || arguments?.containsKey("imageInfo") == true)
        val restoredRaw = savedInstanceState?.getSerializable("editorRaw") as? HashMap<String, String>
        if (restoredRaw != null) rawValues.putAll(restoredRaw)
        (savedInstanceState?.getSerializable("editorPartCache") as? HashMap<String, ItemPart>)?.let { partCache.putAll(it) }
        pendingCapture = savedInstanceState?.getString("editorPendingCapture")
        pendingUris = savedInstanceState?.getStringArrayList("editorPendingImages") ?: arrayListOf()
        activePurchaseGroupId = savedInstanceState?.getString("activePurchaseGroupId")
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_item_editor, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        WardrobeUi.styleNavigation(requireActivity().findViewById(R.id.bottom_navigation))
        super.onViewCreated(view, savedInstanceState)
        fields = view.findViewById(R.id.editor_fields)
        progress = view.findViewById(R.id.editor_progress)
        view.visibility = View.INVISIBLE
        host.whenReady(viewLifecycleOwner) {
            model.open(pendingForm, if (::working.isInitialized) working else null, loadedDraftId, arguments?.getString("itemId"),
                arguments?.getString("copyFromId"), arguments?.getString("wardrobeId"),
                arguments?.getBundle("imageInfo")?.let(::imageInfo), activePurchaseGroupId)
            model.initial.observe(viewLifecycleOwner) { first ->
                if (!formReady) {
                    pendingForm = null
                    bindEditor(view, first)
                }
            }
        }
    }

    private fun bindEditor(view: View, initial: EditorResult.Changed) {
        initializeForm(initial)
        formReady = true
        view.visibility = View.VISIBLE
        childFragmentManager.setFragmentResultListener(NewEntryBottomSheetFragment.RESULT_WARDROBE, viewLifecycleOwner) { _, result ->
            val id = result.getString("wardrobeId") ?: return@setFragmentResultListener
            if (model.state.wardrobes.any { it.id == id }) {
                selectWardrobe(id)
            }
        }
        childFragmentManager.setFragmentResultListener(ImagePreviewDialogFragment.RESULT_REPLACE, viewLifecycleOwner) { _, result ->
            val source = result.getString("source")
            val name = result.getString("name")
            val index = photos.indexOf(source)
            val preview = childFragmentManager.findFragmentByTag("photo_preview") as? ImagePreviewDialogFragment
            if (index >= 0 && !name.isNullOrBlank()) {
                photos[index] = name
                refreshPhotoStrip(); changed()
                preview?.applyMainState(photos.firstOrNull() == name)
            } else if (!childFragmentManager.isStateSaved) preview?.dismiss()
        }
        childFragmentManager.setFragmentResultListener(ImagePreviewDialogFragment.RESULT_MAIN, viewLifecycleOwner) { _, result ->
            val name = result.getString("name")
            val preview = childFragmentManager.findFragmentByTag("photo_preview") as? ImagePreviewDialogFragment
            if (name != null && photos.remove(name)) {
                photos.add(0, name); refreshPhotoStrip(); changed(); preview?.applyMainState(true)
            } else if (!childFragmentManager.isStateSaved) preview?.dismiss()
        }
        childFragmentManager.setFragmentResultListener(ImageCropDialogFragment.RESULT_KEY, viewLifecycleOwner) { _, result ->
            val source = result.getString("source")
            val replacement = result.getString("name")
            val index = photos.indexOf(source)
            if (index >= 0 && !replacement.isNullOrBlank()) {
                photos[index] = replacement
                renderPhotos(); changed()
            }
        }
        parentFragmentManager.setFragmentResultListener(ImageRecognitionFragment.RESULT_KEY, viewLifecycleOwner) { _, result ->
            changeForm(imageInfo(result))
        }
        view.findViewById<View>(R.id.editor_back).apply {
            layoutParams = layoutParams.apply { width = dp(48) }
            setOnClickListener { host.onBackPressedDispatcher.onBackPressed() }
        }
        val save = view.findViewById<Button>(R.id.editor_save).apply {
            if (model.original != null) text = "保存修改"
            WardrobeUi.styleDialogButton(this, "primary")
            WardrobeUi.buttonIcon(this, R.drawable.ic_check)
            setSingleLine(true); setHorizontallyScrolling(false); ellipsize = null
            setOnClickListener { saveItem() }
        }
        val draft = view.findViewById<Button>(R.id.editor_save_draft).apply {
            WardrobeUi.styleDialogButton(this)
            WardrobeUi.buttonIcon(this, R.drawable.ic_save)
            setSingleLine(true); setHorizontallyScrolling(false); ellipsize = null
            setOnClickListener { saveDraft() }
        }
        val footer = save.parent as LinearLayout
        var verticalFooter: Boolean? = null
        fun fitSaveActions() {
            val available = footer.width - footer.paddingLeft - footer.paddingRight
            if (available <= 0) return
            fun needed(button: Button): Int {
                val material = button as? com.google.android.material.button.MaterialButton
                val iconSpace = if (material?.icon != null) material.iconSize + material.iconPadding else 0
                return kotlin.math.ceil(button.paint.measureText(button.text.toString())).toInt() +
                    button.paddingLeft + button.paddingRight + iconSpace + dp(2)
            }
            val vertical = maxOf(needed(save), needed(draft)) * 2 + dp(8) > available
            if (verticalFooter == vertical) return
            verticalFooter = vertical
            footer.orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            footer.clipChildren = false; footer.clipToPadding = false
            draft.layoutParams = LinearLayout.LayoutParams(if (vertical) -1 else 0, -2, if (vertical) 0f else 1f).apply {
                if (vertical) bottomMargin = dp(8) else marginEnd = dp(8)
            }
            save.layoutParams = LinearLayout.LayoutParams(if (vertical) -1 else 0, -2, if (vertical) 0f else 1f)
        }
        footer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitSaveActions() }
        footer.post { fitSaveActions() }
        if (!importing && !saving && (pendingCapture != null || pendingUris.isNotEmpty())) {
            model.importPhotos(pendingUris.map(Uri::parse), resumeCapture = pendingCapture)
        }
        pendingCapture = null
        pendingUris.clear()
        model.working.observe(viewLifecycleOwner) { busy ->
            progress.visibility = if (busy) View.VISIBLE else View.GONE
            save.isEnabled = !busy; draft.isEnabled = !busy
            if (saving) {
                fun lock(control: View) {
                    if (control.isEnabled) { disabledOnSave.add(control); control.isEnabled = false }
                    if (control is ViewGroup) for (i in 0 until control.childCount) lock(control.getChildAt(i))
                }
                lock(wardrobeButton); lock(fields)
            } else {
                disabledOnSave.forEach { it.isEnabled = true }
                disabledOnSave.clear()
            }
        }
        model.wardrobeChoices.observe(viewLifecycleOwner) { event ->
            val wardrobes = event.take() ?: return@observe
            if (saving || childFragmentManager.isStateSaved) return@observe
            showEditorDropdown(wardrobeButton, wardrobes.map { it.name } + "＋ 新建衣柜",
                wardrobes.indexOfFirst { it.id == selectedWardrobeId }) { index ->
                if (index == wardrobes.size) createWardrobe()
                else selectWardrobe(wardrobes[index].id)
            }
        }
        model.totals.observe(viewLifecycleOwner) { showTotals(it) }
        model.results.observe(viewLifecycleOwner) { scheduleResult() }
    }

    override fun onResume() {
        super.onResume()
        scheduleResult()
    }

    private fun scheduleResult() {
        // A retained save can complete while FragmentManager is still restoring the back stack.
        val root = view ?: return
        root.post { if (view === root) deliverResult() }
    }

    private fun deliverResult() {
        if (!formReady || !isResumed || parentFragmentManager.isStateSaved) return
        val result = model.takeResult() ?: return
        val leaveAction = afterDraft
        afterDraft = null
        when (result) {
            is EditorResult.Imported -> {
                photos.addAll(result.names)
                working = working.copy(photos = photos.toList())
                dirty = true; renderPhotos()
                host.toast(if (result.failed == 0) "已添加 ${result.names.size} 张照片"
                    else "已添加 ${result.names.size} 张，${result.failed} 张暂时无法读取")
            }
            is EditorResult.Changed -> {
                val added = result.item.purchaseGroups.singleOrNull()
                val previous = activePurchaseGroup()
                if (purchaseGroups.isEmpty() && added != null) {
                    rawValues["purchase:${added.id}:price"] = rawValues["price"] ?: amountText(added.priceCents)
                    rawValues["purchase:${added.id}:shipping"] = rawValues["shipping"] ?: amountText(added.shippingCents)
                } else if (previous != null && result.item.purchaseGroups.isEmpty()) {
                    rawValues["price"] = rawValues["purchase:${previous.id}:price"] ?: amountText(result.item.priceCents)
                    rawValues["shipping"] = rawValues["purchase:${previous.id}:shipping"] ?: amountText(result.item.shippingCents)
                }
                dirty = true
                initializeForm(result)
            }
            is EditorResult.Parts -> {
                rebuildParts(result)
                changed(money = true)
            }
            is EditorResult.Mode -> {
                if (result.transfer) {
                    val amount = amountText(result.price)
                    rawValues[financeRawKey("price")] = amount
                    inputs.getValue("price").setText(amount)
                }
                paymentRows.clear(); paymentGroup.removeAllViews()
                result.entries.forEach { addPaymentRow(it) }
                updatePaymentMode(); refreshVisibility(); changed(money = true)
            }
            is EditorResult.Saved -> {
                working = result.item
                dirty = false
                if (result.draft) {
                    if (result.leave) leavePrompt?.dismiss()
                    loadedDraftId = result.item.id
                    if (!result.leave) host.toast("草稿已保存，可以继续编辑")
                    else if (leaveAction != null) leaveAction()
                    else host.finishDraftNavigation()
                } else {
                    val message = when {
                        model.original == null -> "已经收进衣柜了"
                        model.originalDraft != null -> "收藏已更新"
                        else -> "修改已保存"
                    }
                    host.toast(message)
                    host.showItem(result.item.id)
                }
            }
            is EditorResult.Failed -> {
                host.toast(result.message)
                if (result.leaving) {
                    leavePrompt?.setCancelable(true)
                    if (leavePrompt?.isShowing != true) requestLeave { host.finishDraftNavigation() }
                }
            }
        }
    }

    private fun initializeForm(form: EditorResult.Changed) {
        building = true
        working = form.item
        financial = form.financial
        initialGoods = form.goods
        partInfo = form.parts
        inputs.clear(); attributeInputs.clear(); attributeCache.clear()
        attributeCache.putAll(working.attributes)
        partRows.clear(); paymentRows.clear(); photos.clear()
        photos.addAll(working.photos)
        val wardrobes = model.state.wardrobes
        selectedWardrobeId = working.wardrobeId.takeIf { id -> wardrobes.any { it.id == id } }
            ?: wardrobes.firstOrNull()?.id.orEmpty()
        selectedCategory = wardrobes.firstOrNull { it.id == selectedWardrobeId }?.category
            ?.takeIf(CategoryCatalog::isWardrobeType).orEmpty()
        purchaseGroups.clear(); purchaseGroups.addAll(working.purchaseGroups)
        activePurchaseGroupId = partInfo.active?.id
        selectedStatus = financial.status
        selectedPricing = working.pricingMode
        selectedShipping = financial.shippingMode
        isSet = working.isSet
        splitSizing = working.splitSizing
        view?.findViewById<TextView>(R.id.editor_title)?.text = when {
            loadedDraftId != null -> "继续填写"
            arguments?.getString("itemId") != null -> "编辑单品"
            else -> "添加单品"
        }
        buildForm()
        building = false
        refreshVisibility(); refreshMoney()
    }

    @Suppress("DEPRECATION", "UNCHECKED_CAST")
    private fun imageInfo(result: Bundle) = EditorChange.Image(
        result.getString("photo"), result.getString("replacesPhoto"), result.getString("name"),
        result.getString("color"), result.getString("status"),
        (result.getSerializable("attributes") as? HashMap<String, String>)?.toMap().orEmpty()
    )

    private fun buildForm() {
        releasePhotoStrip()
        fields.removeAllViews()
        wardrobeButton = requireView().findViewById(R.id.editor_wardrobe)
        renderWardrobes()
        val upload = column(fields).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(-1, dp(114)).apply { topMargin = dp(4); bottomMargin = dp(8) }
            background = GradientDrawable().apply {
                setColor(Color.WHITE); cornerRadius = dp(16).toFloat()
                setStroke(dp(1), WardrobeUi.border, dp(5).toFloat(), dp(4).toFloat())
            }
            isClickable = true; isFocusable = true
            contentDescription = "上传图片或拍照"
        }
        upload.addView(ImageView(requireContext()).apply {
            setImageResource(R.drawable.ic_image_upload)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(26), dp(26)))
        upload.addView(TextView(requireContext()).apply {
            text = "上传图片 / 拍照"; textSize = 14f; setTextColor(WardrobeUi.accent)
            gravity = android.view.Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(4), 0, 0)
        })
        upload.addView(TextView(requireContext()).apply {
            text = "✧ AI 识图暂未接入，可先添加照片"
            gravity = android.view.Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            textSize = 11f; setTextColor(WardrobeUi.highlight); setPadding(0, dp(2), 0, 0)
        })
        upload.setOnClickListener {
            if (importing) host.toast("照片正在保存，请稍等")
            else showEditorDropdown(upload, listOf("从相册选择", "拍照"), -1) { index ->
                if (index == 0) imagePicker.launch("image/*")
                else try { takePhoto.launch(null) }
                catch (_: Exception) { host.toast("暂时无法打开相机，可以从相册选择照片") }
            }
        }
        val photoScroll = HorizontalScrollView(requireContext()).apply { isHorizontalScrollBarEnabled = false }
        photoRow = FrameLayout(requireContext()).apply { minimumHeight = dp(133) }
        photoScroll.addView(photoRow); fields.addView(photoScroll)
        photoScroll.setOnScrollChangeListener { _, _, _, _, _ -> bindPhotoWindow(photoScroll) }
        photoScroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> bindPhotoWindow(photoScroll) }
        renderPhotos()
        inputs["name"] = field(fields, "名称 *", working.name, "给这份心动起个名字")
        val typeBody = formRow(fields, "类型")
        categoryValue = label(typeBody, "")
        wardrobeTypeButton = button(typeBody, "设置衣柜类型") { configureWardrobeType() }
        refreshWardrobeType()
        categoryDetails = column(fields)
        renderCategoryDetails()
        renderPurchaseControls()
        optionPills(formRow(fields, if (purchaseGroups.isEmpty()) "拥有状态" else "本笔状态", required = true), CategoryCatalog.entryStatuses, selectedStatus) {
            selectedStatus = it; refreshVisibility(); changed()
        }
        val composition = formRow(fields, "衣服组成")
        compositionButton = button(composition, "选择衣服组成") { chooseParts() }.apply {
            WardrobeUi.buttonIcon(this, R.drawable.ic_add)
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setSingleLine(false)
        }
        val mode = formRow(fields, "价格模式")
        paymentModeButton = button(mode, "请选择  ▾") {
            val modes = listOf("全款", "意向金+定金+尾款", "定金+尾款")
            showEditorDropdown(paymentModeButton, modes.map { it.replace("+", " + ") },
                modes.indexOf(currentPaymentMode())) { selectPaymentMode(modes[it]) }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setSingleLine(false)
        }
        val priceBody = formRow(fields, if (purchaseGroups.isEmpty()) "价格" else "本笔价格")
        switchHeading(priceBody, "", "分价格", selectedPricing == "按部件计价") { checked ->
            selectedPricing = if (checked) "按部件计价" else "整套计价"
            refreshVisibility(); changed(money = true)
        }
        wholePriceGroup = column(priceBody)
        inputs["price"] = field(wholePriceGroup, "", rawValues[financeRawKey("price")] ?: amountText(financial.priceCents),
            "全款金额（元）", moneyKey = "price")
        componentPriceGroup = column(priceBody)
        componentPriceSummary = TextView(requireContext()).apply { textSize = 12f; WardrobeUi.styleText(this); setPadding(0, dp(4), 0, dp(8)) }
        priceBody.addView(componentPriceSummary)
        paymentGroup = column(mode)
        val paymentExtras = column(mode)
        button(paymentExtras, "其他付款") { choosePayment() }.apply {
            WardrobeUi.buttonIcon(this, R.drawable.ic_add)
        }
        shippingGroup = formRow(fields, "邮费")
        val shippingOptions = listOf("包邮", "金额")
        optionPills(shippingGroup, shippingOptions, selectedShipping.takeIf { it in shippingOptions }.orEmpty()) {
            selectedShipping = it
            inputs["shipping"]?.visibility = if (it == "金额") View.VISIBLE else View.GONE
            changed(money = true)
        }
        inputs["shipping"] = field(shippingGroup, "", rawValues[financeRawKey("shipping")] ?: amountText(financial.shippingCents), "邮费（元）", moneyKey = "shipping")
        paymentSummary = TextView(requireContext()).apply { textSize = 12f; WardrobeUi.styleText(this); setPadding(0, dp(8), 0, dp(8)) }
        priceBody.addView(paymentSummary)
        val sizeBody = formRow(fields, "尺码")
        switchHeading(sizeBody, "", "分码", splitSizing) { checked ->
            splitSizing = checked
            if (checked) partRows.forEach { it.fillInheritedSize() }
            refreshVisibility(); changed()
        }
        singleSizeGroup = column(sizeBody)
        inputs["size"] = field(singleSizeGroup, "", working.size, "请输入尺码", suggestions = CategoryCatalog.sizes)
        partsSection = column(sizeBody)
        partsGroup = column(partsSection)
        rebuildParts(partInfo)
        val entries = if (financial.payments.isEmpty() && arguments?.getString("itemId") == null && loadedDraftId == null)
            listOf(PaymentEntry(type = "全款")) else financial.payments
        entries.forEach { addPaymentRow(it) }
        inputs["shop"] = field(fields, "店铺", working.shop, "选填，店铺名称")
        inputs["notes"] = field(fields, "备注", working.notes, "想记下的事情", multiline = true)
        val more = section("更多信息 · 选填")
        val moreContent = column(more).apply { visibility = View.GONE }
        val toggle = button(more, "展开更多信息") {
            moreContent.visibility = if (moreContent.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            (more.getChildAt(more.childCount - 1) as? Button)?.text =
                if (moreContent.visibility == View.VISIBLE) "收起更多信息" else "展开更多信息"
        }
        val releaseDateBody = formRow(moreContent, "上市日期")
        releaseDateButton = button(releaseDateBody, "") {
            choosePaymentDate(attributeCache[ReleaseDate.ATTRIBUTE_KEY].orEmpty(), "商家上市日期", "清空",
                allowReleasePrecision = true) { selected ->
                if (selected.isBlank()) attributeCache.remove(ReleaseDate.ATTRIBUTE_KEY)
                else attributeCache[ReleaseDate.ATTRIBUTE_KEY] = selected
                refreshReleaseDate(); changed()
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(-1, -2) }
        refreshReleaseDate()
        inputs["brand"] = field(moreContent, "品牌／系列", working.brand)
        inputs["platform"] = field(moreContent, "购买平台", working.platform)
        inputs["link"] = field(moreContent, "商品链接", working.link)
        inputs["color"] = field(moreContent, "颜色", working.color)
        inputs["tags"] = field(moreContent, "标签", working.tags)
        attributesGroup = column(moreContent)
        renderAttributes()
        toggle.bringToFront()
        updatePaymentMode()
    }

    private fun switchHeading(parent: LinearLayout, title: String, switchTitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(requireContext()).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        parent.addView(row, LinearLayout.LayoutParams(-1, -2))
        label(row, title).layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        row.addView(com.google.android.material.switchmaterial.SwitchMaterial(requireContext()).apply {
            text = switchTitle; isChecked = checked; minHeight = dp(48); textSize = 13f
            setTextColor(WardrobeUi.ink)
            setOnCheckedChangeListener { _, value -> if (!building) onChange(value) }
        })
    }

    private fun inlineAttributeKeys(): List<String> = when (selectedCategory) {
        "汉服" -> listOf("朝代参考", "裙腰位置", "摆围（米）")
        "Lolita" -> listOf("类型", "风格")
        "小物" -> listOf("小物类型")
        else -> emptyList()
    }

    private val refreshCategoryChoices: () -> Unit = ::renderCategoryDetails

    private fun attributeTitle(key: String): String = when (key) {
        "朝代参考" -> "朝代"
        "裙腰位置" -> "裙腰"
        "摆围（米）" -> "裙摆"
        "类型", "小物类型" -> "款式"
        else -> key
    }

    private fun renderCategoryDetails() {
        categoryDetails.removeAllViews()
        inlineAttributeKeys().forEach { key ->
            val body = formRow(categoryDetails, attributeTitle(key))
            val selected = attributeCache[key].orEmpty().split("、").filter { it.isNotBlank() }.toMutableSet()
            val single = key in listOf("朝代参考", "裙腰位置", "摆围（米）")
            val presets = if (key == "朝代参考") listOf("唐", "宋", "明")
                else if (key == "小物类型") emptyList() else CategoryCatalog.suggestions(key)
            val values = (presets + selected).distinct()
            val group = pillGroup(body)
            values.forEach { value ->
                addPill(group, if (key == "摆围（米）") value + "米" else value, value in selected) { chip ->
                    if (single) {
                        if (value in selected) {
                            chip.isChecked = true
                            return@addPill
                        }
                        selected.clear()
                        selected.add(value)
                        for (index in 0 until group.childCount)
                            (group.getChildAt(index) as? com.google.android.material.chip.Chip)?.isChecked =
                                group.getChildAt(index) === chip
                    } else if (chip.isChecked) selected.add(value) else selected.remove(value)
                    attributeCache[key] = selected.joinToString("、")
                    changed()
                }
            }
            button(body, when (key) {
                "朝代参考" -> "更多朝代  ▾"
                "摆围（米）" -> "自定义米数"
                "小物类型" -> "搜索 / 自定义款式  ▾"
                else -> "更多 / 自定义  ▾"
            }) { selectAttribute(key) }.apply {
                WardrobeUi.styleButton(this, "text")
                minHeight = dp(48); minimumHeight = dp(48)
                setPadding(0, 0, dp(8), 0)
            }
        }
    }

    private fun selectAttribute(key: String) {
        val single = key in listOf("朝代参考", "裙腰位置", "摆围（米）")
        val selected = attributeCache[key].orEmpty().split("、").filter { it.isNotBlank() }.toMutableSet()
        val options = (CategoryCatalog.suggestions(key) + selected).distinct()
        val box = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), 0)
        }
        val search = EditText(requireContext()).apply {
            hint = "搜索选项"; isSingleLine = true; WardrobeUi.styleInput(this)
            startIcon(this, R.drawable.ic_search)
        }
        box.addView(search)
        val choices = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(requireContext()).apply { addView(choices) }
        box.addView(scroll, LinearLayout.LayoutParams(-1, dp(240)).apply {
            topMargin = dp(8); bottomMargin = dp(8)
        })
        val controls = mutableListOf<CompoundButton>()
        options.forEach { value ->
            val control: CompoundButton = if (single) RadioButton(requireContext()) else CheckBox(requireContext())
            control.apply {
                text = if (key == "摆围（米）") value + "米" else value
                isChecked = value in selected
                styleChoice(this)
                setOnClickListener {
                    if (single) {
                        selected.clear(); selected.add(value)
                        controls.forEach { it.isChecked = it === this }
                    } else if (isChecked) selected.add(value) else selected.remove(value)
                }
            }
            controls.add(control)
            choices.addView(control, LinearLayout.LayoutParams(-1, -2))
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                controls.forEach { it.visibility = if (it.text.contains(s.toString().trim(), true)) View.VISIBLE else View.GONE }
            }
        })
        val custom = EditText(requireContext()).apply {
            hint = if (key == "摆围（米）") "自定义米数，例如 4.5" else if (single) "自定义内容" else "自定义，多个用顿号分隔"
            isSingleLine = true
            if (key == "摆围（米）") inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            WardrobeUi.styleInput(this)
        }
        box.addView(custom)
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle("选择" + attributeTitle(key))
            .setView(box).setNegativeButton("取消", null)
            .setNeutralButton("清空") { _, _ -> attributeCache[key] = ""; refreshCategoryChoices(); changed() }
            .setPositiveButton("确定", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = custom.text.toString().trim()
                if (value.isNotBlank()) {
                    if (key == "摆围（米）") {
                        val meters = value.toBigDecimalOrNull()
                        if (meters == null || meters.signum() <= 0) {
                            custom.error = "请输入大于零的米数"; return@setOnClickListener
                        }
                        selected.clear(); selected.add(meters.stripTrailingZeros().toPlainString())
                    } else {
                        if (single) selected.clear()
                        selected.addAll(if (single) listOf(value) else value.split("、").map(String::trim).filter(String::isNotBlank))
                    }
                }
                attributeCache[key] = selected.joinToString("、")
                refreshCategoryChoices(); changed(); dialog.dismiss()
            }
        }
        dialog.show()
    }


    private fun activePurchaseGroup(): PurchaseGroup? = purchaseGroups.firstOrNull { it.id == activePurchaseGroupId }

    private fun financeRawKey(key: String): String = activePurchaseGroup()?.let { "purchase:${it.id}:$key" } ?: key

    private fun changeForm(action: EditorChange): Boolean {
        if (saving || importing) { host.toast("正在保存，请稍等一下"); return false }
        return try {
            rememberRaw()
            model.change(capture(action !is EditorChange.Image), action)
            true
        } catch (error: Exception) {
            host.toast(error.message ?: "请先检查当前这笔的填写内容")
            false
        }
    }

    private fun renderPurchaseControls() {
        val body = formRow(fields, "购买方式")
        val toggle = com.google.android.material.switchmaterial.SwitchMaterial(requireContext()).apply {
            text = "分开购买"; isChecked = purchaseGroups.isNotEmpty()
            textSize = 13f; minHeight = dp(48); setTextColor(WardrobeUi.ink)
        }
        body.addView(toggle)
        toggle.setOnCheckedChangeListener { _, checked ->
            if (building) return@setOnCheckedChangeListener
            if (!checked && purchaseGroups.size > 1) {
                toggle.isChecked = true
                host.toast("请先将部件归到一笔，并删除其他空分组，再关闭分开购买")
                return@setOnCheckedChangeListener
            }
            if (checked == purchaseGroups.isNotEmpty()) return@setOnCheckedChangeListener
            changeForm(if (checked) EditorChange.Enable else EditorChange.Disable)
            toggle.isChecked = purchaseGroups.isNotEmpty()
        }
        if (purchaseGroups.isEmpty()) return
        note(body, "每笔单独填写状态、价格和付款；名称、图片和尺码属于这一套。")
        val choices = pillGroup(body)
        purchaseGroups.forEachIndexed { index, group ->
            addPill(choices, group.name.ifBlank { "第${index + 1}笔" }, group.id == activePurchaseGroupId) { chip ->
                if (group.id == activePurchaseGroupId) chip.isChecked = true
                else { chip.isChecked = false; changeForm(EditorChange.Select(group.id)) }
            }
        }
        button(body, "＋ 新增一笔购买") {
            changeForm(EditorChange.Add)
        }.apply { WardrobeUi.styleDialogButton(this) }
        val active = activePurchaseGroup() ?: return
        inputs["purchaseName"] = field(body, "本笔名称", active.name, "例如：主套装、大袖衫")
        purchasePartButton = button(body, "选择本笔包含的部件") { choosePurchaseParts() }.apply {
            setSingleLine(false); gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            WardrobeUi.buttonIcon(this, R.drawable.ic_edit)
        }
        if (purchaseGroups.size > 1) button(body, "删除本笔购买") {
            if (activePurchaseGroup()?.partIds?.isNotEmpty() == true) {
                host.toast("请先在其他购买分组中接收本笔的部件，再删除这笔")
            } else {
                val content = WardrobeUi.dialogContent(requireContext())
                WardrobeUi.warningBadge(content)
                WardrobeUi.dialogTitle(content, "删除这笔购买？",
                    "将删除这笔的金额和付款记录，整套商品及其他购买分组保留。", centered = true)
                var dialog: AlertDialog? = null
                WardrobeUi.dialogButton(content, "删除本笔购买", "danger") {
                    if (changeForm(EditorChange.Delete)) dialog?.dismiss()
                }
                WardrobeUi.dialogButton(content, "保留") { dialog?.dismiss() }
                dialog = WardrobeUi.showDialog(requireContext(), content)
            }
        }.apply { WardrobeUi.styleDialogButton(this, "danger") }
    }

    private fun refreshPurchaseParts() {
        if (purchaseGroups.isEmpty() || !::purchasePartButton.isInitialized) return
        purchasePartButton.text = if (partInfo.activeIds.isEmpty()) "本笔还没有部件 · 点击选择"
            else "本笔包含：" + partInfo.summary
    }

    private fun choosePurchaseParts() {
        val all = partInfo.rows
        if (all.isEmpty()) { host.toast("先添加衣服组成，再分配到购买分组"); chooseParts(); return }
        val active = activePurchaseGroup() ?: return
        val selected = active.partIds.toMutableSet()
        val content = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.dialogTitle(content, "这笔包含哪些？", "选中的部件会归入本笔，每件只属于一笔购买。")
        val choices = pillGroup(content)
        all.forEach { part ->
            val owner = partInfo.owners[part.id]
            val label = partInfo.labels.getValue(part.id) + if (owner != null && owner.id != active.id) "（${owner.name}）" else ""
            addPill(choices, label, part.id in selected) { chip ->
                if (chip.isChecked) selected.add(part.id) else selected.remove(part.id)
            }
        }
        var dialog: AlertDialog? = null
        val footer = LinearLayout(requireContext())
        content.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        WardrobeUi.dialogButton(footer, "取消") { dialog?.dismiss() }.layoutParams =
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }
        WardrobeUi.dialogButton(footer, "使用所选部件", "primary") {
            if (changeForm(EditorChange.Assign(selected.toSet()))) dialog?.dismiss()
        }.layoutParams = LinearLayout.LayoutParams(0, -2, 2f)
        dialog = WardrobeUi.showDialog(requireContext(), content)
    }

    private fun linkedPayments() = rawValues.mapNotNull { (key, value) ->
        if (key.startsWith("paymentLinked:")) value.toBooleanStrictOrNull()?.let {
            key.removePrefix("paymentLinked:") to it
        } else null
    }.toMap() + paymentRows.associate { it.id to it.usesWholePrice }

    private fun collectPurchases(strict: Boolean): List<PurchaseGroup> = purchaseGroups.map { group ->
        if (group.id != activePurchaseGroupId) group
        else group.copy(
            name = inputs["purchaseName"]?.text?.toString()?.trim().orEmpty().ifBlank { group.name },
            status = selectedStatus,
            priceCents = savedGoodsPrice(strict),
            shippingMode = selectedShipping,
            shippingCents = when (selectedShipping) {
                "包邮" -> 0L
                "金额" -> readMoney(inputs.getValue("shipping"), "本笔邮费", strict)
                else -> null
            },
            payments = paymentRows.map { it.collect(strict) }
        )
    }

    private fun currentPaymentMode(): String = when {
        paymentRows.any { it.type == "全款" } -> "全款"
        paymentRows.any { it.type == "意向金" } -> "意向金+定金+尾款"
        paymentRows.any { it.type == "定金" || it.type == "尾款" } -> "定金+尾款"
        else -> ""
    }
    private fun isStagedPayment(): Boolean = currentPaymentMode() in listOf("定金+尾款", "意向金+定金+尾款")

    private fun updatePaymentMode() {
        paymentModeButton.text = currentPaymentMode().ifBlank { "请选择" }.replace("+", " + ")
        styleEditorDropdown(paymentModeButton)
    }

    private fun selectPaymentMode(mode: String) {
        val wanted = when (mode) {
            "全款" -> listOf("全款")
            "定金+尾款" -> listOf("定金", "尾款")
            else -> listOf("意向金", "定金", "尾款")
        }
        if (wanted.all { type -> paymentRows.any { it.type == type } } && mode == currentPaymentMode()) return
        val removed = paymentRows.filter { it.type in EditorRules.stages && it.type !in wanted }
        val applyMode: () -> Unit = {
            if (saving || importing) host.toast("正在保存，请稍等一下")
            else {
                rememberRaw()
                val transfer = mode == "全款" && isStagedPayment() && selectedPricing != "按部件计价"
                model.switchMode(paymentRows.map { it.collect(false) }, wanted, transfer)
            }
        }
        if (removed.any { it.hasEnteredData() }) {
            MaterialAlertDialogBuilder(requireContext()).setTitle("切换付款方式？")
                .setMessage("将移除当前方式中的${removed.joinToString("、") { it.type }}记录，其他信息保留。")
                .setNegativeButton("保留当前方式", null).setPositiveButton("切换") { _, _ -> applyMode() }.show()
        } else applyMode()
    }

    private fun renderWardrobes() {
        val wardrobes = model.state.wardrobes
        if (wardrobes.none { it.id == selectedWardrobeId }) selectedWardrobeId = wardrobes.firstOrNull()?.id.orEmpty()
        val current = wardrobes.firstOrNull { it.id == selectedWardrobeId }
        wardrobeButton.text = "添加到：${current?.name ?: "选择衣柜"}  ▾"
        wardrobeButton.contentDescription = wardrobeButton.text
        WardrobeUi.styleButton(wardrobeButton, "text")
        wardrobeButton.textSize = 11f
        wardrobeButton.setTextColor(WardrobeUi.accent)
        wardrobeButton.background = android.graphics.drawable.InsetDrawable(GradientDrawable().apply {
            setColor(WardrobeUi.soft); cornerRadius = dp(18).toFloat()
        }, 0, dp(11), 0, dp(11))
        wardrobeButton.setPadding(dp(10), 0, dp(10), 0)
        wardrobeButton.setOnClickListener { model.orderWardrobes() }
    }

    private fun selectWardrobe(id: String) {
        val wardrobe = model.state.wardrobes.firstOrNull { it.id == id } ?: return
        selectedWardrobeId = id
        selectedCategory = wardrobe.category.takeIf(CategoryCatalog::isWardrobeType).orEmpty()
        renderWardrobes()
        refreshWardrobeType()
        renderCategoryDetails()
        renderAttributes()
        changed()
    }

    private fun refreshWardrobeType() {
        categoryValue.text = selectedCategory.ifBlank { "未设置衣柜类型" }
        wardrobeTypeButton.visibility = if (selectedCategory.isBlank()) View.VISIBLE else View.GONE
    }

    private fun configureWardrobeType() {
        if (childFragmentManager.isStateSaved ||
            childFragmentManager.findFragmentByTag(NewEntryBottomSheetFragment.TAG) != null) return
        val wardrobe = model.state.wardrobes.firstOrNull { it.id == selectedWardrobeId }
        NewEntryBottomSheetFragment.newInstance(selectedWardrobeId, wardrobeOnly = true, editWardrobeId = wardrobe?.id)
            .show(childFragmentManager, NewEntryBottomSheetFragment.TAG)
    }

    private fun ensureWardrobeType(): Boolean {
        val wardrobe = model.state.wardrobes.firstOrNull { it.id == selectedWardrobeId }
        if (wardrobe == null || !CategoryCatalog.isWardrobeType(wardrobe.category)) {
            host.toast("请先为所属衣柜选择类型，已填写的内容会保留")
            configureWardrobeType()
            return false
        }
        if (selectedCategory != wardrobe.category) selectWardrobe(wardrobe.id)
        return true
    }

    private fun refreshReleaseDate() {
        releaseDateButton.text = ReleaseDate.label(attributeCache[ReleaseDate.ATTRIBUTE_KEY].orEmpty())
        WardrobeUi.buttonIcon(releaseDateButton, R.drawable.ic_plan)
        releaseDateButton.contentDescription = "商家上市日期：" + releaseDateButton.text
    }

    private fun createWardrobe() {
        if (!childFragmentManager.isStateSaved &&
            childFragmentManager.findFragmentByTag(NewEntryBottomSheetFragment.TAG) == null)
            NewEntryBottomSheetFragment.newInstance(selectedWardrobeId, wardrobeOnly = true)
                .show(childFragmentManager, NewEntryBottomSheetFragment.TAG)
    }

    private fun renderAttributes() {
        attributeInputs.forEach { (key, input) -> attributeCache[key] = input.text.toString() }
        attributeInputs.clear()
        attributesGroup.removeAllViews()
        if (!CategoryCatalog.isWardrobeType(selectedCategory)) {
            note(attributesGroup, "设置衣柜类型后显示对应的款式与细节")
            return
        }
        label(attributesGroup, "款式与细节 · 选填", bold = true)
        note(attributesGroup, "按实际商品填写即可，不确定的属性可以留空，所有建议都能手动输入。")
        CategoryCatalog.attributeNames(selectedCategory).filter { it !in inlineAttributeKeys() }.forEach { key ->
            attributeInputs[key] = field(attributesGroup, key, attributeCache[key].orEmpty(), suggestions = CategoryCatalog.suggestions(key)) {
                attributeCache[key] = attributeInputs[key]?.text?.toString().orEmpty()
            }
        }
    }

    private fun chooseParts() {
        if (partsDialog?.isShowing == true || !ensureWardrobeType()) return
        val previous = partRows.map { it.collect(false) }
        val selected = linkedSetOf<String>().apply { addAll(previous.map { it.name }) }
        val quantities = previous.groupingBy { it.name }.eachCount().toMutableMap()
        val partChoices = (previous + partCache.values).distinctBy { it.id }.groupBy { it.name }
            .mapValues { it.value.toMutableList() }.toMutableMap()
        val available = selected.toMutableList()
        val container = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.dialogTitle(container, "这套包含哪些？")
        val body = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val scroll = androidx.core.widget.NestedScrollView(requireContext()).apply {
            isFillViewport = false; isVerticalScrollBarEnabled = false
            addView(body)
        }
        val bodyHeight = minOf(dp(440), (resources.displayMetrics.heightPixels * 0.55f).toInt())
        container.addView(scroll, LinearLayout.LayoutParams(-1, bodyHeight, 1f))
        fun section(parent: LinearLayout, label: String) {
            parent.addView(TextView(requireContext()).apply {
                text = label; textSize = 12f; setTextColor(WardrobeUi.muted)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(4) })
        }
        section(body, "已选部件 · 点击改数量，× 移除")
        val selectedChips = pillGroup(body)
        val emptySelection = TextView(requireContext()).apply {
            text = "还没选择部件"; textSize = 13f; setTextColor(WardrobeUi.muted)
            setPadding(0, dp(8), 0, dp(8))
        }
        body.addView(emptySelection)
        val search = EditText(requireContext()).apply {
            hint = "搜索部件名称"; isSingleLine = true
            WardrobeUi.styleInput(this); startIcon(this, R.drawable.ic_search)
        }
        body.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val combinations = CategoryCatalog.partCombinationsFor(selectedCategory)
        val combinationChips = if (combinations.isNotEmpty()) {
            section(body, "常用组合 · 点击加选")
            pillGroup(body)
        } else null
        val choices = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        body.addView(choices)
        val customRow = LinearLayout(requireContext()).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        val custom = EditText(requireContext()).apply {
            hint = "自定义部件"; isSingleLine = true
            WardrobeUi.styleInput(this)
        }
        customRow.addView(custom, LinearLayout.LayoutParams(0, -2, 1f))
        val addCustom = Button(requireContext()).apply {
            text = ""; contentDescription = "加入自定义部件"
            WardrobeUi.styleDialogButton(this); WardrobeUi.buttonIcon(this, R.drawable.ic_add)
            setPadding(dp(11), dp(8), dp(11), dp(8)); compoundDrawablePadding = 0
        }
        customRow.addView(addCustom, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(8) })
        container.addView(customRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val footer = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        container.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        var dialog: AlertDialog? = null
        val cancel = WardrobeUi.dialogButton(footer, "取消") { dialog?.dismiss() }
        val controls = linkedMapOf<String, com.google.android.material.chip.Chip>()
        fun selectedParts(): List<ItemPart> {
            val names = LinkedHashSet(selected)
            custom.text.toString().trim().takeIf { it.isNotBlank() }?.let { names.add(it) }
            return names.flatMap { name ->
                val choices = partChoices.getOrPut(name) { mutableListOf() }
                val count = quantities[name] ?: choices.size.coerceAtLeast(1)
                while (choices.size < count) choices.add(ItemPart(name = name))
                choices.take(count)
            }
        }
        val apply = WardrobeUi.dialogButton(footer, "使用这 0 件", "primary") {
            if (replaceParts(selectedParts())) dialog?.dismiss()
        }
        cancel.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }
        apply.layoutParams = LinearLayout.LayoutParams(0, -2, 2f)
        var selectedCount = 0
        fun updateCount() {
            val name = custom.text.toString().trim()
            val extra = if (name.isBlank() || name in selected) 0
                else quantities[name] ?: partChoices[name]?.size?.coerceAtLeast(1) ?: 1
            apply.text = "使用这 ${selectedCount + extra} 件"
        }
        fun updateSelection() {
            selectedCount = 0
            controls.forEach { (name, chip) -> chip.isChecked = name in selected }
            selectedChips.removeAllViews()
            emptySelection.visibility = if (selected.isEmpty()) View.VISIBLE else View.GONE
            selected.forEach { name ->
                val count = quantities[name] ?: partChoices[name]?.size?.coerceAtLeast(1) ?: 1
                selectedCount += count
                addPill(selectedChips, "$name × $count", true) { chip ->
                    chip.isChecked = true
                    val content = WardrobeUi.dialogContent(requireContext())
                    WardrobeUi.dialogTitle(content, "$name · 数量")
                    val picker = NumberPicker(requireContext()).apply {
                        minValue = 1; maxValue = maxOf(99, count); value = count
                        wrapSelectorWheel = false; descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    }
                    content.addView(picker, LinearLayout.LayoutParams(-1, dp(150)))
                    var quantityDialog: AlertDialog? = null
                    WardrobeUi.dialogButton(content, "确定", "primary") {
                        quantities[name] = picker.value; updateSelection(); quantityDialog?.dismiss()
                    }
                    WardrobeUi.dialogButton(content, "取消") { quantityDialog?.dismiss() }
                    quantityDialog = WardrobeUi.showDialog(requireContext(), content)
                }
                (selectedChips.getChildAt(selectedChips.childCount - 1) as com.google.android.material.chip.Chip).apply {
                    isCloseIconVisible = true
                    closeIcon = requireContext().getDrawable(R.drawable.ic_close)
                    chipBackgroundColor = ColorStateList.valueOf(WardrobeUi.soft)
                    chipStrokeColor = ColorStateList.valueOf(WardrobeUi.border)
                    setTextColor(WardrobeUi.accent)
                    closeIconTint = ColorStateList.valueOf(WardrobeUi.accent)
                    closeIconSize = dp(14).toFloat()
                    closeIconContentDescription = "移除" + name
                    setOnCloseIconClickListener { selected.remove(name); updateSelection() }
                }
            }
            updateCount()
        }
        fun renderChoices() {
            model.searchParts(selectedCategory, available.toList(), search.text.toString().trim())
        }
        val results = Observer<List<CategoryCatalog.PartGroup>> { groups ->
            choices.removeAllViews(); controls.clear()
            groups.forEach { group ->
                val names = group.names
                if (names.isNotEmpty()) {
                    section(choices, group.title)
                    val groupChips = pillGroup(choices)
                    names.forEach { name ->
                        addPill(groupChips, name, name in selected) { chip ->
                            if (chip.isChecked) selected.add(name) else selected.remove(name)
                            updateSelection()
                        }
                        controls[name] = groupChips.getChildAt(groupChips.childCount - 1) as com.google.android.material.chip.Chip
                    }
                }
            }
            if (controls.isEmpty()) section(choices, "没有找到，试试添加自定义部件")
        }
        combinations.forEach { combination ->
            addPill(combinationChips!!, combination.title, false) { chip ->
                chip.isChecked = false
                selected.addAll(combination.names)
                updateSelection()
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { renderChoices() }
        })
        custom.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { updateCount() }
        })
        addCustom.setOnClickListener {
            val value = custom.text.toString().trim()
            if (value.isEmpty()) custom.error = "请填写部件名称"
            else {
                if (!available.contains(value)) available.add(value)
                selected.add(value); custom.setText("")
                if (search.text.isNotEmpty()) search.setText("") else renderChoices()
                updateSelection()
            }
        }
        model.partChoices.observe(viewLifecycleOwner, results)
        renderChoices(); updateSelection()
        dialog = WardrobeUi.showDialog(requireContext(), container, scrollable = false)
        partsDialog = dialog
        dialog.setOnDismissListener {
            model.partChoices.removeObserver(results)
            if (partsDialog === dialog) { partsDialog = null; model.closeParts() }
        }
    }

    private fun replaceParts(parts: List<ItemPart>): Boolean {
        if (saving || importing) { host.toast("正在保存，请稍等一下"); return false }
        rememberRaw()
        model.replaceParts(parts, purchaseGroups.toList(), activePurchaseGroupId)
        return true
    }

    private fun rebuildParts(info: EditorResult.Parts) {
        partInfo = info
        val parts = info.rows
        partRows.forEach { partCache[it.id] = it.collect(false) }
        partsGroup.removeAllViews(); componentPriceGroup.removeAllViews(); partRows.clear()
        parts.forEach { part ->
            partCache[part.id] = part
            val row = PartRow(part, info.labels.getValue(part.id))
            partRows.add(row); partsGroup.addView(row.sizeRoot); componentPriceGroup.addView(row.priceRoot)
        }
        compositionButton.text = if (parts.isEmpty()) "选择 / 自定义衣服组成" else info.composition
        if (parts.isEmpty()) {
            note(partsGroup, "请先在“衣服组成”中选择部件")
            note(componentPriceGroup, "请先在“衣服组成”中选择部件")
        }
        if (!building) {
            purchaseGroups.clear(); purchaseGroups.addAll(info.groups)
            refreshVisibility()
        }
        refreshPurchaseParts()
    }

    private inner class PartRow(private val original: ItemPart, private val displayName: String) {
        val sizeRoot: View = layoutInflater.inflate(R.layout.item_part_editor, partsGroup, false)
        val priceRoot: View = layoutInflater.inflate(R.layout.item_part_editor, componentPriceGroup, false)
        private val size: EditText = sizeRoot.findViewById(R.id.part_size)
        val price: EditText = priceRoot.findViewById(R.id.part_price)
        private var sizeTouched = rawValues["partTouched:${original.id}"] == "true"
        val id: String get() = original.id
        init {
            listOf(sizeRoot, priceRoot).forEach { root ->
                root.isSaveFromParentEnabled = false
                WardrobeUi.surface(root, soft = true, radius = 14)
                root.findViewById<TextView>(R.id.part_name).text = displayName
                root.findViewById<View>(R.id.part_remove).setOnClickListener {
                    replaceParts(partRows.filter { it.id != id }.map { it.collect(false) })
                }
            }
            sizeRoot.findViewById<View>(R.id.part_price).visibility = View.GONE
            priceRoot.findViewById<View>(R.id.part_size).visibility = View.GONE
            price.visibility = View.VISIBLE
            listOf(size, price).forEach { WardrobeUi.styleInput(it); it.textSize = 14f; it.isSaveEnabled = false }
            size.contentDescription = "${displayName}的尺码"
            price.contentDescription = "${displayName}的价格"
            size.setText(rawValues["partSize:${original.id}"] ?: original.sizeOverride ?: inputs["size"]?.text?.toString() ?: working.size)
            price.setText(rawValues["part:${original.id}"] ?: amountText(original.priceCents))
            (size as? AutoCompleteTextView)?.apply {
                threshold = 0; styleSuggestions(this, CategoryCatalog.sizes)
                setOnClickListener { showDropDown() }
            }
            watch(size) { sizeTouched = true }; watch(price, "part:$id")
        }
        fun fillInheritedSize() {
            if (!sizeTouched && original.sizeOverride == null) size.setText(inputs["size"]?.text?.toString().orEmpty())
        }
        fun rememberSize() {
            rawValues["partSize:${original.id}"] = size.text.toString()
            rawValues["partTouched:${original.id}"] = sizeTouched.toString()
        }
        fun rawAmount(): String = price.text.toString()
        fun collect(strict: Boolean): ItemPart = original.copy(
            sizeOverride = if (splitSizing || sizeTouched || original.sizeOverride != null) size.text.toString().trim() else null,
            priceCents = readMoney(price, "${original.name}的价格", strict && selectedPricing == "按部件计价")
        )
    }

    private fun savedGoodsPrice(strict: Boolean): Long? =
        if (selectedPricing != "按部件计价" && isStagedPayment()) null
        else readMoney(inputs.getValue("price"), "全款金额", strict && selectedPricing != "按部件计价")

    private fun choosePayment() {
        addPaymentRow(PaymentEntry(type = "其他费用", creditToGoods = false))
        changed(money = true)
    }

    private fun addPaymentRow(payment: PaymentEntry) {
        val row = PaymentRow(payment); paymentRows.add(row); paymentGroup.addView(row.root)
        if (!building) updatePaymentMode()
    }

    private inner class PaymentRow(private val original: PaymentEntry) {
        val root: View = layoutInflater.inflate(R.layout.item_payment_editor, paymentGroup, false)
        private val amount: EditText = root.findViewById(R.id.payment_amount)
        private val customName: EditText = root.findViewById(R.id.payment_name)
        private val dateButton: Button = root.findViewById(R.id.payment_date_action)
        private val linkedPrice: TextView = root.findViewById(R.id.payment_linked_price)
        private var actualDate = original.date
        private var plannedDate = original.dueDate
        val usesWholePrice = original.type == "全款" && !original.paid &&
            (rawValues["paymentLinked:" + original.id]?.toBooleanStrictOrNull()
                ?: (original.amountCents == null || original.amountCents == initialGoods))
        val id: String get() = original.id
        val type: String get() = original.type
        init {
            root.isSaveFromParentEnabled = false
            root.findViewById<TextView>(R.id.payment_type).apply {
                text = original.type
                visibility = if (type == "其他费用") View.GONE else View.VISIBLE
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor(when (original.type) {
                        "意向金" -> "#C4B0D8"
                        "定金" -> "#8BC4E8"
                        "尾款" -> "#F69AB1"
                        "邮费" -> "#F5C77C"
                        else -> "#B89CA9"
                    }))
                }
            }
            customName.visibility = if (type == "其他费用") View.VISIBLE else View.GONE
            customName.setText(original.label)
            customName.isSaveEnabled = false
            amount.isSaveEnabled = false
            amount.setText(rawValues["payment:" + id] ?: original.amountCents?.let {
                java.math.BigDecimal.valueOf(it, 2).toPlainString()
            }.orEmpty())
            amount.visibility = if (usesWholePrice) View.GONE else View.VISIBLE
            linkedPrice.visibility = if (usesWholePrice) View.VISIBLE else View.GONE
            watch(customName); watch(amount, "payment:$id")
            amount.setOnFocusChangeListener { _, focused ->
                if (!focused) {
                    val cents = readMoney(amount, original.displayName, false)
                    if (cents != null) {
                        val formatted = java.math.BigDecimal.valueOf(cents, 2).toPlainString()
                        if (amount.text.toString() != formatted) amount.setText(formatted)
                    }
                }
            }
            WardrobeUi.styleButton(dateButton, "text")
            dateButton.setTextColor(WardrobeUi.accent)
            dateButton.textSize = 11f
            dateButton.setPadding(dp(2), 0, dp(2), 0)
            dateButton.setSingleLine(false); dateButton.maxLines = 2
            dateButton.visibility = if (type == "其他费用") View.GONE else View.VISIBLE
            dateButton.setOnClickListener {
                val actual = isEffectivelyPaid()
                choosePaymentDate(if (actual) actualDate else plannedDate,
                    original.displayName + if (actual) " · 日期" else " · 计划时间") { selected ->
                    if (actual) actualDate = selected else plannedDate = selected
                    refreshDateSummary(); changed()
                }
            }
            root.findViewById<View>(R.id.payment_remove).apply {
                visibility = if (type in listOf("全款", "意向金", "定金", "尾款")) View.GONE else View.VISIBLE
                setOnClickListener {
                    paymentRows.remove(this@PaymentRow); paymentGroup.removeView(root)
                    updatePaymentMode(); changed(money = true)
                }
            }
            refreshDateSummary()
        }
        private fun isEffectivelyPaid() = PaymentCalculator.isPaid(working.copy(status = selectedStatus, purchaseGroups = emptyList()), original)
        fun rememberAmount() {
            val key = "payment:$id"
            // Component-linked full payments are derived when the captured form is resolved.
            if (usesWholePrice && selectedPricing == "按部件计价") rawValues.remove(key)
            else rawValues[key] = if (usesWholePrice) inputs["price"]?.text?.toString().orEmpty() else amount.text.toString()
        }
        fun refreshLinkedPrice(cents: Long?) {
            if (usesWholePrice) {
                linkedPrice.text = cents?.let { java.math.BigDecimal.valueOf(it, 2).toPlainString() } ?: "未填写"
            }
        }
        fun hasEnteredData(): Boolean = amount.text.isNotBlank() || original.paid ||
            actualDate.isNotBlank() || plannedDate.isNotBlank() || original.note.isNotBlank() || customName.text.isNotBlank()
        fun updatePlanVisibility() { refreshDateSummary() }
        private fun refreshDateSummary() {
            val actual = isEffectivelyPaid()
            val raw = if (actual) actualDate else plannedDate
            val parsed = TailPlanCalculator.parseDate(raw)
            dateButton.text = when {
                raw.isBlank() -> "待定"
                parsed == null -> "重新选择"
                parsed.day == null -> parsed.month.toString()
                parsed.time != null -> parsed.day.format(java.time.format.DateTimeFormatter.ofPattern(
                    if (parsed.month.year == java.time.LocalDate.now().year) "MM-dd" else "uuuu-MM-dd")) +
                    "\n" + parsed.time.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                else -> parsed.day.format(java.time.format.DateTimeFormatter.ofPattern(
                    if (parsed.month.year == java.time.LocalDate.now().year) "MM-dd" else "uuuu-MM-dd"))
            }
            dateButton.contentDescription = original.displayName + (if (actual) "日期：" else "计划时间：") + raw.ifBlank { "待定" }
        }
        fun rememberDateState() { rawValues["paymentLinked:" + id] = usesWholePrice.toString() }
        fun collect(strict: Boolean): PaymentEntry {
            if (strict) {
                require(plannedDate == original.dueDate || TailPlanCalculator.validDate(plannedDate)) { "计划时间格式不正确" }
                require(actualDate == original.date || TailPlanCalculator.validDate(actualDate)) { "日期格式不正确" }
            }
            return original.copy(
                amountCents = if (usesWholePrice) null else readMoney(amount, original.displayName, strict),
                label = if (type == "其他费用") customName.text.toString().trim() else original.label,
                dueDate = plannedDate, date = actualDate
            )
        }
    }

    private fun choosePaymentDate(initial: String, title: String, emptyLabel: String = "待定",
        allowReleasePrecision: Boolean = false, onSelected: (String) -> Unit) {
        val release = if (allowReleasePrecision) ReleaseDate.parse(initial) else null
        val parsed = release?.date ?: TailPlanCalculator.parseDate(initial)
        val now = java.time.LocalDateTime.now()
        var precision = when {
            release?.season != null -> "季节"
            release != null && release.date == null -> "年份"
            parsed?.time != null -> "具体时间"
            parsed?.day != null -> "精确日"
            parsed != null -> "月份"
            else -> "精确日"
        }
        var pendingClear = false
        val content = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.dialogTitle(content, title)
        val quickChoices = pillGroup(content)
        val precisionBox = LinearLayout(requireContext()).apply {
            orientation = if (allowReleasePrecision) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            WardrobeUi.surface(this, soft = true, radius = 14)
        }
        content.addView(precisionBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(8) })
        val releaseModes = if (allowReleasePrecision) pillGroup(precisionBox) else null
        val preview = TextView(requireContext()).apply {
            textSize = 13f; gravity = android.view.Gravity.CENTER
            setTextColor(WardrobeUi.muted)
        }
        content.addView(preview, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(4) })
        val dates = LinearLayout(requireContext()).apply { gravity = android.view.Gravity.CENTER }
        val times = LinearLayout(requireContext()).apply { gravity = android.view.Gravity.CENTER }
        fun picker(min: Int, max: Int, initialValue: Int, description: String): NumberPicker =
            NumberPicker(requireContext()).apply {
                minValue = min; maxValue = max; value = initialValue.coerceIn(min, max); wrapSelectorWheel = false
                contentDescription = description
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                if (android.os.Build.VERSION.SDK_INT >= 29) textColor = WardrobeUi.ink
            }
        val year = picker(1, 9999, release?.year ?: parsed?.month?.year ?: now.year, "年")
        val season = if (allowReleasePrecision) picker(1, ReleaseDate.seasons.size,
            ReleaseDate.seasons.indexOf(release?.season).coerceAtLeast(0) + 1, "季节").apply {
            displayedValues = ReleaseDate.seasons.toTypedArray()
        } else null
        val month = picker(1, 12, parsed?.month?.monthValue ?: now.monthValue, "月")
        val day = picker(1, java.time.YearMonth.of(year.value, month.value).lengthOfMonth(), parsed?.day?.dayOfMonth ?: now.dayOfMonth, "日")
        val hour = picker(0, 23, parsed?.time?.hour ?: now.hour, "时")
        val minute = picker(0, 59, parsed?.time?.minute ?: now.minute, "分")
        year.setFormatter { it.toString() + "年" }; month.setFormatter { it.toString() + "月" }; day.setFormatter { it.toString() + "日" }
        hour.setFormatter { String.format(java.util.Locale.ROOT, "%02d时", it) }
        minute.setFormatter { String.format(java.util.Locale.ROOT, "%02d分", it) }
        val updateDays: () -> Unit = {
            val previousDay = day.value
            day.maxValue = java.time.YearMonth.of(year.value, month.value).lengthOfMonth()
            day.value = previousDay.coerceAtMost(day.maxValue)
        }
        fun selectedValue(): String = if (pendingClear) "" else when (precision) {
            "年份" -> String.format(java.util.Locale.ROOT, "%04d", year.value)
            "季节" -> String.format(java.util.Locale.ROOT, "%04d年%s", year.value,
                ReleaseDate.seasons[requireNotNull(season).value - 1])
            "月份" -> String.format(java.util.Locale.ROOT, "%04d-%02d", year.value, month.value)
            "精确日" -> String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", year.value, month.value, day.value)
            else -> String.format(java.util.Locale.ROOT, "%04d-%02d-%02d %02d:%02d", year.value, month.value, day.value, hour.value, minute.value)
        }
        val modeButtons = linkedMapOf<String, Button>()
        fun updateSelection() {
            month.visibility = if (precision in listOf("年份", "季节")) View.GONE else View.VISIBLE
            season?.visibility = if (precision == "季节") View.VISIBLE else View.GONE
            day.visibility = if (precision in listOf("精确日", "具体时间")) View.VISIBLE else View.GONE
            times.visibility = if (precision == "具体时间") View.VISIBLE else View.GONE
            modeButtons.forEach { (value, button) ->
                val active = value == precision
                button.isSelected = active
                if (button is com.google.android.material.chip.Chip) button.isChecked = active
                else {
                    button.setTextColor(if (active) WardrobeUi.accent else WardrobeUi.muted)
                    button.background = GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(if (active) Color.WHITE else Color.TRANSPARENT)
                    }
                }
            }
            preview.text = if (allowReleasePrecision) ReleaseDate.label(selectedValue())
                else selectedValue().ifBlank { if (emptyLabel == "清空") "未填写" else "待定" }
            dates.alpha = if (pendingClear) 0.5f else 1f
            times.alpha = dates.alpha
        }
        year.setOnValueChangedListener { _, _, _ -> updateDays(); pendingClear = false; updateSelection() }
        month.setOnValueChangedListener { _, _, _ -> updateDays(); pendingClear = false; updateSelection() }
        listOfNotNull(season, day, hour, minute).forEach { picker ->
            picker.setOnValueChangedListener { _, _, _ -> pendingClear = false; updateSelection() }
        }
        val modes = if (allowReleasePrecision) listOf("年份", "季节", "月份", "精确日", "具体时间")
            else listOf("月份", "精确日", "具体时间")
        modes.forEach { mode ->
            if (releaseModes != null) {
                val title = when (mode) {
                    "年份" -> "仅年份"; "季节" -> "年份＋季节"; "月份" -> "年月"
                    "精确日" -> "具体日期"; else -> mode
                }
                addPill(releaseModes, title, precision == mode) {
                    precision = mode; pendingClear = false; updateSelection()
                }
                modeButtons[mode] = releaseModes.getChildAt(releaseModes.childCount - 1) as Button
                return@forEach
            }
            val button = Button(requireContext()).apply {
                text = when (mode) { "月份" -> "只到月份"; "精确日" -> "精确到日"; else -> mode }
                WardrobeUi.styleDialogButton(this, "text"); textSize = 13f
                minHeight = dp(40); minimumHeight = dp(40)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                setOnClickListener {
                    if (precision != mode || pendingClear) {
                        precision = mode; pendingClear = false; updateSelection()
                    }
                }
            }
            modeButtons[mode] = button
            precisionBox.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        listOf("今天", "本月底", "下月1号", "清空").forEach { label ->
            addPill(quickChoices, label, false) { chip ->
                chip.isChecked = false
                if (label == "清空") pendingClear = true
                else {
                    val target = when (label) {
                        "本月底" -> java.time.YearMonth.from(now).atEndOfMonth()
                        "下月1号" -> java.time.YearMonth.from(now).plusMonths(1).atDay(1)
                        else -> now.toLocalDate()
                    }
                    year.value = target.year; month.value = target.monthValue
                    updateDays(); day.value = target.dayOfMonth
                    precision = "精确日"; pendingClear = false
                }
                updateSelection()
            }
        }
        listOfNotNull(year, season, month, day).forEach { dates.addView(it, LinearLayout.LayoutParams(0, dp(150), 1f)) }
        listOf(hour, minute).forEach { times.addView(it, LinearLayout.LayoutParams(0, dp(126), 1f)) }
        content.addView(dates); content.addView(times); updateSelection()
        val footer = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        content.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        var dialog: AlertDialog? = null
        val cancel = WardrobeUi.dialogButton(footer, "取消") { dialog?.dismiss() }
        val confirm = WardrobeUi.dialogButton(footer, "确定", "primary") {
            onSelected(selectedValue())
            dialog?.dismiss()
        }
        cancel.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }
        confirm.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        dialog = WardrobeUi.showDialog(requireContext(), content)
    }

    private fun refreshVisibility() {
        if (!::partsSection.isInitialized || !::wholePriceGroup.isInitialized) return
        val splitPrice = selectedPricing == "按部件计价"
        singleSizeGroup.visibility = if (splitSizing) View.GONE else View.VISIBLE
        partsSection.visibility = if (splitSizing) View.VISIBLE else View.GONE
        componentPriceGroup.visibility = if (splitPrice) View.VISIBLE else View.GONE
        componentPriceSummary.visibility = if (splitPrice) View.VISIBLE else View.GONE
        wholePriceGroup.visibility = if (splitPrice || isStagedPayment()) View.GONE else View.VISIBLE
        inputs["shipping"]?.visibility = if (selectedShipping == "金额") View.VISIBLE else View.GONE
        paymentRows.forEach { it.updatePlanVisibility() }
        if (purchaseGroups.isNotEmpty()) {
            partRows.forEach { it.priceRoot.visibility = if (it.id in partInfo.activeIds) View.VISIBLE else View.GONE }
        }
        refreshPurchaseParts()
    }

    private fun refreshMoney() {
        if (building || !::paymentSummary.isInitialized || !inputs.containsKey("notes")) return
        linkedPriceRows = paymentRows.filter { it.usesWholePrice }
        model.preview(capture(false, pricesOnly = true))
    }

    private fun showTotals(result: Result<EditorTotals>) {
        linkedPriceRows.forEach { it.refreshLinkedPrice(result.getOrNull()?.goods) }
        result.onSuccess { totals ->
            fun totalText(value: Long?) = value?.let { PaymentCalculator.format(it) } ?: "金额未填完整"
            componentPriceSummary.text = "部件合计 " + PaymentCalculator.format(totals.goods)
            paymentSummary.text = if (!totals.grouped) "总价（含邮费及其他费用） " + totalText(totals.current)
                else "本笔总价 " + totalText(totals.current) +
                    "\n整套总价 " + totalText(totals.total) + "（含邮费及其他费用）"
        }.onFailure { error ->
            componentPriceSummary.text = "部件合计待确认"
            paymentSummary.text = error.message ?: "金额尚未填完整，可以先保留草稿。"
        }
    }

    private val refreshPhotoStrip: () -> Unit = ::renderPhotos

    private fun releasePhotoStrip() {
        if (!::photoRow.isInitialized) return
        (photoRow.parent as? HorizontalScrollView)?.setOnScrollChangeListener(null as View.OnScrollChangeListener?)
        photoViews.values.forEach { photoStore.clear(it) }
        photoViews.clear()
        photoRow.removeAllViews()
    }

    private fun renderPhotos() {
        if (!::photoRow.isInitialized || !isAdded) return
        val scroll = photoRow.parent as? HorizontalScrollView ?: return
        photoRow.minimumWidth = photos.size * (dp(104) + dp(8))
        scroll.visibility = if (photos.isEmpty()) View.GONE else View.VISIBLE
        bindPhotoWindow(scroll)
    }

    // Keep only visible cards and one neighbor on each side, even for very large imports.
    private fun bindPhotoWindow(scroll: HorizontalScrollView) {
        if (!isAdded || photoRow.parent !== scroll) return
        val stride = dp(104) + dp(8)
        val width = scroll.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val maxOffset = (photoRow.minimumWidth - width).coerceAtLeast(0)
        val offset = if (scroll.layoutDirection == View.LAYOUT_DIRECTION_RTL) maxOffset - scroll.scrollX else scroll.scrollX
        val start = offset.coerceIn(0, maxOffset)
        val range = maxOf(0, start / stride - 1)..minOf(photos.lastIndex, (start + width - 1) / stride + 1)
        val iterator = photoViews.iterator()
        while (iterator.hasNext()) {
            val (index, photo) = iterator.next()
            val card = photo.parent as View
            if (index in range && card.tag == photos[index]) continue
            photoStore.clear(photo)
            photoRow.removeView(card)
            iterator.remove()
        }
        for (index in range) {
            if (index in photoViews) continue
            val name = photos[index]
            val card = FrameLayout(requireContext())
            WardrobeUi.surface(card, soft = true, radius = 14)
            card.clipToOutline = true
            card.tag = name
            photoRow.addView(card, FrameLayout.LayoutParams(dp(104), dp(122)).apply {
                gravity = android.view.Gravity.START or android.view.Gravity.TOP
                marginStart = index * stride; topMargin = dp(3)
            })
            val photo = ImageView(requireContext()).apply {
                contentDescription = (if (index == 0) "主图，" else "") + "第" + (index + 1) + "张照片，点击预览"
                setOnClickListener {
                    if (childFragmentManager.findFragmentByTag("photo_preview") == null && !childFragmentManager.isStateSaved)
                        ImagePreviewDialogFragment.newInstance(name, photos.firstOrNull() == name).show(childFragmentManager, "photo_preview")
                }
            }
            card.addView(photo, FrameLayout.LayoutParams(-1, -1))
            photoViews[index] = photo
            photoStore.loadThumbnail(name, photo, dp(122))
            if (index == 0) {
                val badge = TextView(requireContext()).apply {
                    text = "主图"; textSize = 10f; setTextColor(Color.WHITE); setPadding(dp(7), dp(2), dp(7), dp(2))
                    background = GradientDrawable().apply {
                        setColor(WardrobeUi.accent); cornerRadius = dp(8).toFloat()
                    }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                card.addView(badge, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.START).apply {
                    leftMargin = dp(6); bottomMargin = dp(6)
                })
            }
            val remove = ImageButton(requireContext()).apply {
                setImageResource(R.drawable.ic_close)
                imageTintList = android.content.res.ColorStateList.valueOf(WardrobeUi.danger)
                setPadding(dp(17), dp(17), dp(17), dp(17))
                background = android.graphics.drawable.InsetDrawable(GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(Color.parseColor("#EEFFFFFF"))
                }, dp(12))
                contentDescription = "移除第" + (index + 1) + "张图片"
                setOnClickListener { photos.remove(name); refreshPhotoStrip(); changed() }
            }
            card.addView(remove, FrameLayout.LayoutParams(dp(48), dp(48), android.view.Gravity.TOP or android.view.Gravity.END))
        }
    }

    private fun capture(strict: Boolean, pricesOnly: Boolean = false): EditorSnapshot {
        fun value(key: String): String = inputs[key]?.text?.toString()?.trim().orEmpty()
        val groups = collectPurchases(strict)
        val grouped = groups.isNotEmpty()
        val financial = working.copy(
            status = if (grouped) working.status else selectedStatus,
            priceCents = if (grouped) working.priceCents else savedGoodsPrice(strict),
            pricingMode = selectedPricing, shippingMode = if (grouped) working.shippingMode else selectedShipping,
            shippingCents = if (grouped) working.shippingCents else when (selectedShipping) {
                "包邮" -> 0L
                "金额" -> readMoney(inputs.getValue("shipping"), "邮费", strict)
                else -> null
            },
            parts = partRows.map { it.collect(strict) },
            payments = if (grouped) working.payments else paymentRows.map { it.collect(strict) },
            purchaseGroups = groups
        )
        val updated = if (pricesOnly) financial else financial.copy(
            wardrobeId = selectedWardrobeId, name = value("name"), category = selectedCategory.ifBlank { working.category },
            isSet = isSet || partRows.isNotEmpty(), size = value("size"), splitSizing = splitSizing,
            shop = value("shop"), brand = value("brand"), platform = value("platform"), link = value("link"),
            color = value("color"), notes = value("notes"), tags = value("tags"),
            attributes = (attributeCache + attributeInputs.mapValues { it.value.text.toString().trim() })
                .filterValues { it.isNotBlank() }, photos = photos.toList()
        )
        return EditorSnapshot(working, updated, activePurchaseGroupId, linkedPayments(), model.original, model.originalDraft)
    }

    private fun readMoney(input: EditText, description: String, strict: Boolean): Long? {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return null
        return try {
            val cents = PaymentCalculator.parseCents(text) ?: throw IllegalArgumentException("金额格式不正确")
            require(cents >= 0L) { "金额不能为负数" }; cents
        } catch (error: Exception) {
            if (strict) {
                input.error = "请输入非负金额，最多两位小数"; input.requestFocus()
                throw IllegalArgumentException("$description：请输入有效金额，最多两位小数", error)
            }
            null
        }
    }

    private fun saveItem() {
        if (model.original == null || model.originalDraft == null) {
            save(draft = false)
            return
        }
        MaterialAlertDialogBuilder(requireContext()).setTitle("用草稿更新原收藏？")
            .setMessage("保存后将用本次填写内容替换原收藏，并移除这份草稿。")
            .setNegativeButton("继续填写", null)
            .setPositiveButton("确认保存") { _, _ -> save(draft = false) }.show()
    }

    private fun saveDraft(onLeave: (() -> Unit)? = null) = save(draft = true, onLeave = onLeave)

    private fun save(draft: Boolean, onLeave: (() -> Unit)? = null) {
        if (!formReady || saving) return
        if (importing) { host.toast("照片正在保存，请稍等一下"); return }
        if (!ensureWardrobeType()) return
        try {
            val input = capture(true)
            if (!draft && inputs["name"]?.text.isNullOrBlank()) {
                inputs["name"]?.error = "请填写名称"; inputs["name"]?.requestFocus()
                throw IllegalArgumentException("请给这件宝贝填写名称")
            }
            afterDraft = onLeave
            if (onLeave != null) leavePrompt?.setCancelable(false)
            model.save(input, draft, onLeave != null)
        } catch (error: Exception) {
            afterDraft = null
            leavePrompt?.setCancelable(true)
            host.toast(error.message ?: if (draft) "草稿暂时未能保存，填写内容还在这里" else "暂时未能保存，请稍后重试")
        }
    }

    private var leavePrompt: AlertDialog? = null
    fun requestLeave(onLeave: () -> Unit) {
        if (!formReady) return
        if (importing || saving) { host.toast("正在保存，请稍等一下"); return }
        if (!dirty) { onLeave(); return }
        if (leavePrompt?.isShowing == true) return
        val content = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.warningBadge(content)
        WardrobeUi.dialogTitle(content, "这次填写还没保存", "存成草稿后可以在「我的 → 草稿箱」继续，不会覆盖原来那条记录。", centered = true)
        WardrobeUi.dialogButton(content, "保存草稿并离开", "primary") {
            saveDraft(onLeave)
        }
        WardrobeUi.dialogButton(content, "继续填写") { if (!saving) leavePrompt?.dismiss() }
        WardrobeUi.dialogButton(content, "放弃这次修改", "danger") {
            if (!saving) { dirty = false; leavePrompt?.dismiss(); onLeave() }
        }
        leavePrompt = WardrobeUi.showDialog(requireContext(), content)
    }
    private fun rememberRaw() {
        inputs["price"]?.let { rawValues[financeRawKey("price")] = it.text.toString() }
        inputs["shipping"]?.let { rawValues[financeRawKey("shipping")] = it.text.toString() }
        partRows.forEach { rawValues["part:${it.id}"] = it.rawAmount(); it.rememberSize(); partCache[it.id] = it.collect(false) }
        paymentRows.forEach { it.rememberAmount(); it.rememberDateState() }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        if (formReady && inputs.containsKey("notes")) {
            rememberRaw(); pendingForm = capture(false)
        }
        outState.putString("activePurchaseGroupId", activePurchaseGroupId)
        if (pendingForm != null) outState.putSerializable("editorCapture", pendingForm)
        else if (::working.isInitialized) outState.putSerializable("editorItem", working)
        outState.putSerializable("editorRaw", HashMap(rawValues))
        outState.putSerializable("editorPartCache", HashMap(partCache))
        outState.putBoolean("editorDirty", dirty)
        outState.putString("loadedDraftId", loadedDraftId)
        outState.putString("editorPendingCapture", if (importing) model.pendingCapture else pendingCapture)
        outState.putStringArrayList("editorPendingImages", ArrayList(if (importing) model.pendingUris else pendingUris))
        super.onSaveInstanceState(outState)
    }
    override fun onDestroyView() {
        if (formReady && inputs.containsKey("notes")) {
            rememberRaw(); pendingForm = capture(false)
        }
        releasePhotoStrip()
        formReady = false; afterDraft = null; disabledOnSave.clear()
        if (partsDialog != null) { partsDialog?.dismiss(); partsDialog = null; model.closeParts() }
        leavePrompt?.dismiss(); leavePrompt = null
        super.onDestroyView()
    }
    private fun section(title: String): LinearLayout {
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        WardrobeUi.surface(container, radius = 22)
        fields.addView(container, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        label(container, title, bold = true)
        return container
    }

    private fun formRow(parent: LinearLayout, title: String, required: Boolean = false): LinearLayout {
        val stacked = resources.configuration.fontScale > 1.3f || resources.configuration.screenWidthDp < 340
        val row = LinearLayout(requireContext()).apply {
            orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(0, dp(7), 0, dp(7))
        }
        parent.addView(row, LinearLayout.LayoutParams(-1, -2))
        parent.addView(View(requireContext()).apply { setBackgroundColor(WardrobeUi.border) },
            LinearLayout.LayoutParams(-1, dp(1)))
        val label = TextView(requireContext()).apply {
            text = title + if (required) "\n必填" else ""
            textSize = 12f; setTextColor(WardrobeUi.muted)
            setPadding(0, dp(13), dp(8), dp(5))
        }
        row.addView(label, LinearLayout.LayoutParams(if (stacked) -1 else dp(64), -2))
        return LinearLayout(requireContext()).also {
            it.orientation = LinearLayout.VERTICAL
            row.addView(it, if (stacked) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun pillGroup(parent: LinearLayout) = com.google.android.material.chip.ChipGroup(requireContext()).also {
        it.isSingleLine = false
        it.chipSpacingHorizontal = dp(6); it.chipSpacingVertical = 0
        parent.addView(it, LinearLayout.LayoutParams(-1, -2))
    }

    private fun addPill(group: com.google.android.material.chip.ChipGroup, title: String, checked: Boolean,
        onClick: (com.google.android.material.chip.Chip) -> Unit) {
        val colors = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val chip = com.google.android.material.chip.Chip(requireContext()).apply {
            text = title; textSize = 12f; isCheckable = true; isChecked = checked
            isCheckedIconVisible = false
            rippleColor = ColorStateList.valueOf(Color.TRANSPARENT)
            chipCornerRadius = dp(16).toFloat()
            chipMinHeight = dp(32).toFloat()
            setEnsureMinTouchTargetSize(true)
            chipStrokeWidth = dp(1).toFloat()
            chipStrokeColor = ColorStateList.valueOf(WardrobeUi.border)
            chipBackgroundColor = ColorStateList(colors, intArrayOf(WardrobeUi.accent, Color.WHITE))
            setTextColor(ColorStateList(colors, intArrayOf(Color.WHITE, WardrobeUi.ink)))
            chipStartPadding = dp(6).toFloat(); chipEndPadding = dp(6).toFloat()
            textStartPadding = dp(4).toFloat(); textEndPadding = dp(4).toFloat()
            setOnClickListener { onClick(this) }
        }
        group.addView(chip)
    }

    private fun optionPills(parent: LinearLayout, options: List<String>, initial: String, onChange: (String) -> Unit) {
        val group = pillGroup(parent)
        var selectedValue = initial
        (options + initial.takeIf { it.isNotBlank() }.orEmpty()).filter { it.isNotBlank() }.distinct().forEach { value ->
            addPill(group, value, value == initial) { selected ->
                for (index in 0 until group.childCount)
                    (group.getChildAt(index) as? com.google.android.material.chip.Chip)?.isChecked = group.getChildAt(index) === selected
                if (selectedValue != value) {
                    selectedValue = value
                    onChange(value)
                }
            }
        }
    }

    private fun startIcon(view: TextView, resource: Int) {
        val icon = requireContext().getDrawable(resource)!!.mutate().apply {
            setTint(WardrobeUi.muted); setBounds(0, 0, dp(18), dp(18))
        }
        view.setCompoundDrawablesRelative(icon, null, null, null)
        view.compoundDrawablePadding = dp(8)
    }

    private fun selectionMark() = requireContext().getDrawable(R.drawable.ic_check)!!.mutate().apply {
        setTint(WardrobeUi.selectionPink)
        setBounds(0, 0, dp(20), dp(20))
    }

    private fun styleChoice(control: CompoundButton) {
        fun rowBackground(color: Int, stroke: Int) = GradientDrawable().apply {
            setColor(color); cornerRadius = dp(10).toFloat(); setStroke(dp(1), stroke)
        }
        control.apply {
            minHeight = dp(48); textSize = 13f
            setSingleLine(false); ellipsize = null
            gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(WardrobeUi.accent, WardrobeUi.ink)))
            buttonDrawable = null
            backgroundTintList = null
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_checked), rowBackground(WardrobeUi.soft, WardrobeUi.border))
                addState(intArrayOf(), rowBackground(Color.WHITE, WardrobeUi.border))
            }
            val marker = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_checked), selectionMark())
                addState(intArrayOf(), GradientDrawable().apply {
                    setColor(Color.WHITE); cornerRadius = dp(5).toFloat()
                    setStroke(dp(1), WardrobeUi.border); setSize(dp(20), dp(20))
                })
                setBounds(0, 0, dp(20), dp(20))
            }
            setCompoundDrawablesRelative(null, null, marker, null)
            compoundDrawablePadding = dp(8)
        }
    }

    private fun dropdownShape() = GradientDrawable().apply {
        setColor(Color.WHITE); cornerRadius = dp(10).toFloat()
        setStroke(dp(1), WardrobeUi.border)
    }

    private fun styleEditorDropdown(button: Button) {
        WardrobeUi.styleButton(button, "secondary")
        button.background = dropdownShape()
        button.textSize = 13f; button.setTextColor(WardrobeUi.ink)
        button.minHeight = dp(48); button.minimumHeight = dp(48)
        button.setPadding(dp(12), dp(8), dp(12), dp(8))
        button.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        val arrow = android.graphics.drawable.RotateDrawable().apply {
            drawable = requireContext().getDrawable(R.drawable.ic_back)?.mutate()?.apply { setTint(WardrobeUi.muted) }
            fromDegrees = -90f; toDegrees = -90f
            setBounds(0, 0, dp(16), dp(16))
        }
        button.setCompoundDrawablesRelative(null, null, arrow, null)
        button.compoundDrawablePadding = dp(8)
    }

    private fun showEditorDropdown(anchor: View, values: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
        val list = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(requireContext()).apply {
            addView(list); background = dropdownShape(); clipToOutline = true
            setPadding(dp(1), dp(1), dp(1), dp(1))
        }
        val width = anchor.width.coerceAtLeast(dp(218)).coerceAtMost(resources.displayMetrics.widthPixels - dp(24))
        val popup = PopupWindow(scroll, width, -2, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8).toFloat()
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        }
        values.forEachIndexed { index, value ->
            val row = LinearLayout(requireContext()).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                minimumHeight = dp(48)
                setBackgroundColor(if (index == selectedIndex) WardrobeUi.soft else Color.WHITE)
                isClickable = true; isFocusable = true
                contentDescription = value + if (index == selectedIndex) "，已选中" else ""
            }
            val icon = when {
                anchor === wardrobeButton -> if (index == values.lastIndex) R.drawable.ic_add else R.drawable.ic_wardrobe
                values == listOf("从相册选择", "拍照") -> if (index == 0) R.drawable.ic_image_upload else R.drawable.ic_camera
                else -> null
            }
            if (icon != null) row.addView(ImageView(requireContext()).apply {
                setImageResource(icon); imageTintList = ColorStateList.valueOf(
                    if (index == selectedIndex) WardrobeUi.accent else WardrobeUi.ink)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            row.addView(TextView(requireContext()).apply {
                text = value; textSize = 13f; setSingleLine(false); ellipsize = null
                setTextColor(if (index == selectedIndex) WardrobeUi.accent else WardrobeUi.ink)
                if (index == selectedIndex) setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(ImageView(requireContext()).apply {
                setImageResource(R.drawable.ic_check)
                imageTintList = ColorStateList.valueOf(WardrobeUi.selectionPink)
                visibility = if (index == selectedIndex) View.VISIBLE else View.INVISIBLE
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) })
            row.setOnClickListener {
                popup.dismiss()
                if (index != selectedIndex) onSelect(index)
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        if (values.size > 6) popup.height = dp(290)
        val location = IntArray(2); anchor.getLocationOnScreen(location)
        val offset = (resources.displayMetrics.widthPixels - dp(12) - location[0] - width).coerceAtMost(0)
        popup.showAsDropDown(anchor, offset, dp(4))
    }

    private fun styleSuggestions(input: AutoCompleteTextView, suggestions: List<String>) {
        input.setDropDownBackgroundDrawable(dropdownShape())
        input.setAdapter(object : ArrayAdapter<String>(requireContext(), android.R.layout.simple_dropdown_item_1line, suggestions) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                return (super.getView(position, convertView, parent) as TextView).apply {
                    val value = getItem(position).orEmpty()
                    val selected = value == input.text.toString()
                    text = value; setSingleLine(false); ellipsize = null
                    textSize = 13f; minHeight = dp(48)
                    layoutParams = (layoutParams ?: AbsListView.LayoutParams(-1, -2)).apply {
                        height = ViewGroup.LayoutParams.WRAP_CONTENT
                    }
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    setTextColor(if (selected) WardrobeUi.accent else WardrobeUi.ink)
                    setBackgroundColor(if (selected) WardrobeUi.soft else Color.WHITE)
                    setCompoundDrawablesRelative(null, null, if (selected) selectionMark() else null, null)
                    compoundDrawablePadding = dp(8)
                }
            }
        })
    }

    private fun column(parent: LinearLayout): LinearLayout = LinearLayout(requireContext()).also {
        it.orientation = LinearLayout.VERTICAL; parent.addView(it, LinearLayout.LayoutParams(-1, -2))
    }
    private fun label(parent: LinearLayout, title: String, bold: Boolean = false): TextView = TextView(requireContext()).also {
        it.text = title
        WardrobeUi.styleText(it, heading = bold)
        it.textSize = if (bold) 17f else 13f
        it.setPadding(0, dp(10), 0, dp(7))
        parent.addView(it, LinearLayout.LayoutParams(-1, -2))
    }

    private fun note(parent: LinearLayout, message: String) {
        val text = TextView(requireContext()).apply {
            this.text = message
            WardrobeUi.styleText(this)
            textSize = 12f
            setPadding(0, dp(5), 0, dp(10))
        }
        parent.addView(text, LinearLayout.LayoutParams(-1, -2))
    }

    private fun field(parent: LinearLayout, title: String, value: String, hint: String = "选填",
        multiline: Boolean = false, moneyKey: String? = null, suggestions: List<String> = emptyList(),
        onChange: (() -> Unit)? = null): EditText {
        val target = if (title.isNotBlank()) formRow(parent, title.removeSuffix(" *"), required = title.endsWith(" *")) else parent
        val input: EditText = if (suggestions.isEmpty()) EditText(requireContext()) else {
            AutoCompleteTextView(requireContext()).apply {
                threshold = 0
                styleSuggestions(this, suggestions)
                setOnClickListener { showDropDown() }
            }
        }
        input.hint = hint; input.textSize = 15f; input.setTextColor(WardrobeUi.ink); input.minHeight = dp(48)
        input.inputType = when {
            moneyKey != null -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        input.isSingleLine = !multiline
        if (multiline) input.minLines = 3
        input.setText(value); WardrobeUi.styleInput(input); target.addView(input, LinearLayout.LayoutParams(-1, -2)); watch(input, moneyKey, onChange)
        return input
    }
    private fun watch(input: EditText, moneyKey: String? = null, onChange: (() -> Unit)? = null) {
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (building) return
                onChange?.invoke()
                changed()
                if (moneyKey != null) model.editAmount(moneyKey, s?.toString().orEmpty())
            }
        })
    }
    private fun choiceAdapter(values: List<String>): ArrayAdapter<String> =
        object : ArrayAdapter<String>(requireContext(), android.R.layout.simple_spinner_item, values) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                return super.getView(position, convertView, parent).also { row ->
                    (row as? TextView)?.apply {
                        WardrobeUi.styleText(this)
                        textSize = 15f
                        setTextColor(WardrobeUi.ink)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        val arrow = android.graphics.drawable.RotateDrawable().apply {
                            drawable = requireContext().getDrawable(R.drawable.ic_back)
                            fromDegrees = -90f; toDegrees = -90f
                            setBounds(0, 0, dp(18), dp(18))
                        }
                        setCompoundDrawablesRelative(null, null, arrow, null)
                        compoundDrawablePadding = dp(8)
                        setPadding(dp(4), dp(8), dp(4), dp(8))
                    }
                }
            }
            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                super.getDropDownView(position, convertView, parent).also { row ->
                    (row as? TextView)?.apply {
                        WardrobeUi.styleText(this); setTextColor(WardrobeUi.ink); textSize = 15f
                        minHeight = dp(48); setPadding(dp(16), dp(12), dp(16), dp(12))
                    }
                }
        }.apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

    private fun choice(parent: LinearLayout, title: String, options: List<String>, initial: String, onChange: (String) -> Unit): Spinner {
        val target = formRow(parent, title)
        val values = if (initial.isNotBlank() && initial !in options) options + initial else options
        val spinner = Spinner(requireContext())
        spinner.adapter = choiceAdapter(values)
        WardrobeUi.surface(spinner, soft = true, radius = 14)
        spinner.setPadding(dp(12), 0, dp(12), 0)
        spinner.setSelection(values.indexOf(initial).coerceAtLeast(0))
        var lastValue = initial
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, selectedView: View?, position: Int, id: Long) {
                val value = values.getOrNull(position) ?: return
                if (value != lastValue) { lastValue = value; onChange(value) }
            }
        }
        target.addView(spinner, LinearLayout.LayoutParams(-1, dp(48))); return spinner
    }
    private fun button(parent: LinearLayout, title: String, action: () -> Unit): Button = Button(requireContext()).also {
        it.text = title
        WardrobeUi.styleButton(it, if (title == "移除") "danger" else "secondary")
        it.textSize = 13f
        it.setOnClickListener { action() }
        parent.addView(it, LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(8)
            gravity = android.view.Gravity.START
        })
    }

    private fun changed(money: Boolean = false) { if (!building) { dirty = true; if (money) refreshMoney() } }
    private fun amountText(cents: Long?): String = cents?.let {
        java.math.BigDecimal.valueOf(it, 2).stripTrailingZeros().toPlainString()
    }.orEmpty()
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    companion object {
        fun newInstance(itemId: String? = null, wardrobeId: String? = null, draftId: String? = null, copyFromId: String? = null): ItemEditorFragment =
            ItemEditorFragment().apply {
                arguments = Bundle().apply {
                    putString("itemId", itemId); putString("wardrobeId", wardrobeId)
                    putString("draftId", draftId); putString("copyFromId", copyFromId)
                }
            }
    }
}
