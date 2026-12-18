package com.smartnotes.tablet.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.CameraViewport
import com.smartnotes.engine.spatial.MinimapCalculator
import com.smartnotes.tablet.ui.theme.ElectricViolet
import com.smartnotes.tablet.ui.theme.GlassSurfaceDark

/**
 * Interactive Endless Canvas Minimap:
 * Displays world content extent + live camera viewport indicator.
 * Tapping or dragging anywhere inside the Minimap pans the Endless Canvas smoothly.
 */
@Composable
fun InteractiveMinimapOverlay(
    contentBounds: BoundingBox?,
    viewport: CameraViewport,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    onJumpToNormalized: (normX: Float, normY: Float, worldBounds: BoundingBox) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visibleWorld = viewport.visibleWorldBounds(viewportWidthPx, viewportHeightPx)
    val projection = MinimapCalculator.calculate(contentBounds, visibleWorld)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(GlassSurfaceDark)
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
            .padding(8.dp),
    ) {
        Text(
            text = "Minimap • ${(viewport.zoom * 100).toInt()}%",
            color = Color(0xFF94A3B8),
            fontSize = 10.sp,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Box(
            modifier = Modifier
                .size(width = 160.dp, height = 104.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF0D0E12))
                .pointerInput(projection.worldBounds) {
                    detectTapGestures { offset ->
                        val nx = (offset.x / size.width).coerceIn(0f, 1f)
                        val ny = (offset.y / size.height).coerceIn(0f, 1f)
                        onJumpToNormalized(nx, ny, projection.worldBounds)
                    }
                }
                .pointerInput(projection.worldBounds) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        val nx = (change.position.x / size.width).coerceIn(0f, 1f)
                        val ny = (change.position.y / size.height).coerceIn(0f, 1f)
                        onJumpToNormalized(nx, ny, projection.worldBounds)
                    }
                },
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                val world = projection.worldBounds
                val ww = world.width.coerceAtLeast(1f)
                val wh = world.height.coerceAtLeast(1f)

                // Draw content footprint if strokes exist
                if (contentBounds != null) {
                    val cx0 = ((contentBounds.minX - world.minX) / ww) * w
                    val cy0 = ((contentBounds.minY - world.minY) / wh) * h
                    val cw = ((contentBounds.width) / ww) * w
                    val ch = ((contentBounds.height) / wh) * h
                    drawRect(
                        color = Color(0x5594A3B8),
                        topLeft = Offset(cx0, cy0),
                        size = Size(cw.coerceAtLeast(6f), ch.coerceAtLeast(6f)),
                    )
                }

                // Draw active viewport rectangle
                val vp = projection.viewportNormalizedRect
                drawRect(
                    color = ElectricViolet.copy(alpha = 0.22f),
                    topLeft = Offset(vp.minX * w, vp.minY * h),
                    size = Size((vp.width * w).coerceAtLeast(10f), (vp.height * h).coerceAtLeast(10f)),
                )
                drawRect(
                    color = ElectricViolet,
                    topLeft = Offset(vp.minX * w, vp.minY * h),
                    size = Size((vp.width * w).coerceAtLeast(10f), (vp.height * h).coerceAtLeast(10f)),
                    style = Stroke(width = 2f),
                )
            }
        }
    }
}
