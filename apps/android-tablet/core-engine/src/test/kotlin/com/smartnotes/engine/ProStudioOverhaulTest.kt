package com.smartnotes.engine

import com.smartnotes.engine.brush.BrushCategory
import com.smartnotes.engine.brush.BrushRenderEngine
import com.smartnotes.engine.brush.ProBrushEngine
import com.smartnotes.engine.color.ColorHarmonyMode
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.engine.model.BlendModeType
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.SketchSubMode
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import com.smartnotes.engine.profile.WorkspaceToolProfile
import com.smartnotes.engine.tools.CadSnapEngine
import com.smartnotes.engine.tools.LiquifyEngine
import com.smartnotes.engine.tools.LiquifyMode
import com.smartnotes.engine.tools.MeasurementUnit
import com.smartnotes.engine.tools.PrecisionGuidesState
import com.smartnotes.engine.tools.SymmetryConfig
import com.smartnotes.engine.tools.SymmetryEngine
import com.smartnotes.engine.tools.SymmetryMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProStudioOverhaulTest {

    @Test
    fun catalogDefinesExactly36DistinctBrushesAcross8CategoriesAnd6Engines() {
        val all = ProBrushEngine.ALL_36_BRUSHES
        assertEquals(36, all.size)
        assertEquals(36, all.map { it.id }.toSet().size)
        assertEquals((1..36).toList(), all.map { it.number })
        assertEquals(8, all.map { it.category }.toSet().size)
        assertEquals(BrushCategory.entries.toSet(), all.map { it.category }.toSet())
        assertEquals(6, all.map { it.renderEngine }.toSet().size)
        assertEquals(BrushRenderEngine.entries.toSet(), all.map { it.renderEngine }.toSet())

        // Verify the 5 signature brushes use distinct engines & independent default colors/thickness
        val ballpoint = ProBrushEngine.defaultToolConfig(BrushTool.BALLPOINT_PEN)
        val pencil = ProBrushEngine.defaultToolConfig(BrushTool.GRAPHITE_PENCIL)
        val fountain = ProBrushEngine.defaultToolConfig(BrushTool.FOUNTAIN_PEN)
        val airbrush = ProBrushEngine.defaultToolConfig(BrushTool.AIRBRUSH)
        val watercolor = ProBrushEngine.defaultToolConfig(BrushTool.WATERCOLOR_BRUSH)

        assertEquals(BrushRenderEngine.VECTOR_RIBBON, ProBrushEngine.definitionFor(BrushTool.BALLPOINT_PEN).renderEngine)
        assertEquals(BrushRenderEngine.GRAIN_TEXTURE, ProBrushEngine.definitionFor(BrushTool.GRAPHITE_PENCIL).renderEngine)
        assertEquals(BrushRenderEngine.VECTOR_RIBBON, ProBrushEngine.definitionFor(BrushTool.FOUNTAIN_PEN).renderEngine)
        assertEquals(BrushRenderEngine.GAUSSIAN_SOFT_STAMP, ProBrushEngine.definitionFor(BrushTool.AIRBRUSH).renderEngine)
        assertEquals(BrushRenderEngine.WET_PIGMENT_STAMP, ProBrushEngine.definitionFor(BrushTool.WATERCOLOR_BRUSH).renderEngine)

        assertNotEquals(pencil.colorHex, fountain.colorHex)
        assertNotEquals(fountain.colorHex, watercolor.colorHex)
        assertTrue(airbrush.thickness > ballpoint.thickness * 5f)
        assertTrue(watercolor.params.wetness >= 0.7f)
        assertTrue(airbrush.params.softness >= 0.85f)
    }

    @Test
    fun liveSCurvePreviewAndVariableWidthRibbonRespondToPressureAndTaper() {
        val pts = ProBrushEngine.generatePreviewSCurvePoints(300f, 80f)
        assertEquals(56, pts.size)
        assertTrue(pts.first().p <= 0.20f)
        assertTrue(pts[pts.size / 2].p >= 0.95f)
        assertTrue(pts.last().p <= 0.30f)

        val fountainCfg = ProBrushEngine.defaultToolConfig(BrushTool.FOUNTAIN_PEN)
        val ribbon = ProBrushEngine.buildVariableWidthRibbon(pts, fountainCfg.thickness, fountainCfg.params, BrushTool.FOUNTAIN_PEN)
        assertEquals(pts.size, ribbon.size)
        val midWidth = ribbon[ribbon.size / 2].halfWidth
        val endWidth = ribbon.last().halfWidth
        assertTrue("Expected dynamic fountain pen swell in middle vs tapered tail", midWidth > endWidth * 1.4f)
    }

    @Test
    fun dockSlotsStrictlyRespectMax6To7SlotsPerModeAnd14BlendModesExist() {
        assertEquals(6, WorkspaceToolProfile.forMode(DocumentMode.NOTEBOOK).defaultDockSlots.size)
        assertEquals(7, WorkspaceToolProfile.forMode(DocumentMode.SKETCH, SketchSubMode.ARTSY).defaultDockSlots.size)
        assertEquals(7, WorkspaceToolProfile.forMode(DocumentMode.SKETCH, SketchSubMode.ENGINEERING).defaultDockSlots.size)
        assertEquals(7, WorkspaceToolProfile.forMode(DocumentMode.DRAWING).defaultDockSlots.size)
        assertEquals(14, BlendModeType.entries.size)
    }

    @Test
    fun symmetryCadSnapLiquifyAndColorHarmonyWorkAccurately() {
        val sampleStroke = VectorStroke(
            strokeId = "s_sym",
            layerId = "lyr_1",
            tool = BrushTool.INKING_GPEN,
            color = "#FFFFFFFF",
            baseWidth = 4f,
            createdAt = 1L,
            bbox = BoundingBox(10f, 10f, 50f, 30f),
            points = listOf(StrokePoint(10f, 10f, 0.7f, 0f, 0f, 0L), StrokePoint(50f, 30f, 0.7f, 0f, 0f, 10L)),
        )
        assertEquals(2, SymmetryEngine.generateSymmetricStrokes(sampleStroke, SymmetryConfig(SymmetryMode.VERTICAL, 0f, 0f)).size)
        assertEquals(4, SymmetryEngine.generateSymmetricStrokes(sampleStroke, SymmetryConfig(SymmetryMode.QUADRANT_4X, 0f, 0f)).size)
        assertEquals(6, SymmetryEngine.generateSymmetricStrokes(sampleStroke, SymmetryConfig(SymmetryMode.RADIAL, 0f, 0f, radialAxes = 6)).size)
        assertEquals(12, SymmetryEngine.generateSymmetricStrokes(sampleStroke, SymmetryConfig(SymmetryMode.MANDALA_KALEIDOSCOPE, 0f, 0f, radialAxes = 6)).size)

        // Ortho lock
        val (ox, oy) = CadSnapEngine.snapWorldPoint(120f, 18f, 0f, 0f, PrecisionGuidesState(orthoLockEnabled = true))
        assertEquals(120f, ox, 1e-3f)
        assertEquals(0f, oy, 1e-3f)

        // Compass arc projection
        val (cx, cy) = CadSnapEngine.snapWorldPoint(200f, 0f, null, null, PrecisionGuidesState(compassVisible = true, compassCenterX = 0f, compassCenterY = 0f, compassRadiusWorld = 100f))
        assertEquals(100f, cx, 1e-2f)
        assertEquals(0f, cy, 1e-2f)

        // Dimension label formatting
        assertTrue(CadSnapEngine.formatDimensionLabel(121.65f, MeasurementUnit.MM).endsWith("mm"))

        // Liquify Push shifts nearby points
        val pushed = LiquifyEngine.deformPoints(sampleStroke.points, 12f, 12f, 20f, 0f, radius = 50f, strength = 0.8f, mode = LiquifyMode.PUSH)
        assertTrue(pushed.first().x > sampleStroke.points.first().x)

        // Color Harmony
        assertEquals(2, ColorMath.computeHarmony("#3B82F6FF", ColorHarmonyMode.COMPLEMENTARY).size)
        assertEquals(3, ColorMath.computeHarmony("#3B82F6FF", ColorHarmonyMode.TRIADIC).size)
    }
}
