package com.example.wardrobe.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.RadioButton
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.example.wardrobe.R
import com.google.android.material.button.MaterialButton

/** Shared presentation only; storage, navigation and validation remain with the screens. */
object WardrobeUi {
    val ink = Color.parseColor("#49323F")
    val muted = Color.parseColor("#8E7984")
    val accent = Color.parseColor("#AD4F70")
    val soft = Color.parseColor("#FFF0F4")
    val border = Color.parseColor("#F1DDE5")
    val highlight = Color.parseColor("#FF6EAA")
    val danger = Color.parseColor("#AB465C")
    val selectionPink = accent
    val selectionMuted = muted
    val selectionSoft = soft
    val selectionBorder = border
    private val buttonPink = accent
    private val buttonBorder = border
    private fun dp(view: View, value: Int) = (value * view.resources.displayMetrics.density + 0.5f).toInt()
    private fun shape(view: View, fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(view, radius).toFloat()
        if (stroke != null) setStroke(dp(view, 1), stroke)
    }
    fun surface(view: View, soft: Boolean = false, radius: Int = 20) {
        view.background = shape(view, if (soft) this.soft else Color.WHITE, radius, border)
    }

    fun dialogContent(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(this, 20), dp(this, 20), dp(this, 20), dp(this, 16))
    }

    fun dialogTitle(parent: LinearLayout, title: String, subtitle: String? = null, centered: Boolean = false) {
        parent.addView(TextView(parent.context).apply {
            text = title; textSize = 18f; styleText(this, true)
            gravity = if (centered) Gravity.CENTER else Gravity.START
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(parent, if (subtitle == null) 14 else 4) })
        subtitle?.let { value ->
            parent.addView(TextView(parent.context).apply {
                text = value; textSize = 12f; styleText(this)
                gravity = if (centered) Gravity.CENTER else Gravity.START
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(parent, 14) })
        }
    }

    fun styleDialogButton(button: Button, role: String = "secondary") {
        styleButton(button, role)
        val quiet = role == "text" || role == "danger"
        val filled = role == "primary" || role == "destructive"
        val height = if (quiet) 36 else 40
        button.minHeight = dp(button, height); button.minimumHeight = dp(button, height)
        button.setPadding(dp(button, 14), dp(button, 6), dp(button, 14), dp(button, 6))
        if (button is MaterialButton) {
            button.cornerRadius = dp(button, 14)
            button.insetTop = 0; button.insetBottom = 0
        }
        button.backgroundTintList = null
        button.background = when (role) {
            "primary" -> button.context.getDrawable(R.drawable.bg_dialog_primary_button)
            "destructive" -> button.context.getDrawable(R.drawable.bg_dialog_danger_button)
            else -> shape(button, if (quiet) Color.TRANSPARENT else Color.WHITE, 14, if (quiet) null else border)
        }
        button.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        button.elevation = if (filled) dp(button, 2).toFloat() else 0f
        button.translationZ = 0f
        button.stateListAnimator = null
    }

    fun dialogButton(parent: LinearLayout, label: String, role: String = "secondary", onClick: () -> Unit): Button =
        Button(parent.context).apply {
            text = label; styleDialogButton(this, role)
            setOnClickListener { onClick() }
            val previous = parent.getChildAt(parent.childCount - 1)
            val gap = if (parent.orientation == LinearLayout.HORIZONTAL || previous == null) 0 else if (previous is Button) 8 else 12
            parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(parent, gap) })
        }

    fun warningBadge(parent: LinearLayout) {
        parent.addView(TextView(parent.context).apply {
            text = "!"; textSize = 24f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setTextColor(danger)
            background = shape(this, soft, 24)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(parent, 44), dp(parent, 44)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(parent, 16)
        })
    }

    fun selectionRow(context: Context, title: String, subtitle: String, badge: String,
                     selected: Boolean, onClick: () -> Unit): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(this, 56)
            setPadding(dp(this, 12), dp(this, 8), dp(this, 12), dp(this, 8))
            background = shape(this, if (selected) soft else Color.WHITE, 12)
            isSelected = selected; isFocusable = true
            contentDescription = title + (if (subtitle.isBlank()) "" else "，" + subtitle) +
                (if (selected) "，已选中" else "，未选中")
            setOnClickListener { onClick() }
        }
        row.addView(TextView(context).apply {
            text = badge; textSize = 11f; gravity = Gravity.CENTER
            setTextColor(accent); background = shape(this, soft, 8)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(row, 26), dp(row, 26)).apply { marginEnd = dp(row, 10) })
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        labels.addView(TextView(context).apply {
            text = title; textSize = 14f; setTextColor(if (selected) accent else ink)
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }, LinearLayout.LayoutParams(-1, -2))
        if (subtitle.isNotBlank()) labels.addView(TextView(context).apply {
            text = subtitle; textSize = 11f; setTextColor(muted)
            setLineSpacing(dp(this, 2).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(row, 2) })
        row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(RadioButton(context).apply {
            isChecked = selected; isClickable = false; isFocusable = false
            buttonTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent, border))
            background = null
            setPadding(0, 0, 0, 0); minWidth = 0; minimumWidth = 0
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(row, 32), dp(row, 40)).apply { marginStart = dp(row, 8) })
        return row
    }

    fun showDialog(context: Context, content: View, scrollable: Boolean = true): AlertDialog {
        val body = if (scrollable) object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = (resources.displayMetrics.heightPixels - dp(this, 64)).coerceAtLeast(dp(this, 160))
                val parentLimit = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) available
                    else MeasureSpec.getSize(heightMeasureSpec)
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(minOf(available, parentLimit), MeasureSpec.AT_MOST))
            }
        }.apply { isFillViewport = false; addView(content); isVerticalScrollBarEnabled = false } else content
        val dialog = MaterialAlertDialogBuilder(context).setView(body)
            .setBackground(shape(content, Color.WHITE, 24))
            .setBackgroundInsetStart(0).setBackgroundInsetEnd(0)
            .setBackgroundInsetTop(0).setBackgroundInsetBottom(0).create()
        dialog.show()
        dialog.window?.apply {
            setLayout((context.resources.displayMetrics.widthPixels - dp(content, 32)).coerceAtMost(dp(content, 420)),
                ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setDimAmount(0.32f)
        }
        return dialog
    }

    fun styleText(view: TextView, heading: Boolean = false) {
        view.setTextColor(if (heading) ink else muted)
        view.setTypeface(Typeface.create("sans-serif", if (heading) Typeface.BOLD else Typeface.NORMAL))
        view.setLineSpacing(dp(view, 3).toFloat(), 1f)
    }
    fun styleButton(button: Button, role: String = "secondary") {
        val primary = role == "primary" || role == "destructive"
        val quiet = role == "text" || role == "danger"
        val color = if (role == "danger") danger else if (primary) Color.WHITE else accent
        val fill = if (role == "destructive") danger else if (primary) buttonPink else if (quiet) Color.TRANSPARENT else Color.WHITE
        button.isAllCaps = false
        button.textSize = 14f
        button.minHeight = dp(button, 48)
        button.minimumHeight = dp(button, 48)
        button.minWidth = 0; button.minimumWidth = 0
        button.setPadding(dp(button, 14), dp(button, 8), dp(button, 14), dp(button, 8))
        button.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        button.setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(muted, color)))
        if (button is MaterialButton) {
            button.backgroundTintList = ColorStateList.valueOf(fill)
            button.cornerRadius = dp(button, 24)
            button.strokeWidth = if (quiet || primary) 0 else dp(button, 1)
            button.strokeColor = ColorStateList.valueOf(buttonBorder)
            button.rippleColor = ColorStateList.valueOf(Color.TRANSPARENT)
            button.iconSize = dp(button, 18); button.iconPadding = dp(button, 6)
            button.iconTint = button.textColors
            button.insetTop = 0; button.insetBottom = 0
        } else {
            button.backgroundTintList = null
            button.background = shape(button, fill, 24, if (quiet || primary) null else buttonBorder)
        }
        button.elevation = 0f
        button.stateListAnimator = null
    }
    fun styleSelection(button: Button) {
        styleButton(button, "secondary")
        val states = arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf())
        button.setTextColor(ColorStateList(states, intArrayOf(Color.WHITE, ink)))
        if (button is MaterialButton) {
            button.backgroundTintList = ColorStateList(states, intArrayOf(accent, Color.WHITE))
            button.strokeColor = ColorStateList.valueOf(border)
            button.iconTint = button.textColors
        } else {
            button.backgroundTintList = null
            button.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected), shape(button, accent, 24, border))
                addState(intArrayOf(), shape(button, Color.WHITE, 24, border))
            }
            button.compoundDrawableTintList = button.textColors
        }
    }

    fun buttonIcon(button: Button, resource: Int, atEnd: Boolean = false, size: Int = 18) {
        if (button is MaterialButton) {
            button.setIconResource(resource)
            button.iconSize = dp(button, size); button.iconPadding = dp(button, 6)
            button.iconGravity = if (atEnd) MaterialButton.ICON_GRAVITY_TEXT_END else MaterialButton.ICON_GRAVITY_TEXT_START
            button.iconTint = button.textColors
        } else {
            val icon = button.context.getDrawable(resource)?.mutate()?.apply {
                setBounds(0, 0, dp(button, size), dp(button, size))
            }
            val current = button.compoundDrawablesRelative
            button.setCompoundDrawablesRelative(if (atEnd) current[0] else icon, current[1],
                if (atEnd) icon else current[2], current[3])
            button.compoundDrawableTintList = button.textColors
            button.compoundDrawablePadding = dp(button, 6)
        }
    }

    fun styleInput(input: EditText) {
        input.backgroundTintList = null
        input.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(input, Color.WHITE, 14, border))
            addState(intArrayOf(), shape(input, Color.parseColor("#FFFBFC"), 14, border))
        }
        input.minHeight = dp(input, 52)
        input.setPadding(dp(input, 14), dp(input, 12), dp(input, 14), dp(input, 12))
        input.setTextColor(ink); input.setHintTextColor(muted); input.textSize = 15f
    }
    fun header(parent: LinearLayout, title: String, subtitle: String? = null, onBack: (() -> Unit)? = null) {
        val row = LinearLayout(parent.context).apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
        parent.addView(row, LinearLayout.LayoutParams(-1, dp(parent, 56)))
        if (onBack != null) {
            row.addView(ImageButton(parent.context).apply {
                setImageResource(R.drawable.ic_back); contentDescription = "返回"
                imageTintList = ColorStateList.valueOf(accent)
                background = shape(this, soft, 24)
                setPadding(dp(this, 13), dp(this, 13), dp(this, 13), dp(this, 13))
                setOnClickListener { onBack() }
            }, LinearLayout.LayoutParams(dp(parent, 48), dp(parent, 48)))
        }
        row.addView(TextView(parent.context).apply {
            text = title; textSize = if (onBack == null) 28f else 18f
            styleText(this, true); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = if (onBack == null) Gravity.START else Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (onBack != null) row.addView(View(parent.context), LinearLayout.LayoutParams(dp(parent, 48), 1))
        if (subtitle != null) parent.addView(TextView(parent.context).apply {
            text = subtitle; textSize = 13f; styleText(this); setPadding(0, dp(this, 4), 0, dp(this, 12))
        })
    }
    fun filter(button: Button, selected: Boolean) {
        styleSelection(button)
        button.isSelected = selected
        button.textSize = 12f
        val arrow = android.graphics.drawable.RotateDrawable().apply {
            drawable = button.context.getDrawable(R.drawable.ic_back)
            fromDegrees = -90f; toDegrees = -90f
            setBounds(0, 0, dp(button, 14), dp(button, 14))
        }
        button.setCompoundDrawablesRelative(null, null, arrow, null)
        button.compoundDrawableTintList = button.textColors
        button.compoundDrawablePadding = dp(button, 6)
        if (button is MaterialButton) {
            button.cornerRadius = dp(button, 24)
            button.insetTop = dp(button, 6); button.insetBottom = dp(button, 6)
        }
    }
    fun styleNavigation(navigation: View) {
        (navigation as? com.google.android.material.bottomnavigation.BottomNavigationView)?.itemRippleColor =
            ColorStateList.valueOf(Color.TRANSPARENT)
        val create = navigation.findViewById<View>(R.id.nav_new) ?: return
        val icon = create.findViewById<android.widget.ImageView>(
            com.google.android.material.R.id.navigation_bar_item_icon_view) ?: return
        icon.background = shape(icon, accent, 22)
        icon.imageTintList = ColorStateList.valueOf(Color.WHITE)
        icon.setPadding(dp(icon, 9), dp(icon, 9), dp(icon, 9), dp(icon, 9))
        icon.layoutParams = icon.layoutParams.apply { width = dp(icon, 40); height = dp(icon, 40) }
    }
    fun status(label: TextView) {
        label.background = shape(label, soft, 10)
        label.setTextColor(accent)
        label.setPadding(dp(label, 9), dp(label, 4), dp(label, 9), dp(label, 4))
    }
}
