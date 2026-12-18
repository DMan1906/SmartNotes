package com.smartnotes.tablet.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.VectorStroke
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/**
 * Generates real persistent PNG thumbnails for every Notebook, Sketch, and Drawing document
 * so the Library Dashboard displays live visual previews across app restarts.
 */
object ThumbnailGenerator {

    fun generateAndSave(
        context: Context,
        documentId: String,
        mode: DocumentMode,
        coverColorHex: String,
        strokes: List<VectorStroke>,
    ): String {
        val width = 360
        val height = 240
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Background aesthetic per mode
        canvas.drawColor(0xFF13151E.toInt())

        // Accent header ribbon for Notebook cover
        if (mode == DocumentMode.NOTEBOOK) {
            val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorMath.hexToArgbInt(coverColorHex)
            }
            canvas.drawRect(0f, 0f, 18f, height.toFloat(), ribbonPaint)

            // Crisp page silhouette
            val pagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF1B1E2B.toInt()
            }
            canvas.drawRoundRect(56f, 16f, width - 38f, height - 16f, 10f, 10f, pagePaint)
        } else {
            // Subtle dot grid preview for Endless Canvas
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x3394A3B8
            }
            var gx = 24f
            while (gx < width) {
                var gy = 24f
                while (gy < height) {
                    canvas.drawCircle(gx, gy, 1.3f, dotPaint)
                    gy += 24f
                }
                gx += 24f
            }
        }

        if (strokes.isNotEmpty()) {
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (s in strokes) {
                if (s.bbox.minX < minX) minX = s.bbox.minX
                if (s.bbox.minY < minY) minY = s.bbox.minY
                if (s.bbox.maxX > maxX) maxX = s.bbox.maxX
                if (s.bbox.maxY > maxY) maxY = s.bbox.maxY
            }
            val contentW = (maxX - minX).coerceAtLeast(120f)
            val contentH = (maxY - minY).coerceAtLeast(120f)
            val pad = 28f
            val scale = min((width - pad * 2) / contentW, (height - pad * 2) / contentH)
            val offsetX = (width - contentW * scale) * 0.5f - minX * scale
            val offsetY = (height - contentH * scale) * 0.5f - minY * scale

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val path = Path()
            for (s in strokes.takeLast(250)) {
                if (s.points.isEmpty()) continue
                paint.color = ColorMath.hexToArgbInt(s.color)
                paint.strokeWidth = (s.baseWidth * scale).coerceIn(1.2f, 6f)
                path.reset()
                path.moveTo(s.points[0].x * scale + offsetX, s.points[0].y * scale + offsetY)
                for (i in 1 until s.points.size) {
                    path.lineTo(s.points[i].x * scale + offsetX, s.points[i].y * scale + offsetY)
                }
                canvas.drawPath(path, paint)
            }
        }

        val dir = File(context.filesDir, "thumbnails").apply { mkdirs() }
        val file = File(dir, "$documentId.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
        }
        bitmap.recycle()
        return file.absolutePath
    }
}
