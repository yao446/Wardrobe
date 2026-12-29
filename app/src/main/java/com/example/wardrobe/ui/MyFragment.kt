package com.example.wardrobe.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.view.isNotEmpty
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.fragment.app.Fragment
import com.example.wardrobe.MainActivity
import com.example.wardrobe.R
import com.example.wardrobe.data.ImageStore
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.viewmodel.MyViewModel
import java.text.NumberFormat
import java.util.Locale

class MyFragment : Fragment(R.layout.fragment_my) {
    private val host: MainActivity get() = requireActivity() as MainActivity
    private val ink = WardrobeUi.ink
    private val muted = WardrobeUi.muted
    private val pink = WardrobeUi.accent
    private val model by lazy { ViewModelProvider(this)[MyViewModel::class.java] }
    private val images by lazy { ImageStore(requireContext()) }
    private var nicknameDialog: AlertDialog? = null
    private var panelDialog: AlertDialog? = null
    private var deleteDialog: AlertDialog? = null
    private val photos = mutableListOf<ImageView>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        WardrobeUi.styleNavigation(requireActivity().findViewById(R.id.bottom_navigation))
        val content = view.findViewById<LinearLayout>(R.id.my_content)
        val nickname = view.findViewById<TextView>(R.id.my_nickname)
        view.findViewById<View>(R.id.my_header).background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(WardrobeUi.soft, requireContext().getColor(R.color.wardrobe_background)))
        val editProfile = view.findViewById<View>(R.id.my_edit_profile)
        editProfile.setOnClickListener {
            model.page.value?.let { page -> editNickname(page.nickname) }
        }
        view.findViewById<View>(R.id.my_about).setOnClickListener { showAbout() }

        val gridRow = line(content)
        val wardrobes = metric(gridRow, "衣柜")
        val items = metric(gridRow, "收藏记录")
        val owned = metric(gridRow, "已拥有")
        val tasks = panel(content, top = 8, paddingTop = 12)
        text(tasks, "我的待办", 17, true)
        val columns = if (resources.configuration.screenWidthDp / resources.configuration.fontScale < 300) 2 else 4
        val badges = linkedMapOf<String, (Int) -> Unit>()
        val icons = listOf("待入定" to R.drawable.ic_my_deposit, "待发货" to R.drawable.ic_my_package,
            "待收货" to R.drawable.ic_my_delivery, "待补尾款" to R.drawable.ic_my_wallet)
        icons.chunked(columns).forEach { group ->
            val row = line(tasks)
            group.forEach { (label, icon) -> badges[label] = statusButton(row, label, icon) }
        }
        divider(tasks)
        val draftCount = row(tasks, "草稿箱", R.drawable.ic_my_draft) { model.page.value?.let(::showDrafts) }

        val heading = line(content).apply { setPadding(dp(7), dp(6), dp(4), 0) }
        heading.addView(TextView(requireContext()).apply {
            WardrobeUi.styleText(this, true); text = "翻翻衣柜"; textSize = 18f
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val shuffle = Button(requireContext()).apply {
            WardrobeUi.styleButton(this, "text")
            text = "换一组"; WardrobeUi.buttonIcon(this, R.drawable.ic_my_refresh, size = 20)
            setPadding(dp(8), 0, dp(4), 0)
            setOnClickListener { model.shuffle() }
        }
        heading.addView(shuffle, LinearLayout.LayoutParams(-2, -2))
        val gallery = line(content).apply { weightSum = 3f; gravity = Gravity.CENTER }
        repeat(3) { index ->
            val image = object : AppCompatImageView(requireContext()) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val width = MeasureSpec.getSize(widthMeasureSpec)
                    setMeasuredDimension(width, minOf(width * 4 / 3, dp(260)))
                }
            }.apply {
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, dp(10).toFloat())
                    }
                }
                clipToOutline = true; isFocusable = true
                setOnClickListener { model.page.value?.gallery?.getOrNull(index)?.let { host.showItem(it.id) } }
            }
            photos.add(image)
            gallery.addView(image, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        val empty = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        }
        content.addView(empty, LinearLayout.LayoutParams(-1, -2))
        val hint = text(empty, "", 14, false, muted).apply { gravity = Gravity.CENTER }
        button(empty, "去我的衣柜") { host.showWardrobes() }

        val preferences = panel(content, top = 14, paddingTop = 3)
        row(preferences, "店铺记录", R.drawable.ic_my_shop) { model.page.value?.let(::showShops) }
        divider(preferences)
        row(preferences, "收藏统计", R.drawable.ic_stats) {
            if (!childFragmentManager.isStateSaved &&
                childFragmentManager.findFragmentByTag(StatisticsDialogFragment.TAG) == null)
                StatisticsDialogFragment().show(childFragmentManager, StatisticsDialogFragment.TAG)
        }
        divider(preferences)
        val hidden = SwitchCompat(requireContext()).apply {
            text = "隐藏金额"; textSize = 16f; setTextColor(ink); minHeight = dp(48)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_my_visibility, 0, 0, 0)
            compoundDrawablePadding = dp(14)
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(pink, Color.WHITE))
            trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf("#E8BACA".toColorInt(), "#E5DDE2".toColorInt()))
        }
        preferences.addView(hidden, LinearLayout.LayoutParams(-1, -2))

        fun displayPreference(value: Boolean) {
            hidden.setOnCheckedChangeListener(null)
            hidden.isChecked = value
            hidden.setOnCheckedChangeListener { _, checked -> model.setHidden(checked) }
        }
        val countFormat = NumberFormat.getIntegerInstance(Locale.CHINA).apply { isGroupingUsed = false }
        content.visibility = View.INVISIBLE
        model.page.observe(viewLifecycleOwner) { page ->
            content.visibility = View.VISIBLE
            nickname.text = page.nickname.ifBlank { "我的衣橱" }
            editProfile.contentDescription = "${nickname.text}，修改昵称"
            wardrobes.text = countFormat.format(page.wardrobeCount)
            items.text = countFormat.format(page.itemCount)
            owned.text = countFormat.format(page.owned)
            badges.forEach { (label, update) -> update(page.statuses.getValue(label)) }
            draftCount.text = countFormat.format(page.drafts.size)
            displayPreference(page.hidden)
            shuffle.visibility = if (page.canShuffle) View.VISIBLE else View.GONE
            gallery.visibility = if (page.gallery.isEmpty()) View.GONE else View.VISIBLE
            empty.visibility = if (page.gallery.isEmpty()) View.VISIBLE else View.GONE
            hint.text = if (page.itemCount == 0) "暂无参与统计的收藏，添加商品后会显示在这里。"
                else "已拥有的收藏添加照片后，就能在这里翻看。"
            photos.forEachIndexed { index, image ->
                val entry = page.gallery.getOrNull(index)
                image.visibility = if (entry == null) View.GONE else View.VISIBLE
                if (entry == null) images.clear(image) else {
                    image.contentDescription = "查看${entry.name}"
                    images.loadThumbnail(entry.photo, image, dp(180))
                }
            }
        }
        model.notices.observe(viewLifecycleOwner) { event ->
            val notice = event.take() ?: return@observe
            if (notice.nicknameSaved) nicknameDialog?.dismiss()
            notice.error?.let { host.toast(it); model.page.value?.let { page -> displayPreference(page.hidden) } }
        }
    }

    override fun onDestroyView() {
        nicknameDialog?.dismiss(); nicknameDialog = null
        deleteDialog?.dismiss(); deleteDialog = null
        panelDialog?.dismiss(); panelDialog = null
        photos.forEach { images.clear(it) }
        photos.clear()
        super.onDestroyView()
    }

    private fun showAbout() {
        val about = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.dialogTitle(about, "关于这间衣橱")
        val context = requireContext()
        @Suppress("DEPRECATION")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        text(about, "${getString(R.string.app_name)} · 版本 $version", 15, true)
        text(about, "服饰、娃娃、照片与付款记录保存在本机，无需登录即可管理收藏。", 14)
        text(about, "一套按一条记录，草稿和已取消记录不计入统计。", 12, false, muted)
        text(about, "显示设置会在重新打开 App 后保留。", 12, false, muted)
        WardrobeUi.dialogButton(about, "知道了") { panelDialog?.dismiss() }
        panelDialog = WardrobeUi.showDialog(context, about)
    }

    private fun showDrafts(page: MyViewModel.Page) {
        val draftsPanel = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.dialogTitle(draftsPanel, "草稿箱 · ${page.drafts.size}")
        if (page.drafts.isEmpty()) text(draftsPanel, "暂无草稿。编辑时选择“保存草稿”，就可以稍后继续。", 14, false, muted)
        else {
            page.drafts.forEach { draft ->
                text(draftsPanel, draft.name, 17, true)
                text(draftsPanel, draft.description, 12, false, muted)
                val draftActions = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
                draftsPanel.addView(draftActions, LinearLayout.LayoutParams(-1, -2))
                button(draftActions, "继续编辑") {
                    panelDialog?.dismiss()
                    host.showEditor(draftId = draft.id)
                }
                button(draftActions, "删除草稿") {
                    deleteDialog = MaterialAlertDialogBuilder(requireContext()).setTitle("删除这份草稿？")
                        .setMessage("只删除草稿，不影响已经保存的收藏记录。").setNegativeButton("保留", null)
                        .setPositiveButton("删除") { _, _ ->
                            panelDialog?.dismiss()
                            model.deleteDraft(draft.id, page)
                        }.show()
                }
                space(draftsPanel, 12)
            }
        }
        panelDialog = WardrobeUi.showDialog(requireContext(), draftsPanel)
    }

    private fun showShops(page: MyViewModel.Page) {
        val shops = page.shops.entries.toList()
        val adapter = object : ArrayAdapter<Map.Entry<String, List<MyViewModel.Entry>>>(
            requireContext(), android.R.layout.simple_list_item_1, shops
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val label = (convertView as? TextView) ?: TextView(context).apply {
                    minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
                    textSize = 15f; setTextColor(ink); setPadding(0, dp(8), 0, dp(8))
                }
                val shop = shops[position]
                label.text = String.format(Locale.CHINA, "%s  ·  %d 件", shop.key, shop.value.size)
                return label
            }
        }
        showList("店铺记录", "给收藏填写店铺后，就能在这里按店查看。", adapter) { index ->
            val shop = shops[index]
            showItems(shop.key, shop.value)
        }
    }

    private fun showItems(title: String, entries: List<MyViewModel.Entry>) {
        val adapter = object : BaseAdapter() {
            override fun getCount() = entries.size
            override fun getItem(position: Int) = entries[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(parent.context).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8))
                    addView(ImageView(context).apply { id = android.R.id.icon; contentDescription = null },
                        LinearLayout.LayoutParams(dp(52), dp(62)).apply { marginEnd = dp(12) })
                    val labels = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    text(labels, "", 15, true).id = android.R.id.text1
                    text(labels, "", 13, false, muted).id = android.R.id.text2
                    addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                }
                val entry = entries[position]
                row.findViewById<TextView>(android.R.id.text1).text = entry.name
                row.findViewById<TextView>(android.R.id.text2).text = entry.detail
                images.loadThumbnail(entry.photo, row.findViewById(android.R.id.icon), dp(80))
                return row
            }
        }
        showList(title, "暂无相关收藏。", adapter) { host.showItem(entries[it].id) }
    }

    private fun showList(title: String, empty: String, adapter: BaseAdapter, onItem: (Int) -> Unit) {
        val box = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.dialogTitle(box, title)
        if (adapter.isEmpty) {
            text(box, empty, 14, false, muted)
            panelDialog = WardrobeUi.showDialog(requireContext(), box)
            return
        }
        val list = ListView(requireContext()).apply {
            divider = WardrobeUi.border.toDrawable()
            dividerHeight = dp(1)
            this.adapter = adapter
            setRecyclerListener { row -> row.findViewById<ImageView>(android.R.id.icon)?.let(images::clear) }
            setOnItemClickListener { _, _, position, _ ->
                panelDialog?.dismiss()
                onItem(position)
            }
        }
        box.addView(list, LinearLayout.LayoutParams(-1, -2, 1f))
        panelDialog = WardrobeUi.showDialog(requireContext(), box, scrollable = false).also { dialog ->
            dialog.setOnDismissListener {
                for (i in 0 until list.childCount) {
                    list.getChildAt(i).findViewById<ImageView>(android.R.id.icon)?.let(images::clear)
                }
                list.adapter = null
                if (panelDialog === dialog) panelDialog = null
            }
        }
    }

    private fun editNickname(currentName: String) {
        val input = EditText(requireContext()).apply {
            WardrobeUi.styleInput(this)
            setText(currentName); hint = "给你的衣橱起个名字"; isSingleLine = true; setSelection(text.length)
        }
        val wrapper = LinearLayout(requireContext()).apply {
            setPadding(dp(24), dp(8), dp(24), 0); addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle("修改昵称").setView(wrapper)
            .setNegativeButton("取消", null).setPositiveButton("保存", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty()) { input.error = "请输入昵称"; return@setOnClickListener }
                model.rename(name)
            }
        }
        nicknameDialog = dialog
        dialog.setOnDismissListener { if (nicknameDialog === dialog) nicknameDialog = null }
        dialog.show()
    }
    private fun line(parent: LinearLayout): LinearLayout = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private fun panel(parent: LinearLayout, top: Int, paddingTop: Int): LinearLayout = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(paddingTop), dp(14), dp(3))
        WardrobeUi.surface(this, radius = 16)
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }

    private fun divider(parent: LinearLayout) {
        parent.addView(View(requireContext()).apply { setBackgroundColor(WardrobeUi.border) },
            LinearLayout.LayoutParams(-1, dp(1)))
    }

    private fun metric(parent: LinearLayout, label: String): TextView {
        if (parent.isNotEmpty()) {
            parent.addView(View(requireContext()).apply { setBackgroundColor(WardrobeUi.border) },
                LinearLayout.LayoutParams(dp(1), dp(34)))
        }
        val column = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6))
        }
        parent.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        val value = text(column, "", 25, true).apply {
            gravity = Gravity.CENTER; includeFontPadding = false
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
        }
        text(column, label, 14).gravity = Gravity.CENTER
        return value
    }

    private fun statusButton(parent: LinearLayout, label: String, icon: Int): (Int) -> Unit {
        val button = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isFocusable = true
            setOnClickListener { model.page.value?.todos?.get(label)?.let { showItems(label, it) } }
        }
        parent.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        val holder = FrameLayout(requireContext())
        button.addView(holder, LinearLayout.LayoutParams(dp(62), dp(52)))
        holder.addView(ImageView(requireContext()).apply { setImageResource(icon) },
            FrameLayout.LayoutParams(dp(37), dp(37), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
        val badge = TextView(requireContext()).apply {
            textSize = 11f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            gravity = Gravity.CENTER; minWidth = dp(22); minHeight = dp(22)
            setPadding(dp(4), 0, dp(4), 0)
            background = GradientDrawable().apply {
                setColor(pink); cornerRadius = dp(16).toFloat(); setStroke(dp(1), Color.WHITE)
            }
        }
        holder.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.TOP).apply { topMargin = dp(4) })
        text(button, label, 14).apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, dp(8)) }
        return { count ->
            badge.text = if (count > 99) "99+" else count.toString()
            badge.visibility = if (count == 0) View.GONE else View.VISIBLE
            button.contentDescription = "$label，$count 条"
        }
    }

    private fun row(parent: LinearLayout, label: String, icon: Int, click: () -> Unit): TextView {
        val line = line(parent).apply {
            minimumHeight = dp(48); isFocusable = true
            setOnClickListener { click() }
        }
        line.addView(ImageView(requireContext()).apply { setImageResource(icon) },
            LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) })
        val title = TextView(requireContext()).apply {
            WardrobeUi.styleText(this); text = label; textSize = 16f; setTextColor(ink)
        }
        val detail = TextView(requireContext()).apply {
            WardrobeUi.styleText(this); textSize = 15f
            gravity = Gravity.END
        }
        line.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(detail, LinearLayout.LayoutParams(-2, -2))
        line.addView(ImageView(requireContext()).apply {
            setImageResource(R.drawable.ic_back); rotation = 180f; setColorFilter(muted)
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(6) })
        return detail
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
}
