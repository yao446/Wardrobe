package com.example.wardrobe.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withSave

/** Coordinates are in the cabinet's local space. The host handles sizing and door motion. */
internal class SceneArt(val skin: Int) {
    private fun tone(pink: String, mint: String, wood: String) =
        when (skin) { 1 -> mint; 2 -> wood; else -> pink }.toColorInt()

    private val light = tone("#FFF0F2", "#E9F9F0", "#DBA981")
    private val enamel = tone("#F4D8DF", "#CDE9DE", "#A46948")
    private val edge = tone("#DCAEBB", "#94C4B4", "#75402D")
    private val shade = tone("#864F61", "#395F59", "#391E19")
    private val lining = tone("#FFF5F5", "#F2FCF6", "#FFF1DF")
    private val ribbon = tone("#DC7899", "#5CA98D", "#A7503A")
    private val cream = "#FFF9EF".toColorInt()
    private val brass = "#CC9948".toColorInt()
    private val gold = "#F8D993".toColorInt()
    private val bronze = "#83562B".toColorInt()
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shape = Path()

    private fun Int.alpha(value: Int) = (this and 0xFFFFFF) or (value shl 24)

    private fun solid(tint: Int, width: Float = 0f) = brush.apply {
        shader = null
        color = tint
        style = if (width == 0f) Paint.Style.FILL else Paint.Style.STROKE
        strokeWidth = width
    }

    private fun gradient(value: Shader) = solid(Color.WHITE).apply { shader = value }

    private fun down(top: Float, bottom: Float, vararg colors: Int) =
        gradient(LinearGradient(0f, top, 0f, bottom, colors, null, Shader.TileMode.CLAMP))

    private fun across(start: Float, end: Float, vararg colors: Int) =
        gradient(LinearGradient(start, 0f, end, 0f, colors, null, Shader.TileMode.CLAMP))

    private fun Canvas.castShadow(x: Float, y: Float, rx: Float, ry: Float, opacity: Int) = withSave {
        translate(x, y)
        scale(rx, ry)
        drawCircle(0f, 0f, 1f, gradient(RadialGradient(0f, 0f, 1f, shade.alpha(opacity),
            shade.alpha(0), Shader.TileMode.CLAMP)))
    }

    fun interior(canvas: Canvas) = canvas.withSave {
        shape.rewind()
        shape.addRoundRect(0f, 0f, 360f, 560f, 16f, 16f, Path.Direction.CW)
        clipPath(shape)
        drawRect(0f, 0f, 360f, 560f, down(0f, 560f, light, enamel, edge))
        drawRect(10f, 9f, 350f, 551f, down(9f, 550f, cream, lining, lining, cream))
        val dot = solid(shade.alpha(20))
        for (y in 15..488 step 12) {
            val start = if (y % 24 == 15) 17 else 23
            for (x in start..344 step 12) drawCircle(x.toFloat(), y.toFloat(), 0.85f, dot)
        }
        drawRect(10f, 9f, 350f, 550f, across(10f, 350f, shade.alpha(43), shade.alpha(3),
            shade.alpha(0), shade.alpha(3), shade.alpha(43)))
        for (side in 0..1) {
            withSave {
                if (side == 1) { translate(360f, 0f); scale(-1f, 1f) }
                drawRect(0f, 0f, 10f, 560f, across(0f, 10f, edge, enamel, light, enamel, edge))
                drawRect(10f, 10f, 28f, 551f, across(10f, 28f, shade.alpha(50), shade.alpha(0)))
                drawLine(1f, 12f, 9f, 18f, solid(Color.WHITE.alpha(120), 0.65f))
                drawLine(1f, 548f, 9f, 542f, solid(shade.alpha(59), 0.6f))
            }
        }
        drawRect(6f, 0f, 354f, 13f, down(0f, 13f, edge, light, enamel, shade.alpha(85)))
        drawRect(10f, 13f, 350f, 50f, down(13f, 50f, gold.alpha(81), cream.alpha(0)))
        drawRoundRect(22f, 12f, 338f, 14.5f, 1f, 1f, solid(cream))
        drawRect(9f, 550f, 351f, 560f, down(550f, 560f, edge, enamel, light, edge))
        rail()
        for (x in 70..290 step 110) {
            withSave {
                translate(x.toFloat(), 0f)
                shoeBox()
                niche()
                drawer()
            }
        }
        shelf(294f, 302f)
        shelf(389f, 396f)
        shelf(489f, 496f)
    }

    private fun Canvas.rail() {
        drawRoundRect(18f, 66f, 342f, 78f, 4f, 4f, down(66f, 78f, shade.alpha(91), shade.alpha(0)))
        drawRoundRect(18f, 62f, 342f, 70f, 3f, 3f, down(62f, 70f, brass, gold, cream, gold, brass, bronze))
        for (x in 18..342 step 324) {
            val center = x.toFloat()
            drawRoundRect(center - 4f, 58f, center + 4f, 74f, 2f, 2f,
                down(58f, 74f, bronze, gold, brass, bronze))
            drawLine(center - 2f, 60f, center - 2f, 72f, solid(cream.alpha(155), 1f))
        }
    }

