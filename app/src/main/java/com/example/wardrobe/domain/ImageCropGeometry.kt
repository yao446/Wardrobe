package com.example.wardrobe.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object ImageCropGeometry {
    private const val MIN_SPAN = 0.02
    data class Rect(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
        val width get() = right - left
        val height get() = bottom - top
        val centerX get() = ((left.toDouble() + right) / 2.0).toFloat()
        val centerY get() = ((top.toDouble() + bottom) / 2.0).toFloat()
    }
    enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    fun constrained(rect: Rect): Rect {
        requireRect(rect)
        return placed(rect.centerX.toDouble(), rect.centerY.toDouble(),
            min(rect.width.toDouble(), 1.0), min(rect.height.toDouble(), 1.0))
    }

    fun fitAspect(rect: Rect, aspectRatio: Float, imageWidth: Int, imageHeight: Int): Rect {
        val base = constrained(rect)
        val ratio = normalizedRatio(aspectRatio, imageWidth, imageHeight)
        val height = min(base.height.toDouble(), base.width.toDouble() / ratio)
        return placed(base.centerX.toDouble(), base.centerY.toDouble(), height * ratio, height)
    }

    fun move(rect: Rect, dx: Float, dy: Float): Rect {
        require(dx.isFinite() && dy.isFinite()) { "移动距离必须为有限值" }
        val base = constrained(rect)
        return placed(base.centerX.toDouble() + dx, base.centerY.toDouble() + dy,
            base.width.toDouble(), base.height.toDouble())
    }

    fun resize(rect: Rect, corner: Corner, dx: Float, dy: Float,
        aspectRatio: Float? = null, imageWidth: Int = 1, imageHeight: Int = 1): Rect {
        require(dx.isFinite() && dy.isFinite()) { "调整距离必须为有限值" }
        require(imageWidth > 0 && imageHeight > 0) { "图片尺寸必须大于零" }
        val base = constrained(rect)
        val movingLeft = corner == Corner.TOP_LEFT || corner == Corner.BOTTOM_LEFT
        val movingTop = corner == Corner.TOP_LEFT || corner == Corner.TOP_RIGHT
        val anchorX = (if (movingLeft) base.right else base.left).toDouble()
        val anchorY = (if (movingTop) base.bottom else base.top).toDouble()
        val directionX = if (movingLeft) -1.0 else 1.0
        val directionY = if (movingTop) -1.0 else 1.0
        val wantedWidth = ((if (movingLeft) base.left else base.right).toDouble() + dx - anchorX) * directionX
        val wantedHeight = ((if (movingTop) base.top else base.bottom).toDouble() + dy - anchorY) * directionY
        val maxWidth = if (movingLeft) anchorX else 1.0 - anchorX
        val maxHeight = if (movingTop) anchorY else 1.0 - anchorY
        val width: Double
        val height: Double
        if (aspectRatio == null) {
            width = wantedWidth.coerceIn(min(MIN_SPAN, maxWidth), maxWidth)
            height = wantedHeight.coerceIn(min(MIN_SPAN, maxHeight), maxHeight)
        } else {
            val ratio = normalizedRatio(aspectRatio, imageWidth, imageHeight)
            val limitHeight = min(maxHeight, maxWidth / ratio)
            val minimumHeight = min(limitHeight, max(MIN_SPAN, MIN_SPAN / ratio))
            val desiredHeight = if (abs(dx.toDouble()) * imageWidth >= abs(dy.toDouble()) * imageHeight)
                wantedWidth / ratio else wantedHeight
            height = desiredHeight.coerceIn(minimumHeight, limitHeight)
            width = height * ratio
        }
        val otherX = anchorX + directionX * width
        val otherY = anchorY + directionY * height
        return checkedRect(min(anchorX, otherX), min(anchorY, otherY), max(anchorX, otherX), max(anchorY, otherY))
    }

    /** factor > 1 enlarges the selected area. */
    fun scale(rect: Rect, factor: Float): Rect {
        require(factor.isFinite() && factor > 0f) { "缩放比例必须为有限正数" }
        val base = constrained(rect)
        val width = base.width.toDouble()
        val height = base.height.toDouble()
        val maximumFactor = min(1.0 / width, 1.0 / height)
        val minimumFactor = min(1.0, max(MIN_SPAN / width, MIN_SPAN / height))
        val actualFactor = factor.toDouble().coerceIn(minimumFactor, maximumFactor)
        return placed(base.centerX.toDouble(), base.centerY.toDouble(), width * actualFactor, height * actualFactor)
    }

    fun rotateClockwise(rect: Rect): Rect {
        val base = constrained(rect)
        return checkedRect(1.0 - base.bottom, base.left.toDouble(), 1.0 - base.top, base.right.toDouble())
    }

    private fun normalizedRatio(aspectRatio: Float, imageWidth: Int, imageHeight: Int): Double {
        require(aspectRatio.isFinite() && aspectRatio > 0f) { "裁剪比例必须为有限正数" }
        require(imageWidth > 0 && imageHeight > 0) { "图片尺寸必须大于零" }
        return aspectRatio.toDouble() * imageHeight / imageWidth
    }

    private fun placed(centerX: Double, centerY: Double, width: Double, height: Double): Rect {
        require(width.isFinite() && height.isFinite() && width > 0.0 && height > 0.0) { "裁剪区域必须有有效面积" }
        val boundedWidth = min(width, 1.0)
        val boundedHeight = min(height, 1.0)
        val halfWidth = boundedWidth / 2.0
        val halfHeight = boundedHeight / 2.0
        val x = centerX.coerceIn(halfWidth, 1.0 - halfWidth)
        val y = centerY.coerceIn(halfHeight, 1.0 - halfHeight)
        return checkedRect(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight)
    }

    private fun checkedRect(left: Double, top: Double, right: Double, bottom: Double): Rect {
        val result = Rect(left.coerceIn(0.0, 1.0).toFloat(), top.coerceIn(0.0, 1.0).toFloat(),
            right.coerceIn(0.0, 1.0).toFloat(), bottom.coerceIn(0.0, 1.0).toFloat())
        requireRect(result)
        return result
    }

    private fun requireRect(rect: Rect) {
        require(listOf(rect.left, rect.top, rect.right, rect.bottom).all { it.isFinite() }) { "裁剪坐标必须为有限值" }
        require(rect.width.isFinite() && rect.height.isFinite() && rect.width > 0f && rect.height > 0f) { "裁剪区域必须有有效面积" }
    }
}
