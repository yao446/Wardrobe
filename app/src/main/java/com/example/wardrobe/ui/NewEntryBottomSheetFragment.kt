package com.example.wardrobe.ui

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.viewmodel.NewEntryViewModel
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.wardrobe.MainActivity
import com.example.wardrobe.R
import com.example.wardrobe.data.CategoryCatalog
import com.example.wardrobe.model.Wardrobe
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.util.UUID

class NewEntryBottomSheetFragment : AppCompatDialogFragment() {
    private val host get() = requireActivity() as MainActivity
    private var views: Views? = null
    private var selectedWardrobeId: String? = null
    private var wardrobeOnly = false
    private var editWardrobeId: String? = null
    private var tab = 0
    private var method = "normal"
    private val floating get() = wardrobeOnly || editWardrobeId != null
    private val wardrobeForm get() = tab == 1 || floating || repairWardrobeId != null
    private var name = ""
    private var category = ""
    private var description = ""
    private var repairWardrobeId: String? = null
    private var newWardrobeDraft: Bundle? = null
    private var newWardrobeId = UUID.randomUUID().toString()
    private val model by lazy { ViewModelProvider(this)[NewEntryViewModel::class.java] }
    private val saving get() = model.saving
    private lateinit var options: NewEntryViewModel.Options
    private var initialized = false
    private var lastActionAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wardrobeOnly = arguments?.getBoolean(ARG_ONLY) == true
        editWardrobeId = arguments?.getString(ARG_EDIT)
        repairWardrobeId = savedInstanceState?.getString(STATE_REPAIR)
        newWardrobeDraft = savedInstanceState?.getBundle(STATE_CREATE_DRAFT)
        selectedWardrobeId = savedInstanceState?.getString(STATE_SELECTED) ?: arguments?.getString(ARG_SELECTED)
        tab = savedInstanceState?.getInt(STATE_TAB)
            ?: if (wardrobeOnly || editWardrobeId != null) 1 else 0
        initialized = savedInstanceState?.containsKey(STATE_NAME) == true
        name = savedInstanceState?.getString(STATE_NAME).orEmpty()
        category = savedInstanceState?.getString(STATE_CATEGORY).orEmpty()
        description = savedInstanceState?.getString(STATE_DESCRIPTION).orEmpty()
        newWardrobeId = savedInstanceState?.getString(STATE_NEW_ID) ?: newWardrobeId
        method = savedInstanceState?.getString(STATE_METHOD)?.takeIf { it == "recognition" } ?: "normal"
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        (if (floating) super.onCreateDialog(savedInstanceState) else BottomSheetDialog(requireContext(), theme)).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.bottom_sheet_create, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.visibility = View.INVISIBLE
        model.updates.observe(viewLifecycleOwner) { model.prepare(it) }
        model.options.observe(viewLifecycleOwner) { choices ->
            options = choices
            if (!initialized) {
                val existing = choices.byId[repairWardrobeId ?: editWardrobeId]
                selectedWardrobeId = selectedWardrobeId ?: choices.selected
                name = existing?.name.orEmpty()
                category = existing?.category.orEmpty()
                description = existing?.description.orEmpty()
                initialized = true
            }
            if (views == null) {
                bind(view)
                view.visibility = View.VISIBLE
            } else renderWardrobes()
            showSaving()
        }
        model.result.observe(viewLifecycleOwner) { event ->
            event.take()?.onSuccess { saved(it) }?.onFailure {
                host.toast(it.message ?: "衣柜暂时未能保存，填写内容已保留")
            }
        }
    }

    private fun bind(view: View) {
        val ui = Views(view)
        views = ui
        val radius = dp(24).toFloat()
        view.background = GradientDrawable().apply {
            setColor(Color.WHITE)
            if (floating) cornerRadius = radius
            else cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        }
        view.clipToOutline = true
        ui.handle.visibility = if (floating) View.GONE else View.VISIBLE
        ui.handle.background = rounded(Color.parseColor("#EEDDE5"), 3)
        ui.tabs.background = rounded(SOFT, 28)
        ui.titleIcon.setImageResource(if (floating) R.drawable.ic_wardrobe else R.drawable.ic_add)
        ui.titleIcon.imageTintList = ColorStateList.valueOf(if (floating) Color.parseColor("#79A9DF") else PINK)
        listOf(ui.name, ui.description).forEach {
            WardrobeUi.styleInput(it)
            it.isSaveEnabled = false
            it.textSize = 13f
            it.minHeight = dp(48)
            it.setPadding(dp(12), dp(10), dp(12), dp(10))
            it.background = rounded(Color.parseColor("#FFFAFC"), 12, BORDER)
        }
        ui.name.setText(name)
        ui.description.setText(description)
        watch(ui.name) { name = it }
        watch(ui.description) { description = it }
        listOf(ui.itemTab, ui.wardrobeTab).forEach { styleButton(it, isTab = true) }
        ui.itemTab.setOnClickListener { selectTab(0) }
        ui.wardrobeTab.setOnClickListener { selectTab(1) }
        ui.cancel.apply {
            styleButton(this)
            setOnClickListener {
                if (repairWardrobeId != null && !floating) finishTypeRepair()
                else closeSheet()
            }
        }
        ui.save.apply {
            styleButton(this, primary = true)
            setOnClickListener { if (wardrobeForm) saveWardrobe() else sendAction(method) }
        }
        listOf(ui.normal, ui.recognition).forEach { card ->
            card.isClickable = true
            card.isFocusable = true
            card.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected), rounded(PINK, 16, WardrobeUi.border))
                addState(intArrayOf(), rounded(Color.WHITE, 16, WardrobeUi.border))
            }
        }
        ui.normal.setOnClickListener { if (method != "normal") { method = "normal"; renderMethods() } }
        ui.recognition.setOnClickListener { if (method != "recognition") { method = "recognition"; renderMethods() } }
        renderWardrobes()
        renderCategories()
        renderTab()
        ViewCompat.setOnApplyWindowInsetsListener(view) { root, insets ->
            if (!floating) {
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
                root.setPadding(bars.left, 0, bars.right, maxOf(bars.bottom, ime.bottom))
                val sheet = (dialog as? BottomSheetDialog)?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                sheet?.let {
                    val available = (resources.displayMetrics.heightPixels - bars.top).coerceAtLeast(dp(160))
                    BottomSheetBehavior.from(it).maxHeight = if (ime.bottom > 0) available else (available * 0.88f).toInt()
                    it.requestLayout()
                }
                // This root handles the insets; do not apply them again to the fixed footer.
                WindowInsetsCompat.CONSUMED
            } else insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, floating)
            it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            if (floating) {
                it.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                it.setGravity(Gravity.CENTER)
                it.setLayout((resources.displayMetrics.widthPixels - dp(32)).coerceAtMost(dp(400)),
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                it.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                it.setDimAmount(0.32f)
            }
        }
        (dialog as? BottomSheetDialog)?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let {
            it.background = ColorDrawable(Color.TRANSPARENT)
            it.layoutParams = it.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            BottomSheetBehavior.from(it).apply {
                maxHeight = (resources.displayMetrics.heightPixels * 0.88f).toInt()
                skipCollapsed = true
                state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        view?.let(ViewCompat::requestApplyInsets)
    }

    private fun selectTab(value: Int) {
        if (saving || value == tab) return
        tab = value
        hideKeyboard()
        renderTab()
    }

    private fun renderTab() {
        val ui = views ?: return
        ui.tabs.visibility = if (wardrobeOnly || editWardrobeId != null || repairWardrobeId != null) View.GONE else View.VISIBLE
        val wardrobe = wardrobeForm
        ui.title.text = when {
            repairWardrobeId != null -> "完善衣柜类型"
            editWardrobeId != null -> "编辑衣柜"
            wardrobeOnly -> "新建衣柜"
            else -> "新建"
        }
        renderPrimaryAction()
        ui.itemPanel.visibility = if (wardrobe) View.GONE else View.VISIBLE
        ui.wardrobePanel.visibility = if (wardrobe) View.VISIBLE else View.GONE
        listOf(ui.itemTab to !wardrobe, ui.wardrobeTab to wardrobe).forEach { (button, active) ->
            button.isSelected = active
            button.contentDescription = button.text.toString() + if (active) "，已选中" else ""
        }
        ui.formTitle.text = "选择衣柜类型后，就能按对应类型添加商品"
        ui.formTitle.visibility = if (repairWardrobeId != null) View.VISIBLE else View.GONE
        if (!wardrobe) renderWardrobes()
    }

    private fun renderWardrobes() {
        val ui = views ?: return
        val wardrobes = options.rows
        if (!options.byId.containsKey(selectedWardrobeId)) selectedWardrobeId = wardrobes.firstOrNull()?.id
        val keys = options.keys
        if (ui.wardrobeKeys != keys) {
            ui.wardrobeKeys = keys
            ui.wardrobes.removeAllViews()
            wardrobes.forEach { wardrobe ->
                addChoice(ui.wardrobes, wardrobe.name, wardrobe.id == selectedWardrobeId) {
                    if (selectedWardrobeId != wardrobe.id) {
                        selectedWardrobeId = wardrobe.id
                        renderWardrobes()
                    }
                }
            }
            addChoice(ui.wardrobes, "新衣柜", false, R.drawable.ic_add) { selectTab(1) }
        }
        wardrobes.forEachIndexed { index, wardrobe ->
            val chip = ui.wardrobes.getChildAt(index) as Chip
            chip.isSelected = wardrobe.id == selectedWardrobeId
            chip.contentDescription = wardrobe.name + if (chip.isSelected) "，已选中" else ""
        }
        val selected = options.byId[selectedWardrobeId]
        ui.selectedName.text = if (selected == null) "还没有衣柜，先点「＋ 新衣柜」创建一个吧" else ""
        ui.selectedName.visibility = if (selected == null) View.VISIBLE else View.GONE
        renderMethods()
        renderPrimaryAction()
    }

    private fun renderMethods() {
        val ui = views ?: return
        val hasWardrobe = options.byId.containsKey(selectedWardrobeId)
        listOf(ui.normal to "normal", ui.recognition to "recognition").forEach { (card, value) ->
            val selected = method == value
            card.isSelected = selected
            card.isEnabled = hasWardrobe
            card.alpha = if (hasWardrobe) 1f else 0.45f
            val color = if (selected) Color.WHITE else WardrobeUi.ink
            (card as? ViewGroup)?.let { group ->
                for (index in 0 until group.childCount) {
                    when (val child = group.getChildAt(index)) {
                        is TextView -> child.setTextColor(color)
                        is ImageView -> child.imageTintList = ColorStateList.valueOf(color)
                    }
                }
            }
            ViewCompat.setStateDescription(card, if (selected) "已选中" else "未选中")
        }
    }

    private fun renderPrimaryAction() {
        val ui = views ?: return
        ui.save.text = when {
            repairWardrobeId != null || editWardrobeId != null -> "保存修改"
            wardrobeForm -> if (floating) "创建" else "创建衣柜"
            else -> "添加商品"
        }
        val icon = if (repairWardrobeId != null || editWardrobeId != null) R.drawable.ic_check else R.drawable.ic_add
        if (ui.saveIcon != icon) {
            WardrobeUi.buttonIcon(ui.save, icon)
            ui.saveIcon = icon
        }
        ui.save.isEnabled = !saving && (wardrobeForm ||
            options.byId.containsKey(selectedWardrobeId))
        ui.save.alpha = if (ui.save.isEnabled) 1f else 0.45f
    }

    private fun renderCategories() {
        val ui = views ?: return
        if (ui.categories.childCount == 0) {
            CategoryCatalog.categories.forEach { value ->
                addChoice(ui.categories, value, category == value) {
                    if (!saving && category != value) {
                        category = value
                        renderCategories()
                    }
                }
            }
        }
        CategoryCatalog.categories.forEachIndexed { index, value ->
            val chip = ui.categories.getChildAt(index) as Chip
            chip.isSelected = category == value
            chip.contentDescription = value + if (chip.isSelected) "，已选中" else ""
        }
        val legacyCategory = category.isNotBlank() && !CategoryCatalog.isWardrobeType(category)
        ui.categoryValue.text = if (legacyCategory) "原分类：" + category + "，请选择衣柜类型" else ""
        ui.categoryValue.visibility = if (legacyCategory) View.VISIBLE else View.GONE
    }

    private fun sendAction(action: String) {
        if (saving || parentFragmentManager.isStateSaved) return
        val id = selectedWardrobeId
        val wardrobe = options.byId[id]
        if (wardrobe == null) {
            renderWardrobes()
            host.toast("请先选择或新建一个衣柜")
            return
        }
        if (!CategoryCatalog.isWardrobeType(wardrobe.category)) {
            beginTypeRepair(wardrobe)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (lastActionAt != 0L && now - lastActionAt < 500L) return
        lastActionAt = now
        hideKeyboard()
        parentFragmentManager.setFragmentResult(RESULT_ACTION, Bundle().apply {
            putString("action", action)
            putString("wardrobeId", id)
        })
    }

    private fun beginTypeRepair(wardrobe: Wardrobe) {
        if (repairWardrobeId == null) {
            newWardrobeDraft = Bundle().apply {
                putString(STATE_NAME, name)
                putString(STATE_CATEGORY, category)
                putString(STATE_DESCRIPTION, description)
            }
        }
        repairWardrobeId = wardrobe.id
        name = wardrobe.name; category = wardrobe.category; description = wardrobe.description
        views?.name?.setText(name); views?.description?.setText(description)
        tab = 1
        hideKeyboard()
        renderCategories()
        renderTab()
    }

    private fun finishTypeRepair() {
        repairWardrobeId = null
        name = newWardrobeDraft?.getString(STATE_NAME).orEmpty()
        category = newWardrobeDraft?.getString(STATE_CATEGORY).orEmpty()
        description = newWardrobeDraft?.getString(STATE_DESCRIPTION).orEmpty()
        newWardrobeDraft = null
        views?.name?.setText(name); views?.description?.setText(description)
        tab = 0
        hideKeyboard()
        renderCategories()
        renderTab()
    }

    private fun saveWardrobe() {
        if (saving || parentFragmentManager.isStateSaved) return
        val ui = views ?: return
        if (!CategoryCatalog.isWardrobeType(category)) {
            ui.categoryValue.text = "请先选择衣柜类型"
            ui.categoryValue.visibility = View.VISIBLE
            ui.categories.requestRectangleOnScreen(android.graphics.Rect(0, 0, ui.categories.width, ui.categories.height))
            host.toast("请选择衣柜类型")
            return
        }
        val title = name.trim()
        if (title.isEmpty()) {
            ui.name.error = "请给衣柜取个名字"
            ui.name.requestFocus()
            return
        }
        model.save(repairWardrobeId ?: editWardrobeId, newWardrobeId, title, description.trim(), category)
        showSaving()
    }

    private fun showSaving() {
        isCancelable = !saving
        val ui = views ?: return
        ui.cancel.isEnabled = !saving
        ui.name.isEnabled = !saving
        ui.description.isEnabled = !saving
        renderPrimaryAction()
    }

    private fun saved(id: String) {
        val ui = views ?: return
        selectedWardrobeId = id
        hideKeyboard()
        parentFragmentManager.setFragmentResult(RESULT_WARDROBE, Bundle().apply { putString("wardrobeId", id) })
        if (wardrobeOnly || editWardrobeId != null) {
            dismiss()
        } else if (repairWardrobeId != null) {
            finishTypeRepair()
            host.toast("衣柜类型已保存，继续添加商品吧")
        } else {
            name = ""; description = ""; category = ""
            newWardrobeId = UUID.randomUUID().toString()
            ui.name.setText(""); ui.description.setText("")
            tab = 0
            renderCategories()
            renderTab()
            host.toast("衣柜已创建，继续添加喜欢的商品吧")
        }
    }

    private fun addChoice(group: ChipGroup, title: String, selected: Boolean, icon: Int? = null, onClick: () -> Unit) {
        val states = arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf())
        val chip = Chip(group.context).apply {
            text = title
            textSize = 12f
            isCheckable = false
            isSelected = selected
            isCheckedIconVisible = false
            chipCornerRadius = dp(16).toFloat()
            chipMinHeight = dp(32).toFloat()
            chipStartPadding = dp(6).toFloat(); chipEndPadding = dp(6).toFloat()
            textStartPadding = dp(4).toFloat(); textEndPadding = dp(4).toFloat()
            setEnsureMinTouchTargetSize(true)
            chipStrokeWidth = dp(1).toFloat()
            chipStrokeColor = ColorStateList.valueOf(WardrobeUi.border)
            chipBackgroundColor = ColorStateList(states, intArrayOf(WardrobeUi.accent, Color.WHITE))
            rippleColor = ColorStateList.valueOf(Color.TRANSPARENT)
            setTextColor(ColorStateList(states, intArrayOf(Color.WHITE, WardrobeUi.ink)))
            if (icon != null) {
                setChipIconResource(icon); isChipIconVisible = true
                chipIconSize = dp(14).toFloat(); iconEndPadding = dp(4).toFloat()
                chipIconTint = textColors
            }
            val panelWidth = if (floating) (resources.displayMetrics.widthPixels - dp(32)).coerceAtMost(dp(400))
                else resources.displayMetrics.widthPixels
            maxWidth = (panelWidth - dp(36)).coerceAtLeast(dp(48))
            ellipsize = android.text.TextUtils.TruncateAt.END
            contentDescription = title + if (selected) "，已选中" else ""
            setOnClickListener { onClick() }
            setOnLongClickListener { host.toast(title); true }
        }
        group.addView(chip)
    }

    private fun styleButton(button: Button, primary: Boolean = false, isTab: Boolean = false) {
        if (!isTab) {
            WardrobeUi.styleDialogButton(button, if (primary) "primary" else "secondary")
            button.setSingleLine(true); button.setHorizontallyScrolling(false)
            return
        }
        WardrobeUi.styleButton(button, if (primary) "primary" else "secondary")
        val fill = if (primary) PINK else Color.WHITE
        val states = arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf())
        val fills = if (isTab) ColorStateList(states, intArrayOf(PINK, Color.WHITE))
            else ColorStateList.valueOf(fill)
        val text = if (isTab) ColorStateList(states, intArrayOf(Color.WHITE, WardrobeUi.ink))
            else ColorStateList.valueOf(if (primary) Color.WHITE else PINK)
        val outlined = !primary && !isTab
        button.textSize = if (isTab) 13f else 14f
        button.setTextColor(text)
        if (button is MaterialButton) {
            button.backgroundTintList = fills
            button.cornerRadius = dp(26)
            button.strokeWidth = if (outlined || isTab) dp(1) else 0
            button.strokeColor = ColorStateList.valueOf(BORDER)
            button.rippleColor = ColorStateList.valueOf(Color.TRANSPARENT)
            if (isTab) {
                button.setIconResource(if (button.id == R.id.create_item_tab) R.drawable.ic_add else R.drawable.ic_wardrobe)
                button.iconTint = text
                button.iconSize = dp(14); button.iconPadding = dp(5)
                button.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            }
        } else {
            button.backgroundTintList = null
            button.background = if (isTab) StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected), rounded(PINK, 26, BORDER))
                addState(intArrayOf(), rounded(Color.WHITE, 26, BORDER))
            } else rounded(fill, 26, if (outlined) BORDER else null)
        }
        button.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun rounded(fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun watch(input: EditText, update: (String) -> Unit) {
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { update(s?.toString().orEmpty()) }
        })
    }

    private fun hideKeyboard() {
        view?.clearFocus()
        dialog?.window?.let { WindowCompat.getInsetsController(it, it.decorView).hide(WindowInsetsCompat.Type.ime()) }
    }

    private fun closeSheet() {
        if (!saving && !parentFragmentManager.isStateSaved) dismiss()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_SELECTED, selectedWardrobeId)
        outState.putInt(STATE_TAB, tab)
        outState.putString(STATE_METHOD, method)
        if (initialized) outState.putString(STATE_NAME, name)
        outState.putString(STATE_CATEGORY, category)
        outState.putString(STATE_DESCRIPTION, description)
        outState.putString(STATE_REPAIR, repairWardrobeId)
        outState.putBundle(STATE_CREATE_DRAFT, newWardrobeDraft)
        outState.putString(STATE_NEW_ID, newWardrobeId)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        views = null
        super.onDestroyView()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private class Views(view: View) {
        var wardrobeKeys: List<Pair<String, String>>? = null
        var saveIcon = 0
        val handle: View = view.findViewById(R.id.create_handle)
        val title: TextView = view.findViewById(R.id.create_title)
        val titleIcon: ImageView = view.findViewById(R.id.create_title_icon)
        val tabs: View = view.findViewById(R.id.create_tabs)
        val itemTab: Button = view.findViewById(R.id.create_item_tab)
        val wardrobeTab: Button = view.findViewById(R.id.create_wardrobe_tab)
        val itemPanel: View = view.findViewById(R.id.create_item_panel)
        val wardrobes: ChipGroup = view.findViewById(R.id.create_wardrobes)
        val selectedName: TextView = view.findViewById(R.id.create_selected_name)
        val normal: View = view.findViewById(R.id.create_normal)
        val recognition: View = view.findViewById(R.id.create_recognition)
        val wardrobePanel: View = view.findViewById(R.id.create_wardrobe_panel)
        val formTitle: TextView = view.findViewById(R.id.create_form_title)
        val name: EditText = view.findViewById(R.id.create_name)
        val categories: ChipGroup = view.findViewById(R.id.create_categories)
        val categoryValue: TextView = view.findViewById(R.id.create_category_value)
        val description: EditText = view.findViewById(R.id.create_description)
        val cancel: Button = view.findViewById(R.id.create_cancel)
        val save: Button = view.findViewById(R.id.create_save)
    }

    companion object {
        const val TAG = "new_entry"
        const val RESULT_ACTION = "new_entry_action"
        const val RESULT_WARDROBE = "new_entry_wardrobe"
        private const val ARG_SELECTED = "selected_wardrobe"
        private const val ARG_ONLY = "wardrobe_only"
        private const val ARG_EDIT = "edit_wardrobe"
        private const val STATE_SELECTED = "create_selected"
        private const val STATE_TAB = "create_tab"
        private const val STATE_METHOD = "create_method"
        private const val STATE_NAME = "create_name"
        private const val STATE_CATEGORY = "create_category"
        private const val STATE_DESCRIPTION = "create_description"
        private const val STATE_REPAIR = "create_repair_wardrobe"
        private const val STATE_CREATE_DRAFT = "create_wardrobe_draft"
        private const val STATE_NEW_ID = "create_new_id"
        private val PINK = WardrobeUi.accent
        private val SOFT = WardrobeUi.soft
        private val BORDER = WardrobeUi.border

        fun newInstance(selectedWardrobeId: String? = null, wardrobeOnly: Boolean = false,
            editWardrobeId: String? = null) = NewEntryBottomSheetFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_SELECTED, selectedWardrobeId)
                putBoolean(ARG_ONLY, wardrobeOnly)
                putString(ARG_EDIT, editWardrobeId)
            }
        }
    }
}
