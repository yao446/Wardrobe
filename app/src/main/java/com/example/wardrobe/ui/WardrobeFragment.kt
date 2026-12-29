package com.example.wardrobe.ui

import android.content.ClipData
import android.os.Bundle
import android.view.DragEvent
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.example.wardrobe.MainActivity
import com.example.wardrobe.R
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.viewmodel.WardrobeFilters
import com.example.wardrobe.viewmodel.WardrobePage
import com.example.wardrobe.viewmodel.WardrobeViewModel
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.domain.WardrobeQuery
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WardrobeFragment : Fragment(R.layout.fragment_wardrobe) {
    private val host get() = requireActivity() as MainActivity
    private var selectedId: String? = null
    internal val displayedWardrobeId get() = displayed?.closet?.id
    private var allItems = false
    private var query = ""
    private var statusFilter = "全部状态"
    private var dynastyFilter = ""
    private var formFilter = ""
    private var sizeFilter = ""
    private var styleFilter = ""
    private var partFilter = ""
    private var minPrice = ""
    private var maxPrice = ""
    private var sortMode = "自定义"
    private var pendingCoverId: String? = null
    private var pickingBackground = false
    private val model by lazy { ViewModelProvider(this)[WardrobeViewModel::class.java] }
    private val grid get() = requireView().findViewById<GridView>(R.id.wardrobe_grid)
    private val sidebar get() = requireView().findViewById<ListView>(R.id.wardrobe_sidebar)
    private var displayed: WardrobePage? = null
    private lateinit var images: ImageStore
    private var wardrobeRows = emptyList<Wardrobe>()
    private var itemRows = emptyList<WardrobeItem>()
    private val showingWardrobes = false
    private var lastAutoScroll = 0L

    private val pickCover = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = pendingCoverId
        val background = pickingBackground
        pendingCoverId = null
        if (uri != null && id != null) model.changeImage(id, background, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedId = savedInstanceState?.getString("selectedId") ?: arguments?.getString("wardrobeId")
        if (savedInstanceState == null) {
            selectedId?.takeIf { it != model.updates.value?.selectedWardrobeId }?.let { model.select(it, reset = false) }
        }
        savedInstanceState?.let {
            allItems = it.getBoolean("allItems")
            query = it.getString("query", "")
            statusFilter = it.getString("statusFilter", "全部状态")
            dynastyFilter = it.getString("dynastyFilter", "")
            formFilter = it.getString("formFilter", "")
            if (formFilter.isBlank()) formFilter = it.getString("lolitaFilter", "")
            sizeFilter = it.getString("sizeFilter", "")
            styleFilter = it.getString("styleFilter", "")
            partFilter = it.getString("partFilter", "")
            minPrice = it.getString("minPrice", "")
            maxPrice = it.getString("maxPrice", "")
            sortMode = it.getString("sortMode", "自定义")
            pendingCoverId = it.getString("pendingCoverId")
            pickingBackground = it.getBoolean("pickingBackground")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("allItems", allItems)
        outState.putBoolean("pickingBackground", pickingBackground)
        mapOf("selectedId" to selectedId, "query" to query, "statusFilter" to statusFilter,
            "dynastyFilter" to dynastyFilter, "formFilter" to formFilter,
            "sizeFilter" to sizeFilter, "styleFilter" to styleFilter,
            "partFilter" to partFilter, "minPrice" to minPrice, "maxPrice" to maxPrice,
            "sortMode" to sortMode, "pendingCoverId" to pendingCoverId).forEach { (key, value) -> outState.putString(key, value) }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        WardrobeUi.styleNavigation(requireActivity().findViewById(R.id.bottom_navigation))
        view.visibility = View.INVISIBLE
        images = ImageStore(requireContext())
        childFragmentManager.setFragmentResultListener(NewEntryBottomSheetFragment.RESULT_WARDROBE, viewLifecycleOwner) { _, result ->
            val id = result.getString("wardrobeId") ?: return@setFragmentResultListener
            model.select(id)
        }
        val cards = CollectionCardAdapter(emptyList(), false, images)
        grid.adapter = cards
        grid.setRecyclerListener { card -> cards.recycle(card) }
        sidebar.adapter = WardrobeSidebarAdapter(emptyList(), null)
        model.errors.observe(viewLifecycleOwner) { it.take()?.let(host::toast) }
        model.selection.observe(viewLifecycleOwner) { event ->
            event.take()?.let {
                selectedId = it.ifBlank { null }
                allItems = false
                resetFilters()
                refresh()
            }
        }
        model.updates.observe(viewLifecycleOwner) { snapshot ->
            // A write from the previous page can complete after this page is already visible.
            selectedId = snapshot.selectedWardrobeId
            refresh()
        }
        model.page.observe(viewLifecycleOwner) { page ->
            if (page.source === model.updates.value && page.filters == filters()) render(page)
        }
        view.findViewById<View>(R.id.sidebar_add).setOnClickListener { editWardrobe() }
        view.findViewById<View>(R.id.sidebar_search).setOnClickListener { searchAll() }
        view.findViewById<View>(R.id.sidebar_stats).setOnClickListener { showStatistics() }
        view.findViewById<View>(R.id.wardrobe_add).setOnClickListener {
            if (readyForAction()) displayedWardrobeId?.let { host.showEditor(wardrobeId = it) }
        }
        view.findViewById<View>(R.id.wardrobe_ai).setOnClickListener {
            if (readyForAction()) displayedWardrobeId?.let { host.showRecognition(wardrobeId = it) }
        }
        view.findViewById<View>(R.id.wardrobe_settings).setOnClickListener {
            if (readyForAction()) displayed?.closet?.let(::showMenu)
        }
        view.findViewById<View>(R.id.show_all).setOnClickListener { resetFilters(); allItems = false; refresh() }
        view.findViewById<View>(R.id.filter_status).setOnClickListener {
            choose("收纳与付款状态", listOf("全部状态", "已拥有", "待发货", "待收货", "待入定", "待补尾款"), statusFilter) {
                statusFilter = it; refresh()
            }
        }
        view.findViewById<View>(R.id.filter_dynasty).setOnClickListener { chooseDynasty() }
        view.findViewById<View>(R.id.filter_form).setOnClickListener { chooseForm() }
        view.findViewById<View>(R.id.filter_sort).setOnClickListener { showSort() }
        sidebar.setOnItemClickListener { _, _, position, _ ->
            val id = wardrobeRows.getOrNull(position)?.id ?: return@setOnItemClickListener
            if (id == selectedId && !model.selecting && model.state.selectedWardrobeId == id && !allItems && !hasFilters()) return@setOnItemClickListener
            model.select(id)
        }
        sidebar.setOnItemLongClickListener { _, card, position, _ ->
            val row = wardrobeRows.getOrNull(position) ?: return@setOnItemLongClickListener false
            card.startDragAndDrop(ClipData.newPlainText("wardrobe", row.id), View.DragShadowBuilder(card), CardDrag(row.id, true), 0)
        }
        sidebar.setOnDragListener { _, event -> onSidebarDrag(event) }
        grid.setOnItemClickListener { _, _, position, _ -> itemRows.getOrNull(position)?.let { host.showItem(it.id) } }
        grid.setOnItemLongClickListener { _, card, position, _ ->
            if (!canDrag()) { host.toast("切换默认排序并清除筛选后，可以在当前衣柜内拖拽排序"); true }
            else {
                val row = itemRows.getOrNull(position) ?: return@setOnItemLongClickListener false
                card.startDragAndDrop(ClipData.newPlainText("item", row.id), View.DragShadowBuilder(card), CardDrag(row.id, false), 0)
            }
        }
        grid.setOnDragListener { _, event -> onDrag(event) }
    }

    override fun onDestroyView() {
        val list = grid
        list.setRecyclerListener(null)
        val cards = list.adapter as? CollectionCardAdapter
        for (index in 0 until list.childCount) cards?.recycle(list.getChildAt(index))
        images.clear(requireView().findViewById(R.id.wardrobe_background_image))
        displayed = null
        wardrobeRows = emptyList()
        itemRows = emptyList()
        super.onDestroyView()
    }

    private fun resetFilters() {
        query = ""; statusFilter = "全部状态"
        dynastyFilter = ""; formFilter = ""
        sizeFilter = ""; styleFilter = ""; partFilter = ""; minPrice = ""; maxPrice = ""
    }
    private fun hasFilters() = query.isNotBlank() || statusFilter != "全部状态" ||
        dynastyFilter.isNotBlank() || formFilter.isNotBlank() ||
        sizeFilter.isNotBlank() || styleFilter.isNotBlank() || partFilter.isNotBlank() || minPrice.isNotBlank() || maxPrice.isNotBlank()
    internal fun readyForAction(): Boolean {
        if (displayed?.canAct(model.updates.value, selectedId, model.selecting) == true) return true
        host.toast("衣柜正在更新，请稍候")
        return false
    }

    private fun canDrag(): Boolean {
        val page = displayed ?: return false
        return page.canAct(model.updates.value, selectedId, model.selecting) &&
            !allItems && selectedId != null && !hasFilters() && sortMode == WardrobeQuery.DEFAULT &&
            page.filters.copy(selectedId = selectedId) == filters()
    }

    private fun searchAll() {
        val input = EditText(requireContext()).apply { hint = "名称、店铺、形制、尺码"; setText(query); WardrobeUi.styleInput(this) }
        val box = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        MaterialAlertDialogBuilder(requireContext()).setTitle("搜索全部衣柜").setView(box)
            .setNegativeButton("取消", null).setPositiveButton("搜索") { _, _ ->
                resetFilters(); query = input.text.toString().trim(); allItems = true; refresh()
            }.show()
    }

    private fun showStatistics() {
        if (!childFragmentManager.isStateSaved &&
            childFragmentManager.findFragmentByTag(StatisticsDialogFragment.TAG) == null)
            StatisticsDialogFragment().show(childFragmentManager, StatisticsDialogFragment.TAG)
    }

    private fun formLabel(type: String) = when (type) {
        "汉服", "汉元素", "" -> "形制"
        "Lolita", "小物", "绣花鞋", "Lo鞋", "玩偶包" -> "款式"
        else -> "组成"
    }

    private fun chooseDynasty() {
        val choices = displayed?.dynasties ?: return
        choose("朝代", listOf("全部朝代") + choices, dynastyFilter.ifBlank { "全部朝代" }) {
            dynastyFilter = if (it == "全部朝代") "" else it; refresh()
        }
    }

    private fun chooseForm() {
        val page = displayed ?: return
        val label = formLabel(page.type)
        val choices = page.forms
        choose(if (label == "形制") "形制 · 衣服组成" else "$label · 组成",
            listOf("全部$label") + choices, formFilter.ifBlank { "全部$label" }, moreFilters = true) {
            formFilter = if (it == "全部$label") "" else it; refresh()
        }
    }

    private fun showSort() {
        val box = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.dialogTitle(box, "排序", "只有默认排序才能长按拖拽；筛选生效时请先清除筛选。", centered = true)
        val options = listOf(
            Triple(WardrobeQuery.DEFAULT, "默认（拖拽顺序）", "默"),
            Triple(WardrobeQuery.ADDED_NEWEST, "时间：新到旧", "新"),
            Triple(WardrobeQuery.ADDED_OLDEST, "时间：旧到新", "旧"),
            Triple(WardrobeQuery.PRICE_LOW, "价格：低到高", "低"),
            Triple(WardrobeQuery.PRICE_HIGH, "价格：高到低", "高"),
            Triple(WardrobeQuery.LISTED_NEWEST, "上市时间：新到旧", "市"),
            Triple(WardrobeQuery.LISTED_OLDEST, "上市时间：旧到新", "市")
        )
        var dialog: AlertDialog? = null
        options.forEach { (value, title, badge) ->
            val subtitle = when (value) {
                WardrobeQuery.DEFAULT -> when {
                    allItems -> "返回当前衣柜并清除筛选后，长按卡片可拖"
                    hasFilters() -> "自己摆的顺序；清除筛选后长按卡片可拖"
                    else -> "自己摆的顺序，长按卡片可拖"
                }
                WardrobeQuery.PRICE_LOW, WardrobeQuery.PRICE_HIGH -> "未填写价格的商品放在最后"
                WardrobeQuery.LISTED_NEWEST, WardrobeQuery.LISTED_OLDEST -> "按上市日期，年份／季节按大致先后；未填写的放在最后"
                WardrobeQuery.ADDED_NEWEST -> "最近收的在前"
                else -> "最早收的在前"
            }
            box.addView(WardrobeUi.selectionRow(requireContext(), title, subtitle, badge, sortMode == value) {
                dialog?.dismiss()
                if (sortMode != value) { sortMode = value; refresh() }
            })
        }
        WardrobeUi.dialogButton(box, "关闭") { dialog?.dismiss() }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
        }
        dialog = WardrobeUi.showDialog(requireContext(), box)
    }

    private fun filters() = WardrobeFilters(selectedId, allItems, query, statusFilter, dynastyFilter,
        formFilter, sizeFilter, styleFilter, partFilter, minPrice, maxPrice, sortMode)

    private fun refresh() = model.refresh(filters())

    private fun render(page: WardrobePage) {
        val view = view ?: return
        view.visibility = View.VISIBLE
        val previous = displayed
        displayed = page
        wardrobeRows = page.wardrobes
        val closet = page.closet
        selectedId = closet?.id
        (sidebar.adapter as WardrobeSidebarAdapter).update(wardrobeRows, if (allItems) null else selectedId)
        val background = if (allItems) null else closet?.background
        view.findViewById<ImageView>(R.id.wardrobe_background_image).apply {
            visibility = if (background == null) View.GONE else View.VISIBLE
            if (background == null) images.clear(this) else images.loadInto(background, this)
        }
        val type = page.type
        if (!page.supportsDynasty) dynastyFilter = ""
        view.findViewById<TextView>(R.id.wardrobe_title).text = if (allItems) "搜索全部衣柜" else closet?.name ?: "我的衣柜"
        view.findViewById<TextView>(R.id.wardrobe_summary).text = if (allItems) "搜索：${query.ifBlank { "全部收藏" }}" else "衣柜收纳：${page.count} 条"
        view.findViewById<TextView>(R.id.wardrobe_total).text = "衣柜总价：${page.total}"
        view.findViewById<TextView>(R.id.wardrobe_created).apply {
            visibility = if (allItems || closet == null) View.GONE else View.VISIBLE
            text = "创建于：" + (closet?.createdAt?.let { SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(it)) } ?: "未记录")
        }
        view.findViewById<View>(R.id.show_all).visibility = if (allItems) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.wardrobe_add).isEnabled = closet != null
        view.findViewById<View>(R.id.wardrobe_settings).isEnabled = closet != null && !allItems
        view.findViewById<View>(R.id.wardrobe_ai).isEnabled = closet != null && !allItems
        view.findViewById<Button>(R.id.filter_status).text = if (statusFilter == "全部状态") "状态" else statusFilter
        view.findViewById<Button>(R.id.filter_dynasty).apply {
            text = dynastyFilter.ifBlank { "朝代" }
            visibility = if (page.supportsDynasty) View.VISIBLE else View.GONE
        }
        view.findViewById<Button>(R.id.filter_form).text = formFilter.ifBlank { formLabel(type) }
        view.findViewById<Button>(R.id.filter_sort).text = when (sortMode) {
            WardrobeQuery.ADDED_NEWEST -> "时间：新到旧"; WardrobeQuery.ADDED_OLDEST -> "时间：旧到新"
            WardrobeQuery.PRICE_LOW -> "价格：低到高"; WardrobeQuery.PRICE_HIGH -> "价格：高到低"
            WardrobeQuery.LISTED_NEWEST -> "上市：新到旧"; WardrobeQuery.LISTED_OLDEST -> "上市：旧到新"
            else -> "默认"
        }
        WardrobeUi.filter(view.findViewById(R.id.filter_status), statusFilter != "全部状态")
        WardrobeUi.filter(view.findViewById(R.id.filter_dynasty), dynastyFilter.isNotBlank())
        WardrobeUi.filter(view.findViewById(R.id.filter_form), formFilter.isNotBlank() ||
            sizeFilter.isNotBlank() || styleFilter.isNotBlank() || partFilter.isNotBlank() || minPrice.isNotBlank() || maxPrice.isNotBlank())
        WardrobeUi.filter(view.findViewById(R.id.filter_sort), sortMode != WardrobeQuery.DEFAULT)
        itemRows = page.rows
        (grid.adapter as CollectionCardAdapter).update(page)
        if (previous != null && (previous.closet?.id != selectedId ||
                previous.filters.copy(selectedId = selectedId) != page.filters.copy(selectedId = selectedId))) {
            grid.setSelection(0)
        }
        view.findViewById<View>(R.id.empty_panel).visibility = if (itemRows.isEmpty()) View.VISIBLE else View.GONE
        view.findViewById<TextView>(R.id.empty_title).text = when { closet == null -> "还没有衣柜"; hasFilters() -> "没有找到匹配的收藏"; else -> "这间衣柜还空着" }
        view.findViewById<TextView>(R.id.empty_subtitle).text = when { closet == null -> "点左上方“新建衣柜”开始收纳"; hasFilters() -> "试试调整筛选或关键词"; else -> "点“添加”，记录第一件喜欢的宝贝" }
        view.findViewById<TextView>(R.id.sort_tip).text = "${itemRows.size} 条显示 · " + when {
            canDrag() -> "长按拖拽排序"
            allItems -> "返回衣柜，默认排序且无筛选时可拖拽"
            hasFilters() && sortMode == WardrobeQuery.DEFAULT -> "清除筛选后可拖拽"
            else -> "默认排序且无筛选时可拖拽"
        }
    }

    private fun onSidebarDrag(event: DragEvent): Boolean {
        val drag = event.localState as? CardDrag ?: return false
        if (!drag.wardrobe) return false
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> return true
            DragEvent.ACTION_DRAG_LOCATION -> {
                val threshold = dp(50)
                if (event.y < threshold) sidebar.smoothScrollBy(-40, 100)
                else if (event.y > sidebar.height - threshold) sidebar.smoothScrollBy(40, 100)
            }
            DragEvent.ACTION_DROP -> {
                val position = sidebar.pointToPosition(event.x.toInt(), event.y.toInt())
                if (position in wardrobeRows.indices) model.reorder(null, drag.id, wardrobeRows[position].id)
            }
        }
        return true
    }
    private fun onDrag(event: DragEvent): Boolean {
        val drag = event.localState as? CardDrag ?: return false
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> return canDrag() && drag.wardrobe == showingWardrobes
            DragEvent.ACTION_DRAG_LOCATION -> {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastAutoScroll > 120) {
                    val threshold = 64 * resources.displayMetrics.density
                    if (event.y < threshold) grid.smoothScrollBy(-80, 100)
                    else if (event.y > grid.height - threshold) grid.smoothScrollBy(80, 100)
                    lastAutoScroll = now
                }
            }
            DragEvent.ACTION_DROP -> {
                val position = grid.pointToPosition(event.x.toInt(), event.y.toInt())
                if (canDrag() && position in itemRows.indices) model.reorder(displayedWardrobeId, drag.id, itemRows[position].id)
            }
        }
        return true
    }

    fun editWardrobe(existing: Wardrobe? = null) {
        if (!childFragmentManager.isStateSaved &&
            childFragmentManager.findFragmentByTag(NewEntryBottomSheetFragment.TAG) == null)
            NewEntryBottomSheetFragment.newInstance(selectedId, wardrobeOnly = true, editWardrobeId = existing?.id)
                .show(childFragmentManager, NewEntryBottomSheetFragment.TAG)
    }

    private fun showMenu(row: Wardrobe) {
        val box = WardrobeUi.dialogContent(requireContext())
        val page = displayed ?: return
        val header = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val cover = ImageView(requireContext()).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "衣柜封面"
            WardrobeUi.surface(this, soft = true, radius = 12); clipToOutline = true
        }
        header.addView(cover, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })
        val coverName = row.cover ?: page.firstPhoto
        images.loadThumbnail(coverName, cover, dp(48))
        WardrobeUi.surface(cover, soft = true, radius = 12)
        if (coverName.isNullOrBlank()) {
            cover.setImageResource(R.drawable.ic_wardrobe)
            cover.setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val labels = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        labels.addView(TextView(requireContext()).apply {
            text = row.name; textSize = 16f; WardrobeUi.styleText(this, true)
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2))
        val created = row.createdAt?.let { SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(it)) } ?: "未记录"
        labels.addView(TextView(requireContext()).apply {
            text = "${page.count} 件收藏 · 创建于 $created"
            textSize = 12f; WardrobeUi.styleText(this)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        header.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        box.addView(TextView(requireContext()).apply {
            text = "衣柜信息"; textSize = 12f; setTextColor(WardrobeUi.muted)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        var dialog: AlertDialog? = null
        fun menuAction(label: String, icon: Int, danger: Boolean = false, action: () -> Unit) {
            val line = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = dp(48); setPadding(dp(4), dp(8), dp(4), dp(8))
                isFocusable = true; contentDescription = label
                setOnClickListener { action() }
            }
            line.addView(ImageView(requireContext()).apply {
                setImageResource(icon)
                WardrobeUi.surface(this, soft = true, radius = 8)
                setPadding(dp(5), dp(5), dp(5), dp(5))
                imageTintList = android.content.res.ColorStateList.valueOf(if (danger) WardrobeUi.danger else WardrobeUi.accent)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) })
            line.addView(TextView(requireContext()).apply {
                text = label; textSize = 14f; setTextColor(if (danger) WardrobeUi.danger else WardrobeUi.ink)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(TextView(requireContext()).apply {
                text = "›"; textSize = 20f; setTextColor(WardrobeUi.muted)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            box.addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        menuAction("编辑名称与类型", R.drawable.ic_edit) { dialog?.dismiss(); editWardrobe(row) }
        menuAction("换一张封面", R.drawable.ic_image_upload) {
            dialog?.dismiss(); pendingCoverId = row.id; pickingBackground = false; pickCover.launch("image/*")
        }
        menuAction("用柜内照片当封面", R.drawable.ic_camera) {
            dialog?.dismiss()
            model.changeImage(row.id, background = false, uri = null)
        }
        menuAction("设置衣柜背景", R.drawable.ic_image_upload) {
            dialog?.dismiss(); pendingCoverId = row.id; pickingBackground = true; pickCover.launch("image/*")
        }
        menuAction("恢复默认背景", R.drawable.ic_wardrobe) {
            dialog?.dismiss()
            model.changeImage(row.id, background = true, uri = null)
        }
        box.addView(View(requireContext()).apply { setBackgroundColor(WardrobeUi.border) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(8); bottomMargin = dp(8) })
        menuAction("删除这间衣柜", R.drawable.ic_close, danger = true) { dialog?.dismiss(); deleteWardrobe(row) }
        WardrobeUi.dialogButton(box, "关闭") { dialog?.dismiss() }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
        }
        dialog = WardrobeUi.showDialog(requireContext(), box)
    }

    private fun deleteWardrobe(row: Wardrobe) {
        val page = displayed ?: return
        if (page.closet?.id != row.id || page.filters.allItems) {
            host.toast("当前衣柜已变化，请重新确认")
            return
        }
        val count = page.count
        val drafts = page.draftCount
        val box = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.warningBadge(box)
        WardrobeUi.dialogTitle(box, "删除「${row.name}」？", centered = true)
        val warning = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12))
            WardrobeUi.surface(this, soft = true, radius = 12)
        }
        warning.addView(TextView(requireContext()).apply {
            text = "这间衣柜里有 $count 件商品和 $drafts 份草稿。"
            textSize = 14f; gravity = android.view.Gravity.CENTER; WardrobeUi.styleText(this, true)
        }, LinearLayout.LayoutParams(-1, -2))
        warning.addView(TextView(requireContext()).apply {
            text = "商品、草稿及其衣服组成、照片关联和付款记录会一并移除。"
            textSize = 12f; gravity = android.view.Gravity.CENTER; WardrobeUi.styleText(this)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        warning.addView(TextView(requireContext()).apply {
            text = "此操作无法撤销。"; textSize = 12f
            gravity = android.view.Gravity.CENTER; setTextColor(WardrobeUi.danger)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        box.addView(warning, LinearLayout.LayoutParams(-1, -2))
        val actions = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        box.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        var dialog: AlertDialog? = null
        WardrobeUi.dialogButton(actions, "删除衣柜", "destructive") {
            dialog?.dismiss()
            if (displayed !== page) host.toast("衣柜内容已变化，请重新确认") else model.delete(page, row.id)
        }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = 0 }
        WardrobeUi.dialogButton(actions, "先留着") { dialog?.dismiss() }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        }
        dialog = WardrobeUi.showDialog(requireContext(), box)
    }

    @Suppress("unused")
    private fun deleteWardrobeWithTransfer(row: Wardrobe) {
        val page = displayed ?: return
        val count = page.count
        if (count == 0) {
            MaterialAlertDialogBuilder(requireContext()).setTitle("删除“${row.name}”？")
                .setMessage("此衣柜没有已保存物品；相关草稿也会一并移除。")
                .setNegativeButton("取消", null).setPositiveButton("删除") { _, _ ->
                    model.delete(page, row.id)
                }.show()
        } else {
            MaterialAlertDialogBuilder(requireContext()).setTitle("衣柜里有 $count 条收藏")
                .setItems(arrayOf("先移动到其他衣柜", "删除衣柜和其中的记录")) { _, which ->
                    if (which == 0) {
                        val others = wardrobeRows.filter { it.id != row.id }
                        if (others.isEmpty()) { host.toast("请先新建一个用于接收物品的衣柜"); return@setItems }
                        MaterialAlertDialogBuilder(requireContext()).setTitle("选择接收衣柜")
                            .setItems(others.map { it.name }.toTypedArray()) { _, index ->
                                model.delete(page, row.id, others[index].id)
                            }.show()
                    } else MaterialAlertDialogBuilder(requireContext()).setTitle("确认删除 $count 条收藏？")
                        .setMessage("其中的物品、部件和付款记录将一起删除。")
                        .setNegativeButton("保留", null).setPositiveButton("确认删除") { _, _ ->
                            model.delete(page, row.id)
                        }.show()
                }.show()
        }
    }

    private fun advancedFilters() {
        val box = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), 0, dp(24), 0) }
        fun field(label: String, value: String) = EditText(requireContext()).apply {
            hint = label; setText(value); setSingleLine(); WardrobeUi.styleInput(this)
            box.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        val size = field("尺码，如 M、L、均码", sizeFilter)
        val style = field("款式 / 组成，如 唐制、JSK", styleFilter)
        val parts = field("同时包含的部件，用逗号分隔", partFilter)
        val low = field("最低商品价（元）", minPrice)
        val high = field("最高商品价（元）", maxPrice)
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle("再找细一点").setView(box)
            .setNegativeButton("取消", null).setNeutralButton("清除全部筛选") { _, _ ->
                resetFilters(); refresh()
            }.setPositiveButton("应用", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                attempt {
                    val minimum = PaymentCalculator.parseCents(low.text.toString())
                    val maximum = PaymentCalculator.parseCents(high.text.toString())
                    require(minimum == null || maximum == null || minimum <= maximum) { "最低价不能高于最高价" }
                    sizeFilter=size.text.toString();styleFilter=style.text.toString();partFilter=parts.text.toString()
                    minPrice=low.text.toString();maxPrice=high.text.toString()
                    dialog.dismiss();refresh()
                }
            }
        }; dialog.show()
    }

    private fun choose(title: String, options: List<String>, current: String? = null,
                       moreFilters: Boolean = false, selected: (String) -> Unit) {
        val box = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.dialogTitle(box, title)
        val optionsBox = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val scroll = object : ScrollView(requireContext()) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val limit = (resources.displayMetrics.heightPixels * 0.55f).toInt()
                val parentLimit = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) limit
                    else MeasureSpec.getSize(heightMeasureSpec)
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(minOf(limit, parentLimit), MeasureSpec.AT_MOST))
            }
        }.apply { addView(optionsBox); isVerticalScrollBarEnabled = false }
        box.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        var dialog: AlertDialog? = null
        options.forEach { value ->
            optionsBox.addView(WardrobeUi.selectionRow(requireContext(), value, "",
                if (value.startsWith("全部")) "全" else value.take(1), value == current) {
                dialog?.dismiss()
                if (value != current) selected(value)
            })
        }
        val actions = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        box.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        if (moreFilters) WardrobeUi.dialogButton(actions, "尺码等更多筛选") {
            dialog?.dismiss(); advancedFilters()
        }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = 0 }
        WardrobeUi.dialogButton(actions, "关闭") { dialog?.dismiss() }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = if (moreFilters) dp(8) else 0
        }
        dialog = WardrobeUi.showDialog(requireContext(), box, scrollable = false)
    }
    private fun attempt(action: () -> Unit) { try { action() } catch (error: Exception) { host.toast(error.message ?: "保存失败，原有数据已保留") } }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private data class CardDrag(val id: String, val wardrobe: Boolean)

    companion object {
        fun newInstance(wardrobeId: String? = null) = WardrobeFragment().apply {
            arguments = Bundle().apply { putString("wardrobeId", wardrobeId) }
        }
    }
}
