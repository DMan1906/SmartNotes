package com.smartnotes.tablet.updater

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

sealed interface BinaryCheckResult {
    data class ValidZip(val sizeBytes: Long) : BinaryCheckResult
    data class Invalid(val reason: String, val detail: String) : BinaryCheckResult
}

sealed interface ApkValidationResult {
    data class Valid(
        val packageName: String,
        val versionCode: Long,
        val versionName: String,
        val signerSha256: Set<String>,
    ) : ApkValidationResult

    data class Invalid(
        val errorTitle: String,
        val errorMessage: String,
        val isSignatureMismatch: Boolean = false,
    ) : ApkValidationResult
}

/**
 * Strict Pre-Install APK Validator (Android 14–16 / HyperOS safe):
 * 1. Binary integrity: exists, > 1 MB, exact ZIP magic bytes `0x50 0x4B 0x03 0x04` (anti-HTML/JSON).
 * 2. Package archive inspection via `PackageManager.getPackageArchiveInfo`:
 *    - Valid APK (non-null)
 *    - Exact `packageName == context.packageName`
 *    - Strictly newer `longVersionCode > installedVersionCode`
 * 3. Signing certificate SHA-256 match (`GET_SIGNING_CERTIFICATES`) against installed app.
 */
object ApkValidator {
    const val MIN_VALID_APK_SIZE_BYTES: Long = 1_000_000L
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    /**
     * Pure JVM-testable binary format check (size > 1 MB + ZIP local-file-header magic bytes).
     */
    fun validateBinaryFormat(
        apkFile: File,
        minSizeBytes: Long = MIN_VALID_APK_SIZE_BYTES,
    ): BinaryCheckResult {
        if (!apkFile.exists() || !apkFile.isFile) {
            return BinaryCheckResult.Invalid(
                reason = "Fișierul APK lipsește",
                detail = "Fișierul descărcat nu a fost găsit la ${apkFile.absolutePath}.",
            )
        }
        val size = apkFile.length()
        val header = ByteArray(64)
        val readCount = runCatching {
            FileInputStream(apkFile).use { it.read(header) }
        }.getOrDefault(0)

        if (readCount < 4) {
            return BinaryCheckResult.Invalid(
                reason = "Fișier APK gol sau corupt",
                detail = "Fișierul descărcat are doar $size bytes.",
            )
        }

        val isZip = header[0] == ZIP_MAGIC[0] &&
            header[1] == ZIP_MAGIC[1] &&
            header[2] == ZIP_MAGIC[2] &&
            header[3] == ZIP_MAGIC[3]

        if (!isZip) {
            val preview = String(header, 0, readCount.coerceAtMost(48), Charsets.UTF_8)
                .replace(Regex("[\\r\\n]+"), " ")
                .trim()
            val detectedKind = when {
                preview.startsWith("<!", ignoreCase = true) || preview.startsWith("<html", ignoreCase = true) ->
                    "pagină HTML (redirect GitHub / eroare rețea)"
                preview.startsWith("{") || preview.startsWith("[") ->
                    "răspuns JSON (verifică repo privat / header Accept: application/octet-stream)"
                else -> "fișier non-ZIP (${header.take(4).joinToString(" ") { "%02X".format(it) }})"
            }
            return BinaryCheckResult.Invalid(
                reason = "APK invalid (non-ZIP)",
                detail = "Fișierul descărcat nu este un APK valid (ZIP magic PK\\x03\\x04 lipsă) — detectat: $detectedKind.",
            )
        }

        if (size <= minSizeBytes) {
            return BinaryCheckResult.Invalid(
                reason = "Fișier APK incomplet",
                detail = "Dimensiunea descărcată (${size / 1024} KB) este sub pragul minim de 1 MB. Reîncearcă descărcarea.",
            )
        }

        return BinaryCheckResult.ValidZip(size)
    }

    /**
     * Complete pre-install check: binary format + archive metadata + versionCode + signing certificates.
     */
    fun validate(context: Context, apkFile: File): ApkValidationResult {
        when (val bin = validateBinaryFormat(apkFile)) {
            is BinaryCheckResult.Invalid -> {
                return ApkValidationResult.Invalid(
                    errorTitle = bin.reason,
                    errorMessage = bin.detail,
                )
            }
            is BinaryCheckResult.ValidZip -> Unit
        }

        val pm = context.packageManager
        val archiveInfo = getArchivePackageInfo(pm, apkFile.absolutePath)
            ?: return ApkValidationResult.Invalid(
                errorTitle = "Arhivă APK invalidă",
                errorMessage = "PackageManager nu a putut parsa APK-ul descărcat. Fișierul poate fi corupt sau incompatibil.",
            )

        // 2a. Verify exact packageName match
        if (archiveInfo.packageName != context.packageName) {
            return ApkValidationResult.Invalid(
                errorTitle = "Conflict de applicationId",
                errorMessage = "APK-ul aparține pachetului '${archiveInfo.packageName}', dar aplicația instalată este '${context.packageName}'.",
            )
        }

        // 2b. Verify strictly newer versionCode
        val installedInfo = getInstalledPackageInfo(pm, context.packageName)
        if (installedInfo != null) {
            val archiveCode = archiveInfo.longVersionCode
            val installedCode = installedInfo.longVersionCode
            if (archiveCode <= installedCode) {
                return ApkValidationResult.Invalid(
                    errorTitle = "Versiune egală sau mai veche",
                    errorMessage = "Versiunea descărcată are versionCode $archiveCode <= versiunea instalată $installedCode (v${installedInfo.versionName ?: "?"}).",
                )
            }

            // 3. Verify signing certificate match (prevents silent HyperOS / Android conflict failure!)
            val archiveSigners = extractSignerDigests(archiveInfo)
            val installedSigners = extractSignerDigests(installedInfo)
            if (archiveSigners.isNotEmpty() && installedSigners.isNotEmpty() &&
                archiveSigners.intersect(installedSigners).isEmpty()
            ) {
                return ApkValidationResult.Invalid(
                    errorTitle = "Semnătură APK incompatibilă",
                    errorMessage = "Semnătura APK-ului diferă de versiunea instalată (Debug vs. Release). Dezinstalează versiunea curentă sau semnează ambele cu același keystore.",
                    isSignatureMismatch = true,
                )
            }
        }

        return ApkValidationResult.Valid(
            packageName = archiveInfo.packageName,
            versionCode = archiveInfo.longVersionCode,
            versionName = archiveInfo.versionName ?: "?",
            signerSha256 = extractSignerDigests(archiveInfo),
        )
    }

    private fun getArchivePackageInfo(pm: PackageManager, apkPath: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkPath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
        }
    }

    private fun getInstalledPackageInfo(pm: PackageManager, packageName: String): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        }.getOrNull()
    }

    private fun extractSignerDigests(pkg: PackageInfo): Set<String> {
        val signingInfo: SigningInfo = pkg.signingInfo ?: return emptySet()
        val sigs = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        } ?: return emptySet()

        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }
}
