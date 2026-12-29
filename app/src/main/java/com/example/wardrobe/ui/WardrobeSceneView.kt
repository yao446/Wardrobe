package com.example.wardrobe.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.util.AttributeSet
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.withSave
import com.example.wardrobe.R
import com.example.wardrobe.domain.SceneRules
import com.example.wardrobe.domain.SceneRules.Piece
import com.example.wardrobe.domain.SceneRules.Zone
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

// All artwork and hit regions use the same 360 x 560 cabinet coordinates.
internal class WardrobeSceneView(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    var onItem: (String) -> Unit = {}
    var onBrowse: (Zone) -> Unit = {}
    var onSkin: () -> Unit = {}
    var onSelection: () -> Unit = {}
    var open = false
        private set
    var skin = 0
        private set
    private var art = SceneArt(skin)
    private var rows: Map<Zone, List<Piece>> = emptyMap()
    private val picked = mutableMapOf<Zone, String>()
    val selections get() = picked.toMap()
    private val offset = FloatArray(Zone.values().size)
    private val ink = WardrobeUi.ink
    private val pink = WardrobeUi.accent
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val target = RectF()
    private var unit = 1f
    private var progress = 0f
    private var doorMotion: ValueAnimator? = null
    private var slide: ValueAnimator? = null
    private var swing = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var origin = 0f
    private var dragging = false
    private var motionZone: Zone? = null
    private var velocity: VelocityTracker? = null

    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()

    private fun layer(painter: (Canvas) -> Unit) = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            canvas.withSave {
                canvas.scale(unit, unit)
                painter(canvas)
            }
        }
    }.also { addView(it, LayoutParams(-1, -1)) }

    private val interior = layer { art.interior(it) }
    private val content = layer { drawContents(it) }
    private val leftDoor = layer { art.door(it, true) }
    private val rightDoor = layer { art.door(it, false) }
    private val doorTransform = FloatArray(9)
    private val handlePoints = FloatArray(4)
    private val handles = layer { canvas ->
        val inset = 11f * unit
        drawHandle(canvas, leftDoor, leftDoor.width - inset)
        drawHandle(canvas, rightDoor, inset)
    }
    private val images = SceneImages(context) { content.invalidate() }

    private fun control(label: Int, side: Int, action: () -> Unit): TextView {
        val control = TextView(context).apply {
            setText(label); gravity = Gravity.CENTER; setTextColor(0xFF825D36.toInt())
            textSize = 13f; typeface = Typeface.DEFAULT_BOLD; isFocusable = true
            setPadding(dp(13), 0, dp(13), 0); minimumWidth = dp(66)
            background = InsetDrawable(GradientDrawable().apply {
                setColor(0xF7FFF9F1.toInt()); cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFFD6B888.toInt())
            }, 0, dp(10), 0, dp(10))
            setOnClickListener { action() }
        }
        addView(control, LayoutParams(-2, dp(48), Gravity.TOP or side).apply {
            leftMargin = dp(14); rightMargin = dp(14); topMargin = dp(3)
        })
        return control
    }
    private val toggle = control(R.string.scene_open, Gravity.START) { toggleDoors() }

    init {
        control(R.string.scene_skin, Gravity.END) { onSkin() }
        isClickable = true
        isFocusable = true
        contentDescription = "双开门衣柜，点击开门"
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat())
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = minOf(MeasureSpec.getSize(widthMeasureSpec), dp(480))
        val h = (w * 560f / 360f).roundToInt()
        unit = w / 360f
        super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        leftDoor.measure(MeasureSpec.makeMeasureSpec(w / 2, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        rightDoor.measure(MeasureSpec.makeMeasureSpec(w - w / 2, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        leftDoor.layout(0, 0, width / 2, height)
        rightDoor.layout(width / 2, 0, width, height)
        leftDoor.pivotX = 0f; rightDoor.pivotX = rightDoor.width.toFloat()
        leftDoor.pivotY = height / 2f; rightDoor.pivotY = height / 2f
        // View normalizes camera distance by densityDpi. Keep the same perspective across screens.
        val distance = width * 6f * resources.displayMetrics.density
        leftDoor.cameraDistance = distance; rightDoor.cameraDistance = distance
        alignDoors()
    }

    fun restore(isOpen: Boolean, theme: Int, choices: Map<Zone, String>) {
        useSkin(theme)
        picked.putAll(choices)
        open = isOpen
        setDoorProgress(if (open) 1f else 0f)
        updateDoorLabel()
    }

    fun useSkin(index: Int) {
        if (skin == index) return
        skin = index
        art = SceneArt(skin)
        interior.invalidate(); leftDoor.invalidate(); rightDoor.invalidate(); handles.invalidate(); content.invalidate()
    }

    private fun setDoorProgress(value: Float) {
        progress = value
        leftDoor.rotationY = -86f * value
        rightDoor.rotationY = 86f * value
        alignDoors()
        content.alpha = (value * 2.5f).coerceAtMost(1f)
    }

    private fun alignDoors() {
        // The left hinge is at x=0. Remove the existing scale from the perspective term,
        // then cancel the magnification at the free edges so neither leaf crosses the seam.
        leftDoor.matrix.getValues(doorTransform)
        val depth = abs(doorTransform[Matrix.MPERSP_0]) / leftDoor.scaleX
        val scale = 1f / (1f + depth * maxOf(leftDoor.width, rightDoor.width))
        leftDoor.scaleX = scale
        rightDoor.scaleX = scale
        handles.invalidate()
    }

    private fun drawHandle(canvas: Canvas, door: View, x: Float) {
        if (door.height == 0 || unit == 0f) return
        // Project the mounting line, keeping the round grip's width even when viewed edge-on.
        val points = handlePoints
        points[0] = x; points[1] = 0f
        points[2] = x; points[3] = door.height.toFloat()
        door.matrix.mapPoints(points)
        canvas.withSave {
            translate((door.left + points[0]) / unit, (door.top + points[1]) / unit)
            scale(1f, (points[3] - points[1]) / door.height)
            art.handle(canvas)
        }
    }

    private fun updateDoorLabel() {
        toggle.setText(if (open) R.string.scene_close else R.string.scene_open)
        contentDescription = if (open) "实景衣柜，可左右滑动选择商品，点击查看" else "双开门衣柜，点击开门"
    }

    private fun toggleDoors() {
        doorMotion?.cancel()
        open = !open
        updateDoorLabel()
        if (open) requestImages()
        val end = if (open) 1f else 0f
        doorMotion = ValueAnimator.ofFloat(progress, end).apply {
            duration = (640 * abs(end - progress)).toLong()
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { setDoorProgress(it.animatedValue as Float) }
            start()
        }
    }

    fun bind(page: SceneRules.Page) {
        stopMotion()
        rows = page.rows
        Zone.values().forEach { zone ->
            val list = values(zone)
            var i = list.indexOfFirst { it.id == picked[zone] }
            if (i < 0) {
                picked.remove(zone)
                if (zone == Zone.RAIL && list.isNotEmpty()) {
                    i = minOf(2, list.size / 2)
                    picked[zone] = list[i].id
                }
            }
            offset[zone.ordinal] = if (zone == Zone.RAIL) i.coerceAtLeast(0).toFloat()
                else (i - 1).coerceIn(0, (list.size - 3).coerceAtLeast(0)).toFloat()
        }
        if (open) requestImages()
        content.invalidate()
        onSelection()
    }

    private fun values(zone: Zone) = rows[zone].orEmpty()

    fun choose(zone: Zone, id: String?) {
        stopMotion()
        val index = values(zone).indexOfFirst { it.id == id }
        if (index >= 0) {
            picked[zone] = values(zone)[index].id
            offset[zone.ordinal] = if (zone == Zone.RAIL) index.toFloat()
                else (index - 1).coerceIn(0, last(zone)).toFloat()
        } else if (zone != Zone.RAIL) picked.remove(zone)
        if (open) requestImages()
        content.invalidate()
        onSelection()
    }

    fun preview(name: String?) = images.get(name)

    private fun requestImages() {
        val names = mutableListOf<String>()
        val center = offset[Zone.RAIL.ordinal].roundToInt()
        val rail = values(Zone.RAIL)
        for (delta in intArrayOf(0, -1, 1, -2, 2)) rail.getOrNull(center + delta)?.photo?.let(names::add)
        for (zone in listOf(Zone.SHOES, Zone.DOLLS)) {
            val first = offset[zone.ordinal].roundToInt()
            val items = values(zone)
            for (i in first..first + 2) items.getOrNull(i)?.photo?.let(names::add)
            // Both edge slots can peek into the shelf during a drag.
            items.getOrNull(first - 1)?.photo?.let(names::add)
            items.getOrNull(first + 3)?.photo?.let(names::add)
        }
        images.request(names)
    }

    private val drawers = listOf(Zone.HAIR, Zone.ACCESSORIES, Zone.SOCKS)
    private val drawerLabels = listOf("发饰", "配饰", "袜子")

    private fun caption(canvas: Canvas, value: String, x: Float, y: Float, maxWidth: Float,
        size: Float, color: Int = ink, bold: Boolean = false) {
        paint.style = Paint.Style.FILL; paint.color = color
        paint.textSize = size; paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.textAlign = Paint.Align.CENTER
        val count = paint.breakText(value, true, maxWidth, null)
        val label = if (count >= value.length) value else
            value.take(paint.breakText(value, true, maxWidth - paint.measureText("…"), null)) + "…"
        canvas.drawText(label, x, y, paint)
    }

    private fun fill(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
        paint.style = Paint.Style.FILL; paint.color = color
        canvas.drawRoundRect(l, t, r, b, radius, radius, paint)
    }

    private fun photo(canvas: Canvas, item: Piece, x: Float, top: Float, w: Float, h: Float, hanging: Boolean) {
        val bitmap = images.get(item.photo)
        if (bitmap == null) {
            val half = if (hanging) 36f else w * 0.45f
            val y = if (hanging) top + 22f else top + h * 0.24f
            fill(canvas, x - half, y, x + half, y + 26f, 6f, 0xDBFFFFFF.toInt())
            caption(canvas, item.name, x, y + 17f, 2 * half - 5, 10f)
            return
        }
        val scale = minOf(w / bitmap.width, h / bitmap.height)
        val half = bitmap.width * scale * 0.5f
        val height = bitmap.height * scale
        val y = if (hanging) top else top + (h - height) / 2
        target.set(x - half, y, x + half, y + height)
        paint.color = Color.WHITE; paint.style = Paint.Style.FILL
        canvas.drawBitmap(bitmap, null, target, paint)
    }

    private fun drawContents(canvas: Canvas) {
        val rail = values(Zone.RAIL)
        if (rail.isEmpty()) {
            caption(canvas, "这个衣柜里还没有可挂的衣服", 180f, 169f, 300f, 14f, ink, true)
            caption(canvas, "点击上方衣柜名称切换", 180f, 195f, 300f, 12f, WardrobeUi.muted)
        } else {
            val position = offset[Zone.RAIL.ordinal]
            val center = position.roundToInt().coerceIn(rail.indices)
            canvas.withSave {
                canvas.clipRect(14f, 54f, 346f, 242f)
                // Far hangers behind the garment closest to the center.
                for (step in 2 downTo 0) {
                    for (side in -1..1 step 2) {
                        if (step == 0 && side == 1) break
                        val i = center + step * side
                        val item = rail.getOrNull(i) ?: continue
                        val delta = i - position
                        val depth = abs(delta).coerceAtMost(2f)
                        val x = 180f + delta * 89f
                        val zoom = 1f - 0.155f * depth
                        canvas.withSave {
                            canvas.translate(x, 66f)
                            canvas.rotate(swing * (1f - depth * 0.25f))
                            canvas.scale(zoom, zoom)
                            art.hanger(canvas)
                            photo(canvas, item, 0f, 17f, 146f, 153f, true)
                        }
                    }
                }
            }
            val item = rail[center]
            fill(canvas, 51f, 244f, 309f, 290f, 9f, 0x15000000)
            fill(canvas, 51f, 242f, 309f, 288f, 9f, 0xFCFFFFFF.toInt())
            caption(canvas, item.name, 134f, 260f, 154f, 13f, ink, true)
            caption(canvas, item.price, 260f, 260f, 89f, 12f, pink, true)
            caption(canvas, item.detail, 134f, 278f, 154f, 11f, WardrobeUi.muted)
            caption(canvas, "${center + 1} / ${rail.size}", 260f, 278f, 84f, 10f, WardrobeUi.muted)
        }
        drawShelf(canvas, Zone.SHOES, 322f, 51f)
        drawShelf(canvas, Zone.DOLLS, 412f, 71f)
        drawers.forEachIndexed { index, zone ->
            val x = 70f + index * 110f
            val count = values(zone).size
            val selected = picked[zone]
            if (selected != null) {
                fill(canvas, x - 44, 504f, x + 44, 527f, 7f, 0xFFFFE5EC.toInt())
            }
            caption(canvas, "${drawerLabels[index]} $count", x, 519.5f, 76f, 11.5f,
                if (selected == null) ink else pink, true)
        }
    }

    private fun drawShelf(canvas: Canvas, zone: Zone, top: Float, h: Float) {
        val list = values(zone)
        if (list.isEmpty()) {
            val kind = if (zone == Zone.SHOES) "鞋柜" else "娃娃柜"
            caption(canvas, "选择$kind", 180f, top + h / 2 + 4, 88f, 12f, pink, true)
            return
        }
        val first = offset[zone.ordinal]
        canvas.withSave {
            canvas.clipRect(16f, top - 4, 344f, top + h + 4)
            for (i in first.toInt()..first.toInt() + 3) {
                val item = list.getOrNull(i) ?: continue
                val x = 70f + (i - first) * 110f
                photo(canvas, item, x, top, 80f, h, false)
                if (item.id == picked[zone]) {
                    paint.style = Paint.Style.STROKE; paint.color = pink; paint.strokeWidth = 1.5f
                    canvas.drawRoundRect(x - 44, top - 3, x + 44, top + h + 3, 9f, 9f, paint)
                }
            }
        }
    }

    private fun last(zone: Zone) = (values(zone).size - if (zone == Zone.RAIL) 1 else 3).coerceAtLeast(0)

    private fun area(y: Float) = when {
        y < 299f -> Zone.RAIL
        y < 394f -> Zone.SHOES
        y < 494f -> Zone.DOLLS
        else -> null
    }

    private fun spacing(zone: Zone) = (if (zone == Zone.RAIL) 89f else 110f) * unit

    private fun move(zone: Zone, value: Float, tilt: Float) {
        val before = offset[zone.ordinal].roundToInt()
        offset[zone.ordinal] = value.coerceIn(0f, last(zone).toFloat())
        val after = offset[zone.ordinal].roundToInt()
        if (zone == Zone.RAIL) swing = tilt
        if (before != after) {
            if (zone == Zone.RAIL) {
                values(zone).getOrNull(after)?.let { picked[zone] = it.id }
                onSelection()
            }
            requestImages()
        }
        content.invalidate()
    }

    private fun settle(zone: Zone, index: Int) {
        slide?.cancel()
        val from = offset[zone.ordinal]
        val distance = index.coerceIn(0, last(zone)) - from
        val angle = swing
        slide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (280 + abs(distance) * 46).toLong()
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedFraction
                val wobble = sin(t * Math.PI * 2).toFloat() * distance.coerceIn(-1f, 1f) * 5f
                move(zone, from + distance * t, (angle + wobble) * (1 - t))
            }
            start()
        }
    }

    private fun tap(x: Float, y: Float) {
        val zone = area(y)
        if (zone == null) {
            onBrowse(drawers[((x - 15f) / 110f).toInt().coerceIn(0, 2)])
            return
        }
        val list = values(zone)
        if (list.isEmpty()) { onBrowse(zone); return }
        val index = offset[zone.ordinal].roundToInt()
        if (zone == Zone.RAIL) {
            val step = if (y >= 241f) 0 else ((x - 180f) / 89f).roundToInt()
            if (step != 0 && index + step in list.indices) settle(zone, index + step)
            else if (step == 0) onItem(list[index].id)
            return
        }
        val item = list.getOrNull(index + ((x - 15f) / 110f).toInt().coerceIn(0, 2))
        when {
            item == null -> onBrowse(zone)
            picked[zone] == item.id -> onItem(item.id)
            else -> choose(zone, item.id)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (!open) toggleDoors() else onBrowse(Zone.RAIL)
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stopMotion()
                downX = event.x; downY = event.y
                motionZone = if (open && progress >= 0.99f) area(downY / unit) else null
                origin = motionZone?.let { offset[it.ordinal] } ?: 0f
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(event)
                val dx = event.x - downX
                val zone = motionZone ?: return true
                if (!dragging && abs(dx) > slop && abs(dx) > abs(event.y - downY)) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    val next = origin - dx / spacing(zone)
                    val tilt = ((next - offset[zone.ordinal]) * 34).coerceIn(-7f, 7f)
                    move(zone, next, swing * 0.6f + tilt * 0.4f)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val zone = motionZone
                val released = event.actionMasked == MotionEvent.ACTION_UP
                if (dragging && zone != null) {
                    velocity?.addMovement(event)
                    velocity?.computeCurrentVelocity(1000)
                    val speed = if (released) -(velocity?.xVelocity ?: 0f) / spacing(zone) else 0f
                    settle(zone, SceneRules.snap(offset[zone.ordinal], speed, last(zone) + 1))
                } else if (released && abs(event.x - downX) <= slop && abs(event.y - downY) <= slop) {
                    if (!open) performClick() else if (progress >= 0.99f) tap(event.x / unit, event.y / unit)
                }
                velocity?.recycle(); velocity = null
                motionZone = null; dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    private fun stopMotion() {
        slide?.cancel(); slide = null
        velocity?.recycle(); velocity = null
        motionZone = null; dragging = false; swing = 0f
        for (i in offset.indices) offset[i] = offset[i].roundToInt().toFloat()
        content.invalidate()
    }

    fun release() {
        doorMotion?.cancel(); doorMotion = null
        stopMotion()
        images.close()
    }
}
