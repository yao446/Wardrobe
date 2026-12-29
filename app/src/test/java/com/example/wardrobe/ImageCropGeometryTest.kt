package com.example.wardrobe

import com.example.wardrobe.domain.ImageCropGeometry as Geometry
import com.example.wardrobe.domain.ImageCropGeometry.Rect
import com.example.wardrobe.domain.ImageCropGeometry.Corner
import org.junit.Assert.*
import org.junit.Test

class ImageCropGeometryTest {
    @Test fun outsideSelectionMovesInsideWithoutChangingSize() {
        val result = Geometry.constrained(Rect(-0.2f, 0.8f, 0.3f, 1.2f))
        inside(result)
        assertEquals(0.5f, result.width, EPS)
        assertEquals(0.4f, result.height, EPS)
        assertEquals(0f, result.left, EPS)
        assertEquals(1f, result.bottom, EPS)
    }
    @Test fun oversizedSelectionIsLimitedToImage() {
        same(Rect(), Geometry.constrained(Rect(-1f, -2f, 2f, 3f)))
    }
    @Test fun squareCropUsesPixelRatioOnLandscapeImage() {
        val result = Geometry.fitAspect(Rect(), 1f, 1600, 900)
        inside(result); pixelRatio(1.0, result, 1600, 900)
        assertEquals(1f, result.height, EPS)
        assertEquals(0.5f, result.centerX, EPS)
    }
    @Test fun portraitAspectFitsExistingSelection() {
        val original = Rect(0.1f, 0.2f, 0.9f, 0.8f)
        val result = Geometry.fitAspect(original, 0.75f, 900, 1600)
        pixelRatio(0.75, result, 900, 1600)
        assertEquals(original.centerX, result.centerX, EPS)
        assertEquals(original.centerY, result.centerY, EPS)
        assertTrue(result.left >= original.left - EPS && result.right <= original.right + EPS)
        assertTrue(result.top >= original.top - EPS && result.bottom <= original.bottom + EPS)
    }
    @Test fun movementStopsAtEdgesWithoutShrinking() {
        val original = Rect(0.2f, 0.3f, 0.6f, 0.8f)
        val result = Geometry.move(original, 10f, -10f)
        inside(result)
        assertEquals(original.width, result.width, EPS)
        assertEquals(original.height, result.height, EPS)
        assertEquals(1f, result.right, EPS); assertEquals(0f, result.top, EPS)
    }
    @Test fun resizeCannotCrossOppositeCorner() {
        val original = Rect(0.2f, 0.3f, 0.7f, 0.8f)
        val result = Geometry.resize(original, Corner.TOP_LEFT, 1f, 1f)
        inside(result)
        assertEquals(original.right, result.right, EPS); assertEquals(original.bottom, result.bottom, EPS)
    }
    @Test fun allResizeCornersKeepOppositeAnchor() {
        val original = Rect(0.2f, 0.2f, 0.8f, 0.8f)
        Corner.entries.forEach { corner ->
            val result = Geometry.resize(original, corner, -0.1f, 0.1f)
            inside(result)
            if (corner == Corner.TOP_LEFT || corner == Corner.BOTTOM_LEFT)
                assertEquals(original.right, result.right, EPS) else assertEquals(original.left, result.left, EPS)
            if (corner == Corner.TOP_LEFT || corner == Corner.TOP_RIGHT)
                assertEquals(original.bottom, result.bottom, EPS) else assertEquals(original.top, result.top, EPS)
        }
    }
    @Test fun fixedAspectResizePreservesRatioAndAnchorAtBounds() {
        val original = Geometry.fitAspect(Rect(0.2f, 0.2f, 0.6f, 0.6f), 0.75f, 1200, 800)
        val result = Geometry.resize(original, Corner.BOTTOM_RIGHT, 2f, 2f, 0.75f, 1200, 800)
        inside(result); pixelRatio(0.75, result, 1200, 800)
        assertEquals(original.left, result.left, EPS); assertEquals(original.top, result.top, EPS)
    }
    @Test fun scalingKeepsShapeAndCenter() {
        val original = Rect(0.3f, 0.3f, 0.7f, 0.7f)
        listOf(0.5f, 2f).forEach { factor ->
            val result = Geometry.scale(original, factor)
            inside(result)
            assertEquals(original.width * factor, result.width, EPS)
            assertEquals(original.height * factor, result.height, EPS)
            assertEquals(original.centerX, result.centerX, EPS)
            assertEquals(original.centerY, result.centerY, EPS)
        }
    }
    @Test fun scaleLimitsNeverCollapseArea() {
        val larger = Geometry.scale(Rect(0.7f, 0.6f, 0.9f, 0.8f), 100f)
        inside(larger); assertEquals(1f, larger.width, EPS); assertEquals(1f, larger.height, EPS)
        val tiny = Geometry.scale(Rect(0.3f, 0.2f, 0.5f, 0.6f), 1e-20f)
        inside(tiny); assertEquals(0.5f, tiny.width / tiny.height, EPS)
    }
    @Test fun clockwiseRotationMapsSelectedRegion() {
        same(Rect(0.3f, 0.1f, 0.8f, 0.4f), Geometry.rotateClockwise(Rect(0.1f, 0.2f, 0.4f, 0.7f)))
    }
    @Test fun fourRotationsPreserveOriginalRegion() {
        val original = Rect(0.123f, 0.234f, 0.678f, 0.789f)
        var result = original
        repeat(4) { result = Geometry.rotateClockwise(result) }
        same(original, result)
    }
    @Test fun rotatedImageUsesSwappedDimensionsForAspect() {
        val result = Geometry.fitAspect(Geometry.rotateClockwise(Rect()), 4f / 3f, 900, 1600)
        inside(result); pixelRatio(4.0 / 3.0, result, 900, 1600)
    }
    @Test fun invalidInputsAreRejected() {
        rejects { Geometry.constrained(Rect(0.8f, 0f, 0.2f, 1f)) }
        rejects { Geometry.constrained(Rect(0f, 0f, 0f, 1f)) }
        rejects { Geometry.constrained(Rect(Float.NaN, 0f, 1f, 1f)) }
        rejects { Geometry.move(Rect(), Float.POSITIVE_INFINITY, 0f) }
        rejects { Geometry.scale(Rect(), 0f) }
        rejects { Geometry.scale(Rect(), -1f) }
        rejects { Geometry.scale(Rect(), Float.NaN) }
        rejects { Geometry.fitAspect(Rect(), 0f, 100, 100) }
        rejects { Geometry.fitAspect(Rect(), 1f, 0, 100) }
        rejects { Geometry.resize(Rect(), Corner.BOTTOM_RIGHT, Float.NaN, 0f) }
        rejects { Geometry.resize(Rect(), Corner.BOTTOM_RIGHT, 0f, 0f, -1f) }
    }
    private fun inside(rect: Rect) {
        assertTrue(rect.left >= 0f && rect.top >= 0f && rect.right <= 1f && rect.bottom <= 1f)
        assertTrue(rect.width > 0f && rect.height > 0f)
    }
    private fun same(expected: Rect, actual: Rect) {
        assertEquals(expected.left, actual.left, EPS); assertEquals(expected.top, actual.top, EPS)
        assertEquals(expected.right, actual.right, EPS); assertEquals(expected.bottom, actual.bottom, EPS)
    }
    private fun pixelRatio(expected: Double, rect: Rect, width: Int, height: Int) =
        assertEquals(expected, rect.width.toDouble() * width / (rect.height.toDouble() * height), 0.00001)
    private fun rejects(block: () -> Unit) {
        try { block(); fail("应拒绝无效裁剪参数") } catch (_: IllegalArgumentException) { }
    }
    companion object { private const val EPS = 0.00001f }
}
