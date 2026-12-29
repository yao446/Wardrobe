package com.example.wardrobe.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.MainActivity
import com.example.wardrobe.R
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.domain.SceneRules.Page
import com.example.wardrobe.domain.SceneRules.Piece
import com.example.wardrobe.domain.SceneRules.Zone
import com.example.wardrobe.viewmodel.SceneViewModel
import com.google.android.material.button.MaterialButton

class SceneFragment : Fragment(R.layout.fragment_scene) {
    private val host get() = requireActivity() as MainActivity
    private val model by lazy { ViewModelProvider(this)[SceneViewModel::class.java] }
    private val images by lazy { ImageStore(requireContext()) }
    private var cabinet: WardrobeSceneView? = null
    private var dialog: AlertDialog? = null
    private var lastPage: Page? = null
    private var lastOpen = false
    private var lastSkin = 0
    private var choices = emptyMap<Zone, String>()
    internal val displayedWardrobeId get() = lastPage?.mainId

    private fun Zone.label() = when (this) {
        Zone.RAIL -> "挂衣杆"
        Zone.SHOES -> "鞋架"
        Zone.DOLLS -> "娃娃格"
        Zone.HAIR -> "发饰"
        Zone.ACCESSORIES -> "配饰"
        Zone.SOCKS -> "袜子"
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        WardrobeUi.styleNavigation(requireActivity().findViewById(R.id.bottom_navigation))
        val scene = view.findViewById<WardrobeSceneView>(R.id.scene_cabinet)
        cabinet = scene
        if (savedInstanceState != null) {
            lastOpen = savedInstanceState.getBoolean("open")
            lastSkin = savedInstanceState.getInt("skin")
            choices = savedInstanceState.readZones("item")
            model.restore(savedInstanceState.getString("main"), savedInstanceState.readZones("source"))
        }
        scene.restore(lastOpen, lastSkin, choices)
        val main = view.findViewById<Button>(R.id.scene_main)
        val sources = view.findViewById<Button>(R.id.scene_sources)
        val outfit = view.findViewById<Button>(R.id.scene_outfit)
        val hint = view.findViewById<TextView>(R.id.scene_tip)
        WardrobeUi.styleButton(main, "text")
        WardrobeUi.buttonIcon(main, R.drawable.ic_scene, size = 21)
        main.textSize = 17f
        main.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        main.setPadding(dp(4), 0, dp(4), 0)
        WardrobeUi.styleButton(sources, "text")
        WardrobeUi.buttonIcon(sources, R.drawable.ic_scene_source, size = 18)
        sources.setPadding(dp(6), dp(4), dp(10), dp(4))
        WardrobeUi.styleButton(outfit, "text")
        WardrobeUi.buttonIcon(outfit, R.drawable.ic_scene_bow, size = 19)
        outfit.typeface = Typeface.DEFAULT_BOLD
        // Keep the 48dp touch target around the 32dp pink background.
        val fill = requireContext().getColor(R.color.wardrobe_header)
        val inset = dp(8)
        if (outfit is MaterialButton) {
            outfit.backgroundTintList = ColorStateList.valueOf(fill)
            outfit.cornerRadius = dp(16)
            outfit.insetTop = inset
            outfit.insetBottom = inset
        } else {
            outfit.background = InsetDrawable(GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(16).toFloat()
            }, 0, inset, 0, inset)
        }
        outfit.setPadding(dp(13), inset, dp(13), inset)
        main.setOnClickListener { lastPage?.let { showWardrobes(it, Zone.RAIL) } }
        sources.setOnClickListener { lastPage?.let(::showSources) }
        outfit.setOnClickListener { lastPage?.let(::showOutfit) }
        scene.onItem = { host.showItem(it) }
        scene.onBrowse = { zone -> lastPage?.let { showChoices(it, zone) } }
        scene.onSkin = { showSkins(scene) }
        scene.onSelection = {
            val count = scene.selections.size
            outfit.text = if (count == 0) getString(R.string.scene_outfit) else "试搭 · $count"
        }
        model.page.observe(viewLifecycleOwner) { page ->
            if (lastPage != null && lastPage !== page) dialog?.dismiss()
            lastPage = page
            val selected = page.wardrobes.firstOrNull { it.id == page.mainId }
            main.text = if (selected == null) "去建衣柜" else "${selected.name} ▾"
            main.contentDescription = if (selected == null) "去建衣柜" else "选择主衣柜，当前${selected.name}"
            sources.isEnabled = selected != null
            outfit.isEnabled = selected != null
            scene.bind(page)
            hint.text = when {
                selected == null -> "先到衣柜添加收藏，再来打开实景。"
                page.rows.values.all { it.isEmpty() } -> "这里还没有收藏，试试切换衣柜或选择来源。"
                else -> "左右滑动换款，点选鞋子和娃娃，打开「试搭」查看组合。"
            }
        }
    }

    private fun Bundle.readZones(prefix: String) = Zone.values().mapNotNull { zone ->
        getString(prefix + zone.name)?.let { zone to it }
    }.toMap()

    private fun remember() {
        cabinet?.let { lastOpen = it.open; lastSkin = it.skin; choices = it.selections }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        remember()
        outState.putBoolean("open", lastOpen)
        outState.putInt("skin", lastSkin)
        outState.putString("main", displayedWardrobeId)
        choices.forEach { (zone, id) -> outState.putString("item" + zone.name, id) }
        model.overrides.forEach { (zone, id) -> outState.putString("source" + zone.name, id) }
    }

    override fun onDestroyView() {
        remember()
        dialog?.dismiss(); dialog = null
        cabinet?.release(); cabinet = null
        super.onDestroyView()
    }

    private fun box(title: String, subtitle: String? = null): LinearLayout {
        dialog?.dismiss()
        return WardrobeUi.dialogContent(requireContext()).also { WardrobeUi.dialogTitle(it, title, subtitle) }
    }

    private fun showSkins(scene: WardrobeSceneView) {
        val panel = box("换肤")
        listOf("樱花粉", "薄荷绿", "胡桃木").forEachIndexed { index, name ->
            val row = WardrobeUi.selectionRow(requireContext(), name, "", (index + 1).toString(), index == scene.skin) {
                scene.useSkin(index)
                dialog?.dismiss()
            }
            panel.addView(row)
        }
        dialog = WardrobeUi.showDialog(requireContext(), panel)
    }

    private fun showWardrobes(page: Page, zone: Zone) {
        if (page.wardrobes.isEmpty()) { host.showWardrobes(); return }
        val main = zone == Zone.RAIL
        val title = if (main) "选择主衣柜" else "${zone.label()}的来源"
        val panel = box(title, if (main) "挂衣杆使用主衣柜，其他区域可单独选柜。" else "只展示所选衣柜里对应类型的收藏。")
        val selected = if (main) page.mainId else model.overrides[zone]
        if (!main) panel.addView(WardrobeUi.selectionRow(requireContext(), "跟随主衣柜", "", "随", selected == null) {
            dialog?.dismiss()
            model.selectSource(zone, null)
        })
        page.wardrobes.forEachIndexed { index, wardrobe ->
            panel.addView(WardrobeUi.selectionRow(requireContext(), wardrobe.name, wardrobe.category,
                (index + 1).toString(), selected == wardrobe.id) {
                dialog?.dismiss()
                if (main) model.selectMain(wardrobe.id) else model.selectSource(zone, wardrobe.id)
            })
        }
        dialog = WardrobeUi.showDialog(requireContext(), panel)
    }

    private fun sourceLabel(page: Page, zone: Zone): String {
        val name = page.wardrobes.firstOrNull { it.id == page.sources[zone] }?.name.orEmpty()
        return if (zone != Zone.RAIL && zone !in model.overrides) "跟随主柜 · $name" else name
    }

    private fun showSources(page: Page) {
        val panel = box("各层来源", "选柜只影响本次实景展示，不会移动收藏。")
        Zone.values().forEach { zone ->
            WardrobeUi.dialogButton(panel, "${zone.label()}　${sourceLabel(page, zone)}  ›") {
                showWardrobes(page, zone)
            }
        }
        dialog = WardrobeUi.showDialog(requireContext(), panel)
    }

    private fun showOutfit(page: Page) {
        val scene = cabinet ?: return
        val selected = scene.selections
        val panel = box("我的试搭", "点图片查看详情，点下方名称换一件。搭配仅在本次实景中保留。")
        val board = LinearLayout(requireContext())
        panel.addView(board, LinearLayout.LayoutParams(-1, dp(408)))
        fun column(weight: Float) = LinearLayout(board.context).also {
            it.orientation = LinearLayout.VERTICAL
            board.addView(it, LinearLayout.LayoutParams(0, -1, weight))
        }
        val main = column(0.6f)
        val small = column(0.4f)
        val pending = mutableMapOf<ImageView, String>()
        fun tile(parent: LinearLayout, zone: Zone, weight: Float) {
            val item = page.rows[zone]?.firstOrNull { it.id == selected[zone] }
            val card = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                WardrobeUi.surface(this, soft = item == null, radius = 14)
            }
            parent.addView(card, LinearLayout.LayoutParams(-1, 0, weight).apply {
                setMargins(dp(3), dp(3), dp(3), dp(3))
            })
            val photo = ImageView(card.context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(6), dp(6), dp(6), 0)
                isFocusable = true
            }
            card.addView(photo, LinearLayout.LayoutParams(-1, 0, 1f))
            if (item != null) {
                val bitmap = scene.preview(item.photo)
                if (bitmap != null) photo.setImageBitmap(bitmap)
                else {
                    photo.setImageResource(android.R.drawable.ic_menu_gallery)
                    item.photo?.let { pending[photo] = it }
                }
                photo.contentDescription = "查看${zone.label()}，${item.name}详情"
                photo.setOnClickListener { dialog?.dismiss(); host.showItem(item.id) }
            } else {
                photo.setImageResource(R.drawable.ic_add)
                photo.scaleType = ImageView.ScaleType.CENTER
                photo.contentDescription = "选择${zone.label()}"
                photo.setOnClickListener { showChoices(page, zone) }
            }
            card.addView(TextView(card.context).apply {
                gravity = Gravity.CENTER
                setTextColor(WardrobeUi.accent)
                textSize = 13f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(6), 0, dp(6), 0)
                text = getString(R.string.scene_pick, item?.name ?: zone.label())
                contentDescription = "选择${zone.label()}，${item?.name ?: "尚未选择"}"
                isFocusable = true
                setOnClickListener { showChoices(page, zone) }
            }, LinearLayout.LayoutParams(-1, dp(36)))
        }
        tile(main, Zone.RAIL, 0.69f)
        tile(main, Zone.SHOES, 0.31f)
        for (zone in listOf(Zone.HAIR, Zone.ACCESSORIES, Zone.SOCKS, Zone.DOLLS)) tile(small, zone, 1f)

        // The drawer contents and off-screen items may not be in the cabinet's visible cache.
        lateinit var previews: SceneImages
        previews = SceneImages(requireContext()) {
            pending.forEach { (view, name) -> previews.get(name)?.let(view::setImageBitmap) }
        }
        previews.request(pending.values.toList())
        WardrobeUi.dialogButton(panel, "返回实景", "primary") { dialog?.dismiss() }
        dialog = WardrobeUi.showDialog(requireContext(), panel).also { popup ->
            popup.setOnDismissListener { previews.close() }
        }
    }

    private fun bindPhoto(photo: ImageView, item: Piece) {
        images.loadThumbnail(item.photo, photo, dp(84))
        photo.background = null
        photo.scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun showChoices(page: Page, zone: Zone) {
        val panel = box("选择${zone.label()}", sourceLabel(page, zone))
        WardrobeUi.dialogButton(panel, "选择来源衣柜") { showWardrobes(page, zone) }
        val selected = cabinet?.selections?.get(zone)
        fun pick(id: String?) {
            cabinet?.choose(zone, id)
            showOutfit(page)
        }
        if (selected != null && zone != Zone.RAIL) {
            WardrobeUi.dialogButton(panel, "移出本次试搭") { pick(null) }
        }
        val items = page.rows[zone].orEmpty()
        if (items.isEmpty()) {
            panel.addView(TextView(requireContext()).apply {
                text = "这间衣柜暂无对应的收藏。"
                setTextColor(WardrobeUi.muted)
                setPadding(0, dp(12), 0, dp(8))
            })
            dialog = WardrobeUi.showDialog(requireContext(), panel)
            return
        }
        val list = ListView(requireContext())
        list.adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItemId(position: Int) = position.toLong()
            override fun getItem(position: Int) = items[position]
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView ?: LinearLayout(parent.context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    addView(ImageView(context).apply { id = android.R.id.icon },
                        LinearLayout.LayoutParams(dp(52), dp(58)))
                    addView(TextView(context).apply {
                        id = android.R.id.text1
                        textSize = 14f
                        setPadding(dp(10), 0, 0, 0)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                val item = getItem(position)
                val chosen = item.id == selected
                row.setBackgroundColor(if (chosen) 0xFFFFF0F4.toInt() else 0)
                bindPhoto(row.findViewById(android.R.id.icon), item)
                row.findViewById<TextView>(android.R.id.text1).apply {
                    setTextColor(if (chosen) WardrobeUi.accent else WardrobeUi.ink)
                    text = getString(R.string.scene_piece, if (chosen) "✓ " else "", item.name, item.detail, item.price)
                }
                return row
            }
        }
        list.setOnItemClickListener { _, _, position, _ -> pick(items[position].id) }
        list.setRecyclerListener { images.clear(it.findViewById(android.R.id.icon)) }
        panel.addView(list, LinearLayout.LayoutParams(-1, -2, 1f))
        dialog = WardrobeUi.showDialog(requireContext(), panel, scrollable = false).also { popup ->
            popup.setOnDismissListener {
                for (i in 0 until list.childCount) images.clear(list.getChildAt(i).findViewById(android.R.id.icon))
                list.adapter = null
            }
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
