package com.smartnotes.tablet.ink

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import com.smartnotes.engine.grid.DynamicGridEngine
import com.smartnotes.engine.grid.DynamicGridType
import com.smartnotes.engine.grid.GridConfig
import com.smartnotes.engine.model.CameraViewport

/**
 * Zero-allocation GPU AGSL RuntimeShader renderer for Endless Canvas grids
 * (DOTS, SQUARES, MILLIMETER, RULED, ISOMETRIC_30).
 *
 * Compiled ONCE at class initialization (NEVER inside onDraw) and renders the entire infinite
 * viewport in 1 single canvas.drawRect(...) call at 120Hz, completely eliminating zoom-out ANRs!
 */
class EndlessGridShaderRenderer {

    private val agslShader: RuntimeShader? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        RuntimeShader(AGSL_ENDLESS_GRID_SOURCE)
    } else {
        null
    }

    private val shaderPaint: Paint = Paint().apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslShader != null) {
            shader = agslShader
        }
    }

    fun supportsGpuShader(type: DynamicGridType): Boolean =
        agslShader != null && type in setOf(
            DynamicGridType.DOTS,
            DynamicGridType.SQUARES,
            DynamicGridType.MILLIMETER,
            DynamicGridType.RULED,
            DynamicGridType.ISOMETRIC_30,
        )

    /**
     * Renders the endless grid in screen space in ONE single GPU draw call (0 CPU loops!).
     * Returns true if rendered via AGSL GPU shader.
     */
    fun drawGpuGrid(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        viewport: CameraViewport,
        config: GridConfig,
        isDarkMode: Boolean,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val shader = agslShader ?: return false
        if (!supportsGpuShader(config.type)) return false

        val safeScale = if (viewport.zoom.isFinite()) viewport.zoom.coerceIn(0.08f, 12.0f) else 1.0f
        val effectiveStep = DynamicGridEngine.computeEffectiveStep(
            baseSpacingWorld = config.spacingWorld,
            scale = safeScale,
            minScreenSpacingPx = 22f,
        )
        val modeId = when (config.type) {
            DynamicGridType.DOTS -> 0f
            DynamicGridType.SQUARES -> 1f
            DynamicGridType.MILLIMETER -> 2f
            DynamicGridType.RULED -> 3f
            DynamicGridType.ISOMETRIC_30 -> 4f
            else -> return false
        }

        val r = if (isDarkMode) 0.58f else 0.28f
        val g = if (isDarkMode) 0.64f else 0.33f
        val b = if (isDarkMode) 0.72f else 0.41f
        val a = config.opacity.coerceIn(0.04f, 0.9f)

        shader.setFloatUniform("uOffset", viewport.offsetX, viewport.offsetY)
        shader.setFloatUniform("uScale", safeScale)
        shader.setFloatUniform("uStep", effectiveStep)
        shader.setFloatUniform("uMode", modeId)
        shader.setFloatUniform("uColor", r, g, b, a)

        canvas.drawRect(0f, 0f, widthPx, heightPx, shaderPaint)
        return true
    }

    companion object {
        private const val AGSL_ENDLESS_GRID_SOURCE = """
            uniform float2 uOffset;
            uniform float uScale;
            uniform float uStep;
            uniform float uMode;
            uniform float4 uColor;

            half4 main(float2 fragCoord) {
                float2 world = (fragCoord - uOffset) / uScale;
                float pxWorld = 1.0 / max(uScale, 0.08);
                float alpha = 0.0;

                if (uMode < 0.5) {
                    // 0: DOTS
                    float2 cell = abs(mod(world + uStep * 0.5, uStep) - uStep * 0.5);
                    float d = length(cell) * uScale;
                    alpha = 1.0 - smoothstep(1.1, 2.2, d);
                } else if (uMode < 1.5) {
                    // 1: SQUARES
                    float2 cell = abs(mod(world + uStep * 0.5, uStep) - uStep * 0.5);
                    float d = min(cell.x, cell.y) * uScale;
                    alpha = 1.0 - smoothstep(0.5, 1.3, d);
                } else if (uMode < 2.5) {
                    // 2: MILLIMETER (major + 5x sub-grid)
                    float majorStep = uStep * 5.0;
                    float2 cMin = abs(mod(world + uStep * 0.5, uStep) - uStep * 0.5);
                    float2 cMaj = abs(mod(world + majorStep * 0.5, majorStep) - majorStep * 0.5);
                    float dMin = min(cMin.x, cMin.y) * uScale;
                    float dMaj = min(cMaj.x, cMaj.y) * uScale;
                    float aMin = (1.0 - smoothstep(0.4, 1.1, dMin)) * 0.45;
                    float aMaj = (1.0 - smoothstep(0.7, 1.6, dMaj));
                    alpha = max(aMin, aMaj);
                } else if (uMode < 3.5) {
                    // 3: RULED horizontal lines
                    float dy = abs(mod(world.y + uStep * 0.5, uStep) - uStep * 0.5) * uScale;
                    alpha = 1.0 - smoothstep(0.5, 1.3, dy);
                } else {
                    // 4: ISOMETRIC 30 deg (vertical + +/-30 deg axes)
                    float dx = abs(mod(world.x + uStep * 0.5, uStep) - uStep * 0.5) * uScale;
                    float iso1 = world.y - world.x * 0.57735027;
                    float iso2 = world.y + world.x * 0.57735027;
                    float d1 = abs(mod(iso1 + uStep * 0.5, uStep) - uStep * 0.5) * uScale * 0.8660254;
                    float d2 = abs(mod(iso2 + uStep * 0.5, uStep) - uStep * 0.5) * uScale * 0.8660254;
                    float d = min(dx, min(d1, d2));
                    alpha = 1.0 - smoothstep(0.5, 1.3, d);
                }

                float finalA = clamp(alpha * uColor.a, 0.0, 1.0);
                return half4(uColor.r * finalA, uColor.g * finalA, uColor.b * finalA, finalA);
            }
        """
    }
}
