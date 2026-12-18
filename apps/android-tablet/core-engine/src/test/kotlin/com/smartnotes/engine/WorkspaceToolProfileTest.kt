package com.smartnotes.engine

import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.SketchSubMode
import com.smartnotes.engine.profile.WorkspaceCapability
import com.smartnotes.engine.profile.WorkspaceToolProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceToolProfileTest {

    @Test
    fun strictlyIsolatesToolsAndCapabilitiesPerDocumentMode() {
        val notebook = WorkspaceToolProfile.forMode(DocumentMode.NOTEBOOK)
        val sketchArtsy = WorkspaceToolProfile.forMode(DocumentMode.SKETCH, SketchSubMode.ARTSY)
        val sketchEng = WorkspaceToolProfile.forMode(DocumentMode.SKETCH, SketchSubMode.ENGINEERING)
        val drawing = WorkspaceToolProfile.forMode(DocumentMode.DRAWING)

        // Notebook has Smart Tape, Audio Sync, Pages, Math fx; NO Smudge or Full Layers Pro
        assertTrue(notebook.supportsTool(BrushTool.FOUNTAIN_PEN))
        assertTrue(notebook.supportsTool(BrushTool.SMART_TAPE))
        assertTrue(notebook.hasCapability(WorkspaceCapability.NOTEBOOK_PAGES))
        assertTrue(notebook.hasCapability(WorkspaceCapability.MATH_FX))
        assertFalse(notebook.supportsTool(BrushTool.SMUDGE_BLEND))
        assertFalse(notebook.hasCapability(WorkspaceCapability.FULL_LAYERS_PRO))

        // Sketch Artsy vs Engineering have distinct brushes & NO Smart Tape or Notebook Pages
        assertTrue(sketchArtsy.supportsTool(BrushTool.GRAPHITE_PENCIL))
        assertTrue(sketchArtsy.supportsTool(BrushTool.CHARCOAL_PENCIL))
        assertFalse(sketchArtsy.supportsTool(BrushTool.CONSTRUCTION_LINE))
        assertFalse(sketchArtsy.supportsTool(BrushTool.SMART_TAPE))

        assertTrue(sketchEng.supportsTool(BrushTool.CONSTRUCTION_LINE))
        assertTrue(sketchEng.hasCapability(WorkspaceCapability.MATH_FX))
        assertTrue(sketchEng.hasCapability(WorkspaceCapability.ENGINEERING_DIMENSIONS))
        assertFalse(sketchEng.hasCapability(WorkspaceCapability.NOTEBOOK_PAGES))

        // Drawing has Watercolor, Oil, Airbrush, Smudge, Full Layers Pro; NO Smart Tape or Audio Sync
        assertTrue(drawing.supportsTool(BrushTool.WATERCOLOR_BRUSH))
        assertTrue(drawing.supportsTool(BrushTool.SMUDGE_BLEND))
        assertTrue(drawing.hasCapability(WorkspaceCapability.FULL_LAYERS_PRO))
        assertFalse(drawing.supportsTool(BrushTool.SMART_TAPE))
        assertFalse(drawing.hasCapability(WorkspaceCapability.AUDIO_SYNC))

        // Coercing an unsupported tool switches to the new mode's default tool
        assertEquals(BrushTool.INKING_GPEN, drawing.coerceTool(BrushTool.SMART_TAPE))
        assertEquals(BrushTool.FOUNTAIN_PEN, notebook.coerceTool(BrushTool.SMUDGE_BLEND))
    }
}