    private fun Canvas.shelf(top: Float, bottom: Float) {
        drawRect(10f, top - 6f, 350f, top, down(top - 6f, top, shade.alpha(0), shade.alpha(26)))
        drawRect(10f, top, 350f, bottom, down(top, bottom, cream, light, enamel, edge))
        drawRect(10f, bottom, 350f, bottom + 10f, down(bottom, bottom + 10f, shade.alpha(76), shade.alpha(0)))
    }

    private fun Canvas.shoeBox() {
        castShadow(0f, 385f, 59f, 5f, 113)
        drawRoundRect(-50f, 316f, 50f, 386f, 4f, 4f, down(316f, 386f, Color.WHITE, lining, edge))
        drawRoundRect(-49f, 320f, 49f, 384f, 3f, 3f, down(320f, 384f, light, enamel, light))
        drawRoundRect(-42f, 326f, 42f, 377f, 7f, 7f, down(326f, 377f, shade.alpha(81), lining, cream))
        drawRoundRect(-42f, 326f, 42f, 377f, 7f, 7f, solid(shade.alpha(39), 0.9f))
        drawRoundRect(-49f, 320f, 49f, 384f, 3f, 3f, gradient(LinearGradient(-49f, 320f, 44f, 359f,
            intArrayOf(Color.WHITE.alpha(154), Color.WHITE.alpha(30), Color.WHITE.alpha(110),
                Color.WHITE.alpha(0)), null, Shader.TileMode.CLAMP)))
        drawRoundRect(-49f, 320f, 49f, 384f, 3f, 3f, solid(Color.WHITE.alpha(215), 1.4f))
        drawArc(-10f, 311f, 10f, 328f, 0f, 180f, false, down(320f, 328f, shade.alpha(143), shade.alpha(74)))
        drawArc(-10f, 311f, 10f, 328f, 0f, 180f, false, solid(cream, 1f))
        drawLine(-45f, 382f, 45f, 382f, solid(shade.alpha(23), 1f))
    }

    private fun arch(radius: Float, top: Float, base: Float) = shape.apply {
        rewind()
        moveTo(-radius, base)
        lineTo(-radius, top + 39f)
        cubicTo(-radius, top + 13f, -radius * 0.54f, top, 0f, top)
        cubicTo(radius * 0.54f, top, radius, top + 13f, radius, top + 39f)
        lineTo(radius, base)
        close()
    }

    private fun Canvas.niche() {
        drawPath(arch(47f, 402f, 489f), down(402f, 489f, edge, enamel, edge))
        drawPath(arch(46f, 403f, 488f), down(403f, 488f, cream, Color.WHITE, lining))
        drawPath(arch(40f, 408f, 484f), down(408f, 484f, shade.alpha(83), enamel.alpha(113), lining))
        drawPath(shape, solid(edge.alpha(129), 0.85f))
        castShadow(0f, 481f, 39f, 5f, 62)
        for (side in 0..1) {
            withSave {
                if (side == 1) scale(-1f, 1f)
                shape.rewind()
                shape.moveTo(0f, 403f)
                shape.cubicTo(10f, 396f, 14f, 401f, 10f, 405f)
                shape.quadTo(7f, 407f, 2f, 405f)
                shape.lineTo(6f, 411f)
                shape.lineTo(3.5f, 410f)
                shape.lineTo(2.5f, 412f)
                shape.close()
                drawPath(shape, down(400f, 412f, ribbon, ribbon, light))
                drawLine(3f, 403.5f, 8f, 401.5f, solid(cream.alpha(122), 0.7f))
            }
        }
        drawCircle(0f, 404f, 2.3f, down(402f, 406f, cream, gold, brass))
    }

    private fun Canvas.drawer() {
        drawRoundRect(-53f, 498f, 53f, 548f, 4f, 4f, down(498f, 548f, edge, enamel, shade.alpha(135)))
        drawRoundRect(-52f, 499f, 52f, 545f, 3.5f, 3.5f, down(499f, 545f, light, enamel, enamel, edge))
        drawRoundRect(-51f, 500f, 51f, 544f, 3f, 3f, solid(cream.alpha(124), 0.85f))
        drawRoundRect(-36f, 504f, 36f, 527f, 9f, 9f, down(504f, 527f, brass, gold, bronze))
        drawRoundRect(-35f, 505f, 35f, 526f, 8f, 8f, solid(cream))
        castShadow(0f, 540f, 24f, 4.5f, 141)
        drawRoundRect(-19f, 533.5f, 19f, 538.5f, 2f, 2f, down(533.5f, 538.5f, brass, gold, brass, bronze))
    }

