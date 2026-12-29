package com.example.wardrobe.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import com.example.wardrobe.R
import com.example.wardrobe.data.ImageStore
import com.example.wardrobe.viewmodel.CardLabel
import com.example.wardrobe.viewmodel.WardrobePage
import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.domain.PurchaseGroups
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem

class WardrobeCardAdapter(
    private val rows: List<Wardrobe>,
    private val items: List<WardrobeItem>,
    private val imageStore: ImageStore,
    private val onMenu: (Wardrobe) -> Unit
) : BaseAdapter() {
    override fun getCount() = rows.size
    override fun getItem(position: Int) = rows[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_wardrobe, parent, false)
        val row = getItem(position)
        val contents = items.filter { it.wardrobeId == row.id }
        view.findViewById<TextView>(R.id.wardrobe_name).text = row.name
        view.findViewById<TextView>(R.id.wardrobe_count).text = "${contents.size} 条收藏 · ${contents.count { PurchaseGroups.effectiveStatus(it) == "已拥有" }} 条已拥有"
        imageStore.loadThumbnail(row.cover ?: contents.firstOrNull { it.photos.isNotEmpty() }?.photos?.firstOrNull(), view.findViewById<ImageView>(R.id.wardrobe_cover), (144 * view.resources.displayMetrics.density).toInt())
        view.findViewById<View>(R.id.wardrobe_menu).apply {
            contentDescription = "管理${row.name}"
            setOnClickListener { onMenu(row) }
        }
        view.contentDescription = "${row.name}，${contents.size}条收藏"
        return view
    }
}

class CollectionCardAdapter(
    private var rows: List<WardrobeItem>,
    private var hideAmounts: Boolean,
    private val imageStore: ImageStore,
    private var wardrobeNames: Map<String, String> = emptyMap()
) : BaseAdapter() {
    private var labels: List<CardLabel> = emptyList()

    internal fun recycle(card: View) {
        imageStore.clear(card.findViewById(R.id.item_photo))
    }

    fun update(page: WardrobePage) {
        rows = page.rows
        hideAmounts = page.hideAmounts
        wardrobeNames = page.wardrobeNames
        labels = page.labels
        notifyDataSetChanged()
    }

    override fun getCount() = rows.size
    override fun getItem(position: Int) = rows[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_collection, parent, false)
        val row = getItem(position)
        val photo = view.findViewById<ImageView>(R.id.item_photo)
        val edge = maxOf(photo.layoutParams.height, (parent as? android.widget.GridView)?.columnWidth ?: 0)
        imageStore.loadThumbnail(row.photos.firstOrNull(), photo, edge)
        view.findViewById<TextView>(R.id.item_name).text = row.name
        val label = labels.getOrNull(position)
        val price = label?.price ?: if (hideAmounts) "金额已隐藏"
            else PaymentCalculator.goodsPrice(row)?.let { PaymentCalculator.format(it) } ?: "价格未记录"
        view.findViewById<TextView>(R.id.item_price).text = price
        val status = label?.status ?: PurchaseGroups.effectiveStatus(row)
        view.findViewById<TextView>(R.id.item_status).apply {
            text = status
            WardrobeUi.status(this)
            val density = resources.displayMetrics.density
            fun dp(value: Int) = (value * density + 0.5f).toInt()
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        view.contentDescription = listOfNotNull(row.name, status, price, row.category,
            wardrobeNames[row.wardrobeId]).joinToString("，")
        return view
    }
}

class WardrobeSidebarAdapter(
    private var rows: List<Wardrobe>, private var selectedId: String?
) : BaseAdapter() {
    fun update(wardrobes: List<Wardrobe>, id: String?) {
        rows = wardrobes
        selectedId = id
        notifyDataSetChanged()
    }

    override fun getCount() = rows.size
    override fun getItem(position: Int) = rows[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = (convertView ?: LayoutInflater.from(parent.context)
            .inflate(R.layout.item_wardrobe_sidebar, parent, false)) as TextView
        val row = rows[position]
        view.text = row.name
        view.contentDescription = row.name + if (row.id == selectedId) "，已选中" else ""
        view.setTextColor(if (row.id == selectedId) WardrobeUi.accent else WardrobeUi.ink)
        view.setTypeface(null, if (row.id == selectedId) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        if (row.id == selectedId) WardrobeUi.surface(view, radius = 16)
        else view.background = null
        return view
    }
}
