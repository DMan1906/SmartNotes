package com.smartnotes.tablet.pdf

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Abstraction for native high-resolution PDF page rendering.
 * Backed by Android's native PDFium-based [PdfRenderer] out of the box,
 * cleanly swappable with custom MuPDF/PDFium native bindings if desired.
 */
interface NativePdfPageRenderer : AutoCloseable {
    val pageCount: Int
    fun renderPage(pageIndex: Int, scale: Float = 2.0f): Bitmap
}

class AndroidPdfiumRenderer(pdfFile: File) : NativePdfPageRenderer {
    private val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)

    override val pageCount: Int
        get() = renderer.pageCount

    override fun renderPage(pageIndex: Int, scale: Float): Bitmap {
        renderer.openPage(pageIndex).use { page ->
            val width = (page.width * scale).toInt().coerceAtLeast(1)
            val height = (page.height * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        }
    }

    override fun close() {
        renderer.close()
        pfd.close()
    }
}
