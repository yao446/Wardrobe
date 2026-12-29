package com.example.wardrobe.ui

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.viewpager.widget.PagerAdapter
import androidx.viewpager.widget.ViewPager
import android.widget.*
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.fragment.app.Fragment
import com.example.wardrobe.MainActivity
import com.example.wardrobe.R
import com.example.wardrobe.data.CategoryCatalog
import com.example.wardrobe.data.ImageStore
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.viewmodel.ItemDetailViewModel
import com.example.wardrobe.model.WardrobeItem

class ItemDetailFragment : Fragment(R.layout.fragment_item_detail) {
    private val host: MainActivity get() = requireActivity() as MainActivity
    private val ink = Color.parseColor("#49323F")
    private val muted = Color.parseColor("#8E7984")
    private val pink = Color.parseColor("#AD4F70")
    private lateinit var content: LinearLayout
    private var photoIndex = 0
    private var selectedPhoto: String? = null
    private var photoPager: ViewPager? = null
    private var photoDialog: Dialog? = null
    private var detailsDialog: AlertDialog? = null
    private var actionDialog: AlertDialog? = null
    private val model by lazy { ViewModelProvider(this)[ItemDetailViewModel::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        photoIndex = savedInstanceState?.getInt("detailPhotoIndex") ?: 0
        selectedPhoto = savedInstanceState?.getString("detailPhotoName")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("detailPhotoIndex", photoIndex)
        outState.putString("detailPhotoName", selectedPhoto)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        photoPager?.clearOnPageChangeListeners()
        photoPager?.adapter = null; photoPager = null
        photoDialog?.dismiss(); photoDialog = null
        detailsDialog?.dismiss(); detailsDialog = null
        actionDialog?.dismiss(); actionDialog = null
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        WardrobeUi.styleNavigation(requireActivity().findViewById(R.id.bottom_navigation))
        super.onViewCreated(view, savedInstanceState)
        content = view.findViewById(R.id.detail_content)
        model.page.observe(viewLifecycleOwner) { page ->
            if (page.source === model.updates.value) render(page.detail)
        }
        model.notices.observe(viewLifecycleOwner) { handleNotice() }
    }

    override fun onResume() {
        super.onResume()
        view?.post { if (isResumed) handleNotice() }
    }

    private fun handleNotice() {
        if (!isResumed || parentFragmentManager.isStateSaved) return
        val notice = model.notices.value?.take() ?: return
        if (!notice.failed) actionDialog?.dismiss()
        else actionDialog?.let { setMoving(it, false) }
        notice.message?.let { host.toast(it) }
        notice.deletedFrom?.let { host.showCloset(it) }
    }

    private fun render(detail: ItemDetailViewModel.Detail?) {
        photoPager?.clearOnPageChangeListeners()
        photoPager?.adapter = null; photoPager = null
        content.removeAllViews()
        if (detail == null) {
            text(content, "这件收藏已不在衣柜里", 22, true)
            button(content, "返回衣柜") { host.showWardrobes() }
            return
        }
        val item = detail.item
        val heading = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), 0)
        }
        content.addView(heading, LinearLayout.LayoutParams(-1, -2))
        WardrobeUi.header(heading, item.name, onBack = { if (readyForAction(detail)) host.showCloset(item.wardrobeId) })
        val headerRow = heading.getChildAt(0) as LinearLayout
        headerRow.removeViewAt(headerRow.childCount - 1)
        headerRow.addView(Button(requireContext()).apply {
            text = "更多"; contentDescription = "更多信息与管理操作"
            WardrobeUi.styleButton(this, "text")
            setOnClickListener { showMore(detail, this) }
        }, LinearLayout.LayoutParams(-2, dp(48)))
        showPhotos(item)

        val productDetails = panel("商品详情")
        val category = item.category.trim()
        fun attribute(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
            item.attributes[key]?.trim()?.takeIf { it.isNotEmpty() }
        } ?: "未知"
        row(productDetails, "类型", category.ifBlank { "未知" })
        when {
            category == "汉服" -> {
                row(productDetails, "朝代", attribute("朝代参考"))
                row(productDetails, "裙腰", attribute("裙腰位置"))
                val sweep = attribute("摆围（米）")
                row(productDetails, "裙摆", if (sweep.toBigDecimalOrNull() != null) sweep + "米" else sweep)
            }
            category.equals("Lolita", ignoreCase = true) -> {
                row(productDetails, "款式", attribute("类型"))
                row(productDetails, "风格", attribute("风格"))
            }
            category == "小物" -> row(productDetails, "款式", attribute("小物类型", "款式"))
        }

        val statusPanel = panel("当前状态")
        val statusLine = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        statusPanel.addView(statusLine, LinearLayout.LayoutParams(-1, -2))
        val statusLabel = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        statusLine.addView(statusLabel, LinearLayout.LayoutParams(0, -2, 1f))
        val overallStatus = detail.overallStatus
        text(statusLabel, overallStatus, 16, true, pink).apply {
            WardrobeUi.status(this)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            contentDescription = overallStatus
            layoutParams = LinearLayout.LayoutParams(-2, -2)
        }
        if (item.purchaseGroups.isEmpty()) {
            statusLine.addView(Button(requireContext()).apply {
                text = "编辑状态"
                WardrobeUi.styleButton(this, "text")
                setOnClickListener { if (readyForAction(detail)) chooseStatus(detail.purchases.single()) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        } else detail.purchases.forEach { group ->
            val line = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
            text(line, group.name, 14).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            line.addView(Button(requireContext()).apply {
                text = group.status
                contentDescription = "编辑" + group.name + "的状态，当前" + group.status
                WardrobeUi.styleDialogButton(this, "text")
                WardrobeUi.buttonIcon(this, R.drawable.ic_edit, size = 16)
                setOnClickListener { if (readyForAction(detail)) chooseStatus(group) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            statusPanel.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }

        val amountPanel = panel("商品价格")
        row(amountPanel, "总价", detail.price)
        detail.purchases.forEach { group ->
            if (group.id != null) {
                space(amountPanel, 10)
                text(amountPanel, group.name + " · " + group.mode, 14, true, pink)
            }
            group.prices.forEach { (label, value) -> row(amountPanel, label, value) }
        }

        if (detail.parts.isNotEmpty()) {
            val partsPanel = panel("这一套包含")
            detail.parts.forEach { part ->
                text(partsPanel, part.name, 17, true, pink)
                part.purchase?.let { row(partsPanel, "购买分组", it) }
                row(partsPanel, "尺码", part.size)
                part.price?.let { row(partsPanel, "价格", it) }
                space(partsPanel, 8)
            }
        }
        val basics = panel("收藏信息")
        row(basics, "所属衣柜", detail.wardrobe)
        row(basics, "上市日期", detail.release)
        row(basics, "记录日期", detail.created)
    }

    private fun readyForAction(detail: ItemDetailViewModel.Detail): Boolean {
        if (model.canAct(detail)) return true
        host.toast("收藏正在更新，请稍候再操作")
        return false
    }

    private fun showMore(detail: ItemDetailViewModel.Detail, anchor: View) {
        if (!readyForAction(detail)) return
        val item = detail.item
        PopupMenu(requireContext(), anchor).apply {
            listOf("更多信息", "编辑收藏", "复制为新记录", "移入其他衣柜", "删除这条记录").forEach { menu.add(it) }
            setOnMenuItemClickListener { action ->
                if (!readyForAction(detail)) return@setOnMenuItemClickListener true
                when (action.title.toString()) {
                    "更多信息" -> showInformation(detail)
                    "编辑收藏" -> host.showEditor(itemId = item.id)
                    "复制为新记录" -> host.showEditor(copyFromId = item.id, wardrobeId = item.wardrobeId)
                    "移入其他衣柜" -> chooseWardrobe(detail)
                    "删除这条记录" -> confirmDelete(item)
                }
                true
            }
        }.show()
    }

    private fun showInformation(detail: ItemDetailViewModel.Detail) {
        val item = detail.item
        val basics = dialogContent()
        row(basics, "尺码方式", if (item.splitSizing) "分码" else "单码")
        if (!item.splitSizing) row(basics, "统一尺码", item.size.ifBlank { "未填写" })
        optional(basics, "颜色 / 款式", item.color)
        optional(basics, "店铺", item.shop)
        optional(basics, "品牌", item.brand)
        optional(basics, "购买平台", item.platform)
        optional(basics, "标签", item.tags)
        detail.attributes.forEach { (key, value) -> row(basics, key, value) }
        if (item.link.isNotBlank()) {
            row(basics, "商品链接", item.link)
            button(basics, "复制商品链接") {
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("商品链接", item.link))
                host.toast("链接已复制")
            }
        }
        if (item.notes.isNotBlank()) {
            text(basics, "备注", 16, true)
            text(basics, item.notes, 15).setTextIsSelectable(true)
        }
        detail.partAttributes.forEach { (name, attributes) ->
            text(basics, name, 16, true)
            attributes.forEach { (key, value) -> row(basics, key, value) }
        }
        showDetailsDialog("更多信息", basics)
    }

    private fun showPayments(detail: ItemDetailViewModel.Detail) {
        val item = detail.item
        val paymentsPanel = dialogContent()
        if (item.payments.isEmpty()) text(paymentsPanel, "暂无付款记录", 14, false, muted)
        detail.payments.forEach { (payment, amount, paid) ->
            val progress = if (payment.type == "退款") {
                if (payment.paid) "已退" else "待退"
            } else if (paid) "已付" else "待付"
            row(paymentsPanel, "${payment.displayName} · $progress", amount)
            if (payment.type == "意向金") text(paymentsPanel, if (payment.creditToGoods) "抵扣货款" else "不抵货款，另计费用", 12, false, muted)
            val plannedDate = payment.dueDate.ifBlank { if (payment.type == "尾款" && !paid) "待定" else "" }
            optional(paymentsPanel, if (payment.type == "退款") "预计到账日期" else "计划支付日期", plannedDate)
            if (paid) optional(paymentsPanel, if (payment.type == "退款") "实际到账日期" else "实际支付日期", payment.date.ifBlank { "未记录" })
            optional(paymentsPanel, "备注", payment.note)
            space(paymentsPanel, 10)
        }
        button(paymentsPanel, "编辑付款记录") {
            detailsDialog?.dismiss()
            host.showEditor(itemId = item.id)
        }
        showDetailsDialog("付款明细", paymentsPanel)
    }

    private fun dialogContent(): LinearLayout = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), dp(12))
    }

    private fun showDetailsDialog(title: String, details: LinearLayout) {
        detailsDialog?.dismiss()
        val scroll = ScrollView(requireContext()).apply { addView(details) }
        detailsDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(title).setView(scroll)
            .setPositiveButton("关闭", null).show()
    }

    private fun confirmDelete(item: WardrobeItem) {
        actionDialog?.dismiss()
        val body = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.warningBadge(body)
        WardrobeUi.dialogTitle(body, "删除「${item.name}」？", centered = true)
        val warning = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            WardrobeUi.surface(this, soft = true, radius = 12)
        }
        body.addView(warning, LinearLayout.LayoutParams(-1, -2))
        text(warning, "这件收藏及其衣服组成、价格和付款记录将从衣柜中移除。", 13, false, muted).apply {
            gravity = Gravity.CENTER
        }
        text(warning, "此操作无法撤销。", 12, false, WardrobeUi.danger).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val actions = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        WardrobeUi.dialogButton(actions, "删除", "destructive") {
            model.delete()
        }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = 0 }
        WardrobeUi.dialogButton(actions, "先留着") { actionDialog?.dismiss() }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        }
        actionDialog = WardrobeUi.showDialog(requireContext(), body)
    }
    private fun chooseStatus(purchase: ItemDetailViewModel.Purchase) {
        actionDialog?.dismiss()
        val body = WardrobeUi.dialogContent(requireContext())
        val title = if (purchase.id == null) "这件现在到哪一步了？" else purchase.name + " · 编辑状态"
        WardrobeUi.dialogTitle(body, title)
        val remainingTail = purchase.remaining
        val summary = TextView(requireContext()).apply {
            WardrobeUi.styleText(this)
            text = "当前 ${purchase.status} · " + if (remainingTail == "待确认") "尾款待确认" else "还差$remainingTail"
            textSize = 13f; setTextColor(WardrobeUi.highlight)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            WardrobeUi.surface(this, soft = true, radius = 12)
        }
        body.addView(summary, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        if (purchase.status !in CategoryCatalog.entryStatuses) {
            text(body, "这是旧记录的状态，选择下方状态即可更新。", 12, false, muted)
        }
        val statuses = listOf(
            Triple("待入定", "等待支付定金", "定"),
            Triple("待补尾款", "定金已付，等待补齐尾款", "尾"),
            Triple("待发货", "货款已付清，等待店家发货", "发"),
            Triple("待收货", "已经发货，等待签收", "收"),
            Triple("已拥有", "已经收到，收进我的衣柜", "藏")
        )
        statuses.forEach { (status, description, badge) ->
            body.addView(WardrobeUi.selectionRow(requireContext(), status, description, badge, status == purchase.status) {
                if (status == purchase.status) { actionDialog?.dismiss(); return@selectionRow }
                model.setStatus(purchase.id, status)
            }, LinearLayout.LayoutParams(-1, -2))
        }
        WardrobeUi.dialogButton(body, "取消") { actionDialog?.dismiss() }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
        }
        actionDialog = WardrobeUi.showDialog(requireContext(), body)
    }
    private fun setMoving(dialog: AlertDialog, moving: Boolean) {
        val list = dialog.listView ?: return
        list.isEnabled = !moving
        dialog.setCancelable(!moving)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.isEnabled = !moving
    }

    private fun chooseWardrobe(detail: ItemDetailViewModel.Detail) {
        if (detail.choices.isEmpty()) { host.toast("先创建另一个衣柜，再移动这件收藏"); return }
        // A normal setItems callback dismisses immediately, before the write completes.
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle("移入哪个衣柜？")
            .setItems(detail.choiceNames, null).setNegativeButton("取消", null).show()
        actionDialog = dialog
        dialog.listView?.setOnItemClickListener { parent, _, index, _ ->
            if (!parent.isEnabled) return@setOnItemClickListener
            if (!readyForAction(detail)) { dialog.dismiss(); return@setOnItemClickListener }
            val target = detail.choices[index]
            if (!CategoryCatalog.isWardrobeType(target.category)) {
                host.toast("请先在衣柜页设置“${target.name}”的类型，再移动商品")
                return@setOnItemClickListener
            }
            setMoving(dialog, true)
            model.move(target.id)
        }
    }
    private fun showPhotos(item: WardrobeItem) {
        if (item.photos.isEmpty()) {
            photoIndex = 0; selectedPhoto = null
            text(panel("还没有照片"), "可以在编辑页面添加喜欢的照片。", 14, false, muted)
            return
        }
        photoIndex = item.photos.indexOf(selectedPhoto).takeIf { it >= 0 }
            ?: photoIndex.coerceIn(0, item.photos.lastIndex)
        selectedPhoto = item.photos[photoIndex]
        val imageStore = ImageStore(requireContext())
        val pager = object : ViewPager(requireContext()) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = View.MeasureSpec.getSize(widthMeasureSpec)
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec((width * 1.2f).toInt(), View.MeasureSpec.EXACTLY))
            }
        }.apply {
            isSaveEnabled = false
            adapter = object : PagerAdapter() {
                override fun getCount(): Int = item.photos.size
                override fun isViewFromObject(view: View, value: Any): Boolean = view === value
                override fun instantiateItem(container: ViewGroup, position: Int): Any {
                    val name = item.photos[position]
                    val photo = ImageView(requireContext()).apply {
                        contentDescription = "${item.name}，点击查看大图"
                        setOnClickListener { showPhoto(name, item.name) }
                    }
                    container.addView(photo, ViewGroup.LayoutParams(-1, -1))
                    imageStore.loadInto(name, photo)
                    return photo
                }
                override fun destroyItem(container: ViewGroup, position: Int, value: Any) {
                    container.removeView(value as View)
                }
            }
        }
        photoPager = pager
        content.addView(pager, LinearLayout.LayoutParams(-1, dp(320)).apply { topMargin = dp(8) })
        val dots = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val indicator = HorizontalScrollView(requireContext()).apply {
            isHorizontalScrollBarEnabled = false; isFillViewport = true
            addView(dots, ViewGroup.LayoutParams(-2, -1))
            visibility = if (item.photos.size > 1) View.VISIBLE else View.GONE
        }
        content.addView(indicator, LinearLayout.LayoutParams(-1, dp(28)))
        item.photos.forEach { _ ->
            dots.addView(View(requireContext()), LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginStart = dp(4); marginEnd = dp(4)
            })
        }
        fun updateDots(position: Int) {
            for (index in 0 until dots.childCount) {
                dots.getChildAt(index).background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (index == position) pink else Color.parseColor("#E8CED9"))
                }
            }
            indicator.post {
                if (photoPager === pager) {
                    val dot = dots.getChildAt(position)
                    indicator.smoothScrollTo((dot.left + dot.width / 2 - indicator.width / 2).coerceAtLeast(0), 0)
                }
            }
        }
        pager.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) {
                photoIndex = position; selectedPhoto = item.photos[position]
                updateDots(position)
            }
        })
        pager.setCurrentItem(photoIndex, false)
        updateDots(photoIndex)
    }
    private fun showPhoto(name: String, title: String) {
        photoDialog?.dismiss()
        val dialog = Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val frame = FrameLayout(requireContext()).apply { setBackgroundColor(Color.BLACK) }
        val image = ImageView(requireContext()).apply { contentDescription = title }
        frame.addView(image, FrameLayout.LayoutParams(-1, -1))
        val close = android.widget.ImageButton(requireContext()).apply {
            setImageResource(R.drawable.ic_close)
            contentDescription = "关闭大图"
            imageTintList = ColorStateList.valueOf(pink)
            WardrobeUi.surface(this, soft = true, radius = 24)
            setPadding(dp(13), dp(13), dp(13), dp(13))
            setOnClickListener { dialog.dismiss() }
        }
        frame.addView(close, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(24); marginEnd = dp(16)
        })
        photoDialog = dialog
        dialog.setOnDismissListener { if (photoDialog === dialog) photoDialog = null }
        dialog.setContentView(frame); dialog.show()
        ImageStore(requireContext()).loadInto(name, image)
        image.scaleType = ImageView.ScaleType.FIT_CENTER
    }
    private fun panel(title: String): LinearLayout {
        val block = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            WardrobeUi.surface(this, radius = 20)
        }
        content.addView(block, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(16); marginStart = dp(16); marginEnd = dp(16)
        })
        text(block, title, 17, true)
        space(block, 8)
        return block
    }

    private fun optional(parent: LinearLayout, label: String, value: String) { if (value.isNotBlank()) row(parent, label, value) }
    private fun row(parent: LinearLayout, label: String, value: String) {
        val line = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val title = TextView(requireContext()).apply {
            WardrobeUi.styleText(this); text = label; textSize = 13f
            setPadding(0, dp(3), dp(12), dp(3))
        }
        val detail = TextView(requireContext()).apply {
            WardrobeUi.styleText(this); text = value; textSize = 15f; setTextColor(ink)
            gravity = android.view.Gravity.END; setTextIsSelectable(true)
        }
        line.addView(title, LinearLayout.LayoutParams(dp(94), -2))
        line.addView(detail, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5); bottomMargin = dp(5) })
    }

    private fun text(parent: LinearLayout, value: String, size: Int, bold: Boolean = false, color: Int = ink): TextView {
        return TextView(requireContext()).apply {
            WardrobeUi.styleText(this, heading = bold)
            text = value; textSize = size.toFloat(); setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
        }
    }

    private fun button(parent: LinearLayout, label: String, click: () -> Unit) {
        val horizontal = parent.orientation == LinearLayout.HORIZONTAL
        val role = when {
            label.contains("删除") -> "danger"
            label == "编辑收藏" || label == "去我的衣柜" -> "primary"
            label == "复制为新记录" || label == "移入其他衣柜" -> "secondary"
            else -> "text"
        }
        val action = Button(requireContext()).apply {
            text = label; WardrobeUi.styleButton(this, role)
            setOnClickListener { click() }
        }
        val params = if (horizontal) LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
            else LinearLayout.LayoutParams(-2, -2)
        params.topMargin = dp(6)
        parent.addView(action, params)
    }

    private fun space(parent: LinearLayout, height: Int) = parent.addView(View(requireContext()), LinearLayout.LayoutParams(1, dp(height)))
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    companion object {
        private const val ARG_ID = ItemDetailViewModel.ITEM_ID
        fun newInstance(id: String) = ItemDetailFragment().apply { arguments = Bundle().apply { putString(ARG_ID, id) } }
    }
}
