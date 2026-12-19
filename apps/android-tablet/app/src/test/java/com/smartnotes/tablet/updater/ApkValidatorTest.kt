package com.smartnotes.tablet.updater

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream

class ApkValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun rejectsHtmlErrorPageAsNonZip() {
        val fakeApk = tempFolder.newFile("error.apk")
        fakeApk.writeText("<!DOCTYPE html><html><body>404 Not Found</body></html>")

        val res = ApkValidator.validateBinaryFormat(fakeApk)
        assertTrue("Expected Invalid for HTML payload", res is BinaryCheckResult.Invalid)
        val invalid = res as BinaryCheckResult.Invalid
        assertTrue(invalid.detail.contains("HTML", ignoreCase = true))
    }

    @Test
    fun rejectsJsonErrorPayloadAsNonZip() {
        val fakeApk = tempFolder.newFile("json_error.apk")
        fakeApk.writeText("""{"message":"Not Found","documentation_url":"https://docs.github.com"}""")

        val res = ApkValidator.validateBinaryFormat(fakeApk)
        assertTrue("Expected Invalid for JSON payload", res is BinaryCheckResult.Invalid)
        val invalid = res as BinaryCheckResult.Invalid
        assertTrue(invalid.detail.contains("JSON", ignoreCase = true))
    }

    @Test
    fun rejectsTruncatedZipUnder1Mb() {
        val smallZip = tempFolder.newFile("tiny.apk")
        FileOutputStream(smallZip).use { fos ->
            fos.write(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
            fos.write(ByteArray(1024))
        }

        val res = ApkValidator.validateBinaryFormat(smallZip)
        assertTrue("Expected Invalid for ZIP smaller than 1MB", res is BinaryCheckResult.Invalid)
        assertTrue((res as BinaryCheckResult.Invalid).reason.contains("incomplet", ignoreCase = true))
    }

    @Test
    fun acceptsValidZipLargerThan1Mb() {
        val validZip = tempFolder.newFile("valid_release.apk")
        FileOutputStream(validZip).use { fos ->
            fos.write(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
            fos.write(ByteArray(1_100_000))
        }

        val res = ApkValidator.validateBinaryFormat(validZip)
        assertTrue("Expected ValidZip for >1MB PK\\x03\\x04 file", res is BinaryCheckResult.ValidZip)
        assertTrue((res as BinaryCheckResult.ValidZip).sizeBytes > 1_000_000L)
    }

    @Test
    fun rejectsMissingFile() {
        val missing = File(tempFolder.root, "does-not-exist.apk")
        val res = ApkValidator.validateBinaryFormat(missing)
        assertTrue(res is BinaryCheckResult.Invalid)
    }
}
