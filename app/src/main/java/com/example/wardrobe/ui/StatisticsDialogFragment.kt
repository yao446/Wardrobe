package com.example.wardrobe.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.DialogFragment
import com.example.wardrobe.MainActivity
import com.example.wardrobe.R
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.viewmodel.StatisticsViewModel
import com.example.wardrobe.domain.PlanDate
import com.example.wardrobe.domain.StatisticsAmount
import com.example.wardrobe.domain.StatisticsSummary
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class StatisticsDialogFragment : DialogFragment() {
    private val host get() = requireActivity() as MainActivity
    private val model by lazy { ViewModelProvider(this)[StatisticsViewModel::class.java] }
    private var content: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var visibilityButton: Button? = null

    override fun onCreateDialog(savedInstanceState: Bundle?) = Dialog(requireContext(), theme).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND)
        }
        val header = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(58)
            setPadding(dp(14), dp(4), dp(10), dp(4))
            setBackgroundColor(Color.WHITE)
        }
        header.addView(ImageView(requireContext()).apply {
            setImageResource(R.drawable.ic_stats)
            imageTintList = android.content.res.ColorStateList.valueOf(PINK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(7) })
        header.addView(text("统计", 17f, INK, true), LinearLayout.LayoutParams(0, -2, 1f))
        visibilityButton = Button(requireContext()).apply {
            isAllCaps = false
            minWidth = 0; minimumWidth = 0
            minHeight = dp(48); minimumHeight = dp(48)
            textSize = 12f; setTextColor(WardrobeUi.accent)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = ColorDrawable(Color.TRANSPARENT)
            isEnabled = false
            setOnClickListener { model.toggleAmounts() }
        }
        header.addView(visibilityButton, LinearLayout.LayoutParams(-2, -2))
        header.addView(ImageButton(requireContext()).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = android.content.res.ColorStateList.valueOf(WardrobeUi.accent)
            background = shape(SOFT, 14)
            setPadding(dp(15), dp(15), dp(15), dp(15))
            contentDescription = "关闭统计"
            setOnClickListener { if (!parentFragmentManager.isStateSaved) dismiss() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        root.addView(View(requireContext()).apply { setBackgroundColor(BORDER) }, LinearLayout.LayoutParams(-1, dp(1)))
        val body = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        val scroller = ScrollView(requireContext()).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(body, ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        content = body; scroll = scroller
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        var restoredScroll = savedInstanceState?.getInt(KEY_SCROLL)
        model.page.observe(viewLifecycleOwner) { page ->
            if (page.source !== model.updates.value) return@observe
            renderPage(page, restoredScroll ?: scroll?.scrollY ?: 0)
            restoredScroll = null
        }
        model.result.observe(viewLifecycleOwner) { event ->
            event.take()?.onSuccess { parentFragmentManager.setFragmentResult(RESULT_PREFERENCES, Bundle()) }
                ?.onFailure { host.toast("金额显示设置未保存：" + (it.message ?: "请重试")) }
        }
        ViewCompat.requestApplyInsets(view)
    }

    @Suppress("DEPRECATION")
    override fun onStart() {
        super.onStart()
        dialog?.window?.let { window ->
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setBackgroundDrawable(ColorDrawable(BACKGROUND))
            window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_SCROLL, scroll?.scrollY ?: 0)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        content = null; scroll = null; visibilityButton = null
        super.onDestroyView()
    }

    private fun renderPage(page: StatisticsViewModel.Page, position: Int) {
        val parent = content ?: return
        if (!isAdded) return
        val hidden = page.source.hideAmounts
        visibilityButton?.isEnabled = true
        visibilityButton?.text = if (hidden) "显示金额" else "隐藏金额"
        parent.removeAllViews()
        showOverview(parent, page.summary, hidden)
        showRanking(parent, "类型排行", page.types, hidden)
        showRanking(parent, "衣柜排行", page.wardrobes, hidden)
        showTop(parent, page.top, hidden)
        val scroller = scroll ?: return
        scroller.post { if (scroll === scroller) scroller.scrollTo(0, position) }
    }

    private fun showOverview(parent: LinearLayout, summary: StatisticsSummary, hidden: Boolean) {
        val card = card(parent)
        val metrics = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        card.addView(metrics, LinearLayout.LayoutParams(-1, -2))
        metric(metrics, "总花费", money(summary.total, hidden), GOLD,
            listOf("${summary.itemCount} 件", unknown(summary.total)))
        metric(metrics, "已拥有", "${summary.ownedCount} 件", GREEN,
            listOf("总价 " + money(summary.owned, hidden), unknown(summary.owned)))
        metric(metrics, "待补尾款", money(summary.pending, hidden), CORAL,
            listOf("${summary.pendingCount} 笔", if (summary.pendingCount == 0) "暂无待补计划"
                else "最近 " + dateLabel(summary.pendingDue), unknown(summary.pending)))
    }

    private fun metric(parent: LinearLayout, title: String, value: String, color: Int, details: List<String>) {
        val column = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(3), dp(5), dp(3), dp(5))
        }
        column.addView(text(title, 11f, MUTED).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
        column.addView(text(value, 18f, color, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
        }, LinearLayout.LayoutParams(-1, -2))
        details.filter { it.isNotBlank() }.forEach { detail ->
            column.addView(text(detail, 11f, MUTED).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
        }
        parent.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun showRanking(parent: LinearLayout, title: String, rows: List<StatisticsViewModel.Ranking>, hidden: Boolean) {
        val card = card(parent)
        heading(card, title, "按花费")
        if (rows.isEmpty()) { empty(card, "还没有收藏记录"); return }
        val stacked = resources.configuration.fontScale > 1.3f
        rows.forEachIndexed { index, (entry, proportion) ->
            val amount = money(entry.amount, hidden)
            val remaining = unknown(entry.amount)
            val row = LinearLayout(requireContext()).apply {
                orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
                contentDescription = listOf(entry.label, "${entry.count} 件", amount, remaining)
                    .filter { it.isNotBlank() }.joinToString("，")
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }
            val label = text("${entry.label} ${entry.count}", 12f, INK).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val price = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(text(amount, 12f, MUTED).apply { gravity = Gravity.END })
                if (remaining.isNotBlank()) addView(text(remaining, 11f, MUTED).apply { gravity = Gravity.END })
            }
            val progress = if (hidden) 0 else proportion
            val bar = RankBar(requireContext(), COLORS[index % COLORS.size], progress).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            if (stacked) {
                row.addView(label, LinearLayout.LayoutParams(-1, -2))
                row.addView(price, LinearLayout.LayoutParams(-1, -2))
                row.addView(bar, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(5) })
            } else {
                row.addView(label, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                row.addView(bar, LinearLayout.LayoutParams(0, dp(8), 1.1f).apply { marginEnd = dp(9) })
                row.addView(price, LinearLayout.LayoutParams(0, -2, 0.9f))
            }
            card.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun showTop(parent: LinearLayout, top: List<StatisticsViewModel.TopItem>, hidden: Boolean) {
        val card = card(parent)
        heading(card, "单价排行", "Top 5")
        if (top.isEmpty()) { empty(card, "填写商品价格后，这里会显示单价最高的 5 件收藏"); return }
        top.forEachIndexed { index, item ->
            val amount = if (hidden) "••••" else item.price
            val wardrobe = item.wardrobe
            val row = LinearLayout(requireContext()).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, dp(7))
                contentDescription = "第 ${index + 1} 名，${item.name}，$wardrobe，$amount"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }
            row.addView(text((index + 1).toString(), 11f, if (index == 0) Color.WHITE else PINK, true).apply {
                gravity = Gravity.CENTER
                background = shape(if (index == 0) GOLD else SOFT, 6)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
            val label = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(text(item.name.ifBlank { "未命名收藏" }, 12f, INK).apply {
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                })
                if (wardrobe.isNotBlank()) addView(text(wardrobe, 11f, MUTED).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
            }
            row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(text(amount, 12f, GOLD, true).apply {
                gravity = Gravity.END; maxWidth = dp(110)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            card.addView(row, LinearLayout.LayoutParams(-1, -2))
            if (index != top.lastIndex) card.addView(View(requireContext()).apply {
                setBackgroundColor(BORDER)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-1, dp(1)))
        }
    }

    private fun card(parent: LinearLayout): LinearLayout = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = shape(Color.WHITE, 16, BORDER)
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    }

    private fun heading(parent: LinearLayout, title: String, detail: String) {
        val row = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(text(title, 12f, INK, true), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text(detail, 11f, MUTED), LinearLayout.LayoutParams(-2, -2))
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun empty(parent: LinearLayout, value: String) {
        parent.addView(text(value, 12f, MUTED).apply { setPadding(0, dp(8), 0, dp(6)) },
            LinearLayout.LayoutParams(-1, -2))
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(requireContext()).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun shape(fill: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (border != null) setStroke(dp(1), border)
    }

    private fun money(amount: StatisticsAmount, hidden: Boolean): String = when {
        hidden -> "••••"
        amount.unknownCount > 0 && amount.knownCents.signum() == 0 -> "待填写"
        else -> "¥" + BigDecimal(amount.knownCents, 2).toPlainString()
    }

    private fun unknown(amount: StatisticsAmount): String =
        if (amount.unknownCount > 0) "${amount.unknownCount} 项待填写" else ""

    private fun dateLabel(due: PlanDate?): String {
        if (due == null) return "待定"
        if (due.day == null) return due.month.toString()
        val pattern = if (due.month.year == LocalDate.now().year) "MM-dd" else "uuuu-MM-dd"
        val date = due.day.format(DateTimeFormatter.ofPattern(pattern, Locale.CHINA))
        return date + (due.time?.format(DateTimeFormatter.ofPattern(" HH:mm", Locale.CHINA)) ?: "")
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private class RankBar(context: Context, color: Int, private val progress: Int) : View(context) {
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = SOFT }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val radius = height / 2f
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, track)
            if (progress > 0) canvas.drawRoundRect(0f, 0f, width * (progress / 1000f), height.toFloat(), radius, radius, fill)
        }
    }

    companion object {
        const val RESULT_PREFERENCES = "statistics_preferences"
        const val TAG = "statistics"
        private const val KEY_SCROLL = "statistics_scroll"
        private val BACKGROUND = Color.parseColor("#FFF9FC")
        private val BORDER = WardrobeUi.border
        private val SOFT = WardrobeUi.soft
        private val INK = Color.parseColor("#65505B")
        private val MUTED = Color.parseColor("#B28F9F")
        private val PINK = WardrobeUi.highlight
        private val GOLD = Color.parseColor("#F49B22")
        private val GREEN = Color.parseColor("#79BC80")
        private val CORAL = Color.parseColor("#F47986")
        private val COLORS = intArrayOf(PINK, Color.parseColor("#B990DB"), Color.parseColor("#F7B55C"), Color.parseColor("#8FC7EB"))
    }
}
