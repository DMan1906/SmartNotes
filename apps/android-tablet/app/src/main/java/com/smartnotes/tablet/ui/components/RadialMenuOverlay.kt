package com.smartnotes.tablet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.profile.RadialSlot
import com.smartnotes.engine.stylus.RadialMenuState
import com.smartnotes.tablet.ui.theme.ElectricViolet
import com.smartnotes.tablet.ui.theme.GlassSurfaceDark
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Mode-aware Stylus-anchored Radial Menu opened directly at the Focus Pen Pro tip on Gentle Pinch.
 * Populated dynamically from [WorkspaceToolProfile.radialSlots] for the active document mode!
 */
@Composable
fun RadialMenuOverlay(
    state: RadialMenuState,
    slots: List<RadialSlot>,
    onSelectBrush: (BrushTool) -> Unit,
    onRadialAction: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!state.isOpen || slots.isEmpty()) return

    val density = LocalDensity.current
    val orbitRadiusPx = with(density) { 88.dp.toPx() }
    val itemSizePx = with(density) { 64.dp.toPx() }

    Box(modifier = Modifier) {
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (state.anchorX - itemSizePx * 0.25f).roundToInt(),
                        (state.anchorY - itemSizePx * 0.25f).roundToInt(),
                    )
                }
                .size(32.dp)
                .clip(CircleShape)
                .background(ElectricViolet.copy(alpha = 0.85f))
                .clickable { onDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            Text("×", color = Color.White, fontWeight = FontWeight.Bold)
        }

        slots.forEachIndexed { idx, slot ->
            val angle = (2.0 * Math.PI * idx / slots.size) - Math.PI / 2.0
            val cx = state.anchorX + cos(angle).toFloat() * orbitRadiusPx - itemSizePx * 0.5f
            val cy = state.anchorY + sin(angle).toFloat() * orbitRadiusPx - itemSizePx * 0.5f

            Box(
                modifier = Modifier
                    .offset { IntOffset(cx.roundToInt(), cy.roundToInt()) }
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(GlassSurfaceDark)
                    .border(1.5.dp, ElectricViolet.copy(alpha = 0.7f), CircleShape)
                    .clickable {
                        if (slot.tool != null) {
                            onSelectBrush(slot.tool!!)
                        } else if (slot.actionId != null) {
                            onRadialAction(slot.actionId!!)
                        }
                        onDismiss()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = slot.labelRo,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}
