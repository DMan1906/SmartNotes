package com.smartnotes.engine

import com.smartnotes.engine.brush.BrushEngine
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.engine.color.HsbColor
import com.smartnotes.engine.grid.DynamicGridEngine
import com.smartnotes.engine.grid.DynamicGridType
import com.smartnotes.engine.grid.GridConfig
import com.smartnotes.engine.layer.LayerStackManager
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.PageTemplate
import com.smartnotes.engine.notebook.NotebookPageManager
import com.smartnotes.engine.spatial.SceneNavigator
import com.smartnotes.engine.spatial.SpatialEntry
import com.smartnotes.engine.spatial.SpatialRTree
import com.smartnotes.engine.tools.RulerAndProtractor
import com.smartnotes.engine.tools.RulerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialRTreeAndEnginesTest {

    @Test
    fun rTreeIndexes15000StrokesAndPerformsExactViewportCulling() {
        val tree = SpatialRTree<Int>()
        val total = 15_000
        for (i in 0 until total) {
            val col = (i % 150) * 100f
            val row = (i / 150) * 100f
            val box = BoundingBox(col, row, col + 40f, row + 40f)
            tree.insert(SpatialEntry(id = "str_$i", bounds = box, payload = i))
        }
        assertEquals(total, tree.size)

        // Query a small viewport covering cols 10..12 and rows 20..21 -> exactly 3 * 2 = 6 strokes
        val viewport = BoundingBox(1000f, 2000f, 1240f, 2140f)
        val visible = tree.query(viewport)
        assertEquals(6, visible.size)

        // Remove one stroke and verify count decreases accurately
        assertTrue(tree.remove(visible.first().id))
        assertEquals(total - 1, tree.size)
        assertEquals(5, tree.query(viewport).size)
    }

    @Test
    fun brushEngineRespondsToTiltAndBarrelRollAndStabilizesEndpoints() {
        val pencil = BrushEngine.defaultPreset(BrushTool.GRAPHITE_PENCIL)
        val upright = BrushEngine.evaluateStamp(StrokePoint(0f, 0f, 0.5f, tilt = 0.05f, rot = 0f, dt = 0), pencil)
        val tilted = BrushEngine.evaluateStamp(StrokePoint(0f, 0f, 0.5f, tilt = 1.2f, rot = 0f, dt = 8), pencil)
        assertTrue("Tilted graphite pencil should widen for shading", tilted.majorRadius > upright.majorRadius)

        val raw = listOf(
            StrokePoint(0f, 0f, 0.5f, 0f, 0f, 0),
            StrokePoint(10f, 50f, 0.5f, 0f, 0f, 8),
            StrokePoint(20f, 0f, 0.5f, 0f, 0f, 16),
            StrokePoint(30f, 10f, 0.5f, 0f, 0f, 24),
        )
        val smoothed = BrushEngine.stabilizeStroke(raw, strength = 0.7f)
        assertEquals(raw.first(), smoothed.first())
        assertEquals(raw.last(), smoothed.last())
        assertTrue("Middle jitter spike should be damped", smoothed[1].y < raw[1].y)
    }

    @Test
    fun layerStackSupportsClippingMaskReferenceLayerAndMergeDown() {
        val manager = LayerStackManager()
        val lineArt = manager.addLayer("Line Art")
        val shading = manager.addLayer("Shading")

        assertTrue(manager.setReferenceLayer(lineArt.layerId))
        assertEquals(lineArt.layerId, manager.getReferenceLayer()?.layerId)

        assertTrue(manager.setClippingMask(shading.layerId, true))
        val base = manager.resolveClippingBaseLayer(shading.layerId)
        assertNotNull(base)
        assertEquals(lineArt.layerId, base?.layerId)

        val merged = manager.mergeDown(shading.layerId)
        assertEquals(shading.layerId to lineArt.layerId, merged)
    }

    @Test
    fun notebookSupportsInterleavingAndNonDestructiveMarginExpansion() {
        val nb = NotebookPageManager()
        nb.appendPage(template = PageTemplate.LINED)
        // Interleave a grid page between page 0 and page 1
        nb.insertPageAt(1, template = PageTemplate.GRID)
        assertEquals(3, nb.getPages().size)
        assertEquals(PageTemplate.GRID, nb.getPage(1)?.template)

        val expanded = nb.setMarginExpansion(pageIndex = 0, leftRatio = 0.2f, rightRatio = 0.4f)!!
        assertEquals(595.28f * 1.6f, expanded.totalEffectiveWidthPt, 0.1f)
        // Round-trip coordinate from normalized [0..1] page space -> expanded space -> back
        val expandedX = expanded.baseNormalizedXToExpandedX(0.5f)
        assertEquals(0.5f, expanded.expandedXToBaseNormalizedX(expandedX), 1e-4f)
    }

    @Test
    fun rulerSnapsToMagneticAnglesAndMeasuresMillimeters() {
        val (angle45, snapped45) = RulerAndProtractor.snapAngle(43.8f)
        assertTrue(snapped45)
        assertEquals(45f, angle45, 1e-3f)

        val (angle15, snapped15) = RulerAndProtractor.snapAngle(16.1f)
        assertTrue(snapped15)
        assertEquals(15f, angle15, 1e-3f)

        val proj = RulerAndProtractor.projectStrokePoint(
            startX = 0f,
            startY = 0f,
            currentX = 309f,
            currentY = 12f,
            ruler = RulerState(visible = true, angleDegrees = 0f),
            ppi = 309f,
        )
        assertEquals(0f, proj.projectedY, 1e-3f)
        assertEquals(25.4f, proj.lengthMm, 0.1f) // 309 px at 309 PPI == 1 inch == 25.4 mm
    }

    @Test
    fun gridEngineScenesAndColorPickerWorkAccurately() {
        val iso = DynamicGridEngine.generateGeometry(
            BoundingBox(0f, 0f, 400f, 400f),
            GridConfig(type = DynamicGridType.ISOMETRIC_30, spacingWorld = 60f),
        )
        assertTrue(iso.lines.isNotEmpty())

        val nav = SceneNavigator()
        val s1 = nav.addScene("Intro", BoundingBox(0f, 0f, 1000f, 600f))
        val s2 = nav.addScene("Architecture", BoundingBox(2000f, 500f, 3200f, 1200f))
        assertEquals(s1.id, nav.startPresentation()?.id)
        assertEquals(s2.id, nav.nextScene()?.id)

        val hex = ColorMath.hsbToHexRgba(HsbColor(hue = 258f, saturation = 0.63f, brightness = 0.96f))
        val back = ColorMath.hexToHsb(hex)
        assertEquals(258f, back.hue, 2f)
    }
}
