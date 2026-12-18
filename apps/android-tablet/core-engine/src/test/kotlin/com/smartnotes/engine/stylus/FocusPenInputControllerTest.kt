package com.smartnotes.engine.stylus

import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.PressureCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusPenInputControllerTest {

    @Test
    fun maps16384PressureLevelsAcrossAllCurves() {
        val controller = FocusPenInputController()

        assertEquals(0, controller.quantizePressureLevel(0f))
        assertEquals(8192, controller.quantizePressureLevel(0.5f))
        assertEquals(16_384, controller.quantizePressureLevel(1.0f))

        val lin = controller.mapPressure(0.5f, PressureCurve.LINEAR)
        val log = controller.mapPressure(0.5f, PressureCurve.LOGARITHMIC)
        val exp = controller.mapPressure(0.5f, PressureCurve.EXPONENTIAL)

        assertEquals(0.5f, lin, 1e-4f)
        assertTrue("Logarithmic curve should be softer/higher at mid pressure", log > lin)
        assertTrue("Exponential curve should be firmer/lower at mid pressure", exp < lin)
        assertEquals(0.25f, exp, 1e-4f)
    }

    @Test
    fun gentlePinchOpensRadialMenuAtExactHoverCoordinatesWithHaptics() {
        val controller = FocusPenInputController()

        val hoverActions = controller.processPointer(
            RawPenPacket(
                pointerId = 1,
                pointerKind = PointerKind.STYLUS,
                phase = PointerPhase.HOVER_MOVE,
                x = 640f,
                y = 420f,
                rawPressure = 0f,
                tiltRadians = 0.35f,
                orientationRadians = 1.1f,
                timestampMs = 100L,
            ),
        )
        assertTrue(hoverActions.any { it is PenAction.HoverUpdated && it.cursor.visible })

        val pinchActions = controller.onHardwareKeyEvent(
            FocusPenInputController.KEYCODE_FOCUS_PEN_PINCH,
            timestampMs = 120L,
        )
        val openMenu = pinchActions.filterIsInstance<PenAction.OpenRadialMenu>().single()
        assertEquals(640f, openMenu.anchorX, 1e-3f)
        assertEquals(420f, openMenu.anchorY, 1e-3f)
        assertTrue(pinchActions.any { it is PenAction.TriggerHaptic && it.cue == HapticCue.PINCH_OPEN_RADIAL })
    }

    @Test
    fun primaryStylusButtonTogglesEraserAndRestoresPreviousTool() {
        val controller = FocusPenInputController(
            settings = FocusPenSettings(doublePressAction = DoublePressAction.TOGGLE_ERASER),
            initialTool = BrushTool.CALLIGRAPHY_PEN,
        )

        val toEraser = controller.onHardwareKeyEvent(FocusPenInputController.KEYCODE_STYLUS_BUTTON_PRIMARY, 1000L)
        assertEquals(BrushTool.ERASER_STROKE, controller.getActiveTool())
        assertTrue(toEraser.any { it is PenAction.SwitchTool && it.tool == BrushTool.ERASER_STROKE })

        val backToCalligraphy = controller.onHardwareKeyEvent(FocusPenInputController.KEYCODE_STYLUS_BUTTON_PRIMARY, 1200L)
        assertEquals(BrushTool.CALLIGRAPHY_PEN, controller.getActiveTool())
        assertTrue(backToCalligraphy.any { it is PenAction.SwitchTool && it.tool == BrushTool.CALLIGRAPHY_PEN })
    }

    @Test
    fun barrelSlideEmitsConfiguredParameterAdjustment() {
        val controller = FocusPenInputController(
            settings = FocusPenSettings(slideTarget = SlideGestureTarget.OPACITY, slideSensitivity = 0.5f),
        )
        val actions = controller.onBarrelSlide(0.8f)
        val adjust = actions.filterIsInstance<PenAction.AdjustSlideParameter>().single()
        assertEquals(SlideGestureTarget.OPACITY, adjust.target)
        assertEquals(0.4f, adjust.deltaNormalized, 1e-4f)
    }

    @Test
    fun enforcesStrictPalmRejectionAndSupportsMultiFingerUndoRedo() {
        val controller = FocusPenInputController()

        // Palm touch must produce zero drawing actions
        val palmActions = controller.processPointer(
            RawPenPacket(
                pointerId = 10,
                pointerKind = PointerKind.FINGER,
                phase = PointerPhase.DOWN,
                x = 200f,
                y = 200f,
                rawPressure = 0.8f,
                timestampMs = 500L,
                touchMajorPx = 120f,
            ),
        )
        assertTrue(palmActions.isEmpty())

        // 2-finger quick tap triggers Undo
        controller.processPointer(
            RawPenPacket(1, PointerKind.FINGER, PointerPhase.DOWN, 300f, 300f, 0.5f, timestampMs = 1000L, pointerCount = 2),
        )
        val undoActions = controller.processPointer(
            RawPenPacket(1, PointerKind.FINGER, PointerPhase.UP, 302f, 301f, 0f, timestampMs = 1120L, pointerCount = 1),
        )
        assertTrue(undoActions.contains(PenAction.UndoRequested))

        // 3-finger quick tap triggers Redo
        controller.processPointer(
            RawPenPacket(2, PointerKind.FINGER, PointerPhase.DOWN, 400f, 400f, 0.5f, timestampMs = 2000L, pointerCount = 3),
        )
        val redoActions = controller.processPointer(
            RawPenPacket(2, PointerKind.FINGER, PointerPhase.UP, 401f, 402f, 0f, timestampMs = 2100L, pointerCount = 1),
        )
        assertTrue(redoActions.contains(PenAction.RedoRequested))
    }

    @Test
    fun detectsHyperOsGameTurboConstantPressureInterference() {
        val controller = FocusPenInputController()

        // Natural stylus stroke with varying pressure -> no interference
        controller.processPointer(
            RawPenPacket(1, PointerKind.STYLUS, PointerPhase.DOWN, 10f, 10f, 0.15f, timestampMs = 10L),
        )
        for (i in 1..20) {
            controller.processPointer(
                RawPenPacket(1, PointerKind.STYLUS, PointerPhase.MOVE, 10f + i, 10f, 0.15f + i * 0.03f, timestampMs = 10L + i * 8L),
            )
        }
        assertFalse(controller.getDiagnostics().gameTurboInterferenceSuspected)

        // Frozen pressure (e.g. Game Turbo clamping pressure to 1.0f across >=32 samples) -> warning triggered
        for (i in 1..35) {
            controller.processPointer(
                RawPenPacket(1, PointerKind.STYLUS, PointerPhase.MOVE, 40f + i, 20f, 1.0f, timestampMs = 300L + i * 8L),
            )
        }
        assertTrue(controller.getDiagnostics().gameTurboInterferenceSuspected)
    }
}