    fun door(canvas: Canvas, left: Boolean) = canvas.withSave {
        val corners = if (left) floatArrayOf(16f, 16f, 2f, 2f, 2f, 2f, 16f, 16f)
            else floatArrayOf(2f, 2f, 16f, 16f, 16f, 16f, 2f, 2f)
        shape.rewind()
        shape.addRoundRect(0f, 0f, 180f, 560f, corners, Path.Direction.CW)
        clipPath(shape)
        drawRect(0f, 0f, 180f, 560f, across(0f, 180f, edge, enamel, light, enamel, edge))
        drawRect(0f, 0f, 180f, 560f, down(0f, 560f, light.alpha(115), enamel.alpha(60), shade.alpha(36)))
        drawPath(shape, solid(cream.alpha(96), 3f))
        panel(16f, 354f)
        panel(370f, 544f)
        if (skin == 2) {
            val grain = solid(shade.alpha(25), 0.65f)
            for (i in 0..32) {
                val x = 5f + i * 5.3f
                val bend = (i % 7 - 3) * 2.8f
                shape.rewind()
                shape.moveTo(x, 0f)
                shape.cubicTo(x - bend, 128f, x + bend, 192f, x, 275f)
                shape.cubicTo(x - bend, 363f, x + bend, 458f, x, 560f)
                drawPath(shape, grain)
            }
        }
        val sheen = if (skin == 2) 24 else 81
        drawRect(0f, 0f, 180f, 560f, gradient(LinearGradient(20f, 199f, 144f, 235f,
            intArrayOf(cream.alpha(0), cream.alpha(sheen / 3), cream.alpha(sheen), cream.alpha(0)),
            floatArrayOf(0f, 0.36f, 0.56f, 1f), Shader.TileMode.CLAMP)))
        if (left) drawRect(173f, 0f, 180f, 560f, across(173f, 180f, shade.alpha(0), shade.alpha(77)))
        else drawRect(0f, 0f, 7f, 560f, across(0f, 7f, shade.alpha(67), shade.alpha(0)))
    }

    fun handle(canvas: Canvas) = canvas.withSave {
        castShadow(2f, 286f, 8f, 36f, 98)
        for (y in 257..305 step 48) {
            drawCircle(0f, y.toFloat(), 4.5f, down(y - 4f, y + 4f, gold, brass, bronze))
        }
        drawRoundRect(-3f, 251f, 3f, 311f, 3f, 3f, across(-3f, 3f, bronze, gold, cream, brass, bronze))
        drawRoundRect(-3f, 251f, 3f, 311f, 3f, 3f, down(251f, 311f, gold.alpha(188),
            gold.alpha(0), bronze.alpha(114)))
        drawLine(-1f, 254f, -1f, 268f, solid(cream.alpha(181), 0.9f))
    }

    private fun Canvas.panel(top: Float, bottom: Float) {
        drawRoundRect(12f, top, 168f, bottom, 3.5f, 3.5f, solid(cream.alpha(116), 1f))
        drawRoundRect(13f, top + 1f, 167f, bottom - 1f, 3f, 3f, solid(shade.alpha(65), 1.4f))
        drawRoundRect(14f, top + 2f, 166f, bottom - 2f, 2f, 2f, down(top, bottom, enamel, light, enamel))
        drawRect(14f, top + 2f, 166f, top + 13f, down(top + 2f, top + 13f, shade.alpha(49), shade.alpha(0)))
        drawRect(14f, top + 2f, 22f, bottom - 2f, across(14f, 22f, shade.alpha(31), shade.alpha(0)))
        drawLine(15f, bottom - 2f, 165f, bottom - 2f, solid(cream.alpha(132), 1f))
    }

    // Hangers move with the items. Keep their paths and finish between frames.
    private val hook = Path().apply {
        moveTo(-4.9f, -2.5f)
        cubicTo(-5.6f, -10f, 5.3f, -10f, 5.3f, -3f)
        cubicTo(5.3f, 0.5f, 0f, 2.7f, 0f, 5.5f)
        lineTo(0f, 11f)
    }
    private val shoulders = Path().apply {
        moveTo(0f, 9f)
        cubicTo(-8f, 9f, -24f, 16f, -35f, 22f)
        cubicTo(-38f, 24f, -37f, 28f, -33f, 26f)
        quadTo(-10f, 15f, 0f, 15f)
        quadTo(10f, 15f, 33f, 26f)
        cubicTo(37f, 28f, 38f, 24f, 35f, 22f)
        cubicTo(24f, 16f, 8f, 9f, 0f, 9f)
        close()
    }
    private val lacquer = LinearGradient(0f, 9f, 0f, 27f, intArrayOf(edge, light, enamel, edge),
        null, Shader.TileMode.CLAMP)

    fun hanger(canvas: Canvas) = with(canvas) {
        drawPath(hook, solid(bronze, 1.95f))
        drawPath(hook, solid(gold, 0.9f))
        drawPath(shoulders, gradient(lacquer))
        drawPath(shoulders, solid(shade.alpha(115), 0.72f))
        drawRoundRect(-2.5f, 8f, 2.5f, 11f, 0.8f, 0.8f, solid(brass))
        drawLine(-1.7f, 9f, 1.7f, 9f, solid(gold, 0.7f))
    }
}
