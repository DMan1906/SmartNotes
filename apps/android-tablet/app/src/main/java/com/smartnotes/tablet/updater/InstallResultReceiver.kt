package com.smartnotes.tablet.updater

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

sealed interface InstallSessionEvent {
    data class UserConfirmationLaunched(val sessionId: Int) : InstallSessionEvent
    data class Success(val sessionId: Int) : InstallSessionEvent
    data class Failure(
        val statusCode: Int,
        val statusLabel: String,
        val message: String,
    ) : InstallSessionEvent
}

object PackageInstallEventBus {
    private val _events = MutableSharedFlow<InstallSessionEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<InstallSessionEvent> = _events.asSharedFlow()

    fun emit(event: InstallSessionEvent) {
        _events.tryEmit(event)
    }
}

/**
 * Explicit BroadcastReceiver for `PackageInstaller.Session` commit results on Android 10–16 / HyperOS.
 * Registered strictly in the `github` flavor Manifest with `android:exported="false"`.
 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val rawMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching {
                        context.startActivity(confirmIntent)
                        PackageInstallEventBus.emit(InstallSessionEvent.UserConfirmationLaunched(sessionId))
                    }.onFailure { err ->
                        PackageInstallEventBus.emit(
                            InstallSessionEvent.Failure(
                                statusCode = status,
                                statusLabel = "CONFIRM_LAUNCH_ERROR",
                                message = "Nu s-a putut deschide dialogul de confirmare sistem: ${err.message}",
                            ),
                        )
                    }
                } else {
                    PackageInstallEventBus.emit(
                        InstallSessionEvent.Failure(
                            statusCode = status,
                            statusLabel = "MISSING_CONFIRM_INTENT",
                            message = "Sistemul a cerut confirmare, dar EXTRA_INTENT lipsește.",
                        ),
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                // Clean cached update APK on successful installation
                runCatching {
                    File(context.cacheDir, "updates").listFiles()?.forEach { it.delete() }
                }
                PackageInstallEventBus.emit(InstallSessionEvent.Success(sessionId))
            }

            else -> {
                val (label, friendly) = mapStatusError(status, rawMsg)
                PackageInstallEventBus.emit(
                    InstallSessionEvent.Failure(
                        statusCode = status,
                        statusLabel = label,
                        message = friendly,
                    ),
                )
            }
        }
    }

    companion object {
        fun mapStatusError(status: Int, rawMsg: String): Pair<String, String> {
            val suffix = if (rawMsg.isNotBlank()) " ($rawMsg)" else ""
            return when (status) {
                PackageInstaller.STATUS_FAILURE_CONFLICT ->
                    "STATUS_FAILURE_CONFLICT" to
                        "Conflict de semnătură sau versiune cu aplicația instalată. Dezinstalează versiunea veche dacă provine din alt keystore.$suffix"
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                    "STATUS_FAILURE_INCOMPATIBLE" to
                        "APK incompatibil cu dispozitivul sau versiunea Android/ABI.$suffix"
                PackageInstaller.STATUS_FAILURE_INVALID ->
                    "STATUS_FAILURE_INVALID" to
                        "Pachetul APK este invalid sau corupt.$suffix"
                PackageInstaller.STATUS_FAILURE_STORAGE ->
                    "STATUS_FAILURE_STORAGE" to
                        "Spațiu insuficient pe dispozitiv pentru instalare.$suffix"
                PackageInstaller.STATUS_FAILURE_BLOCKED ->
                    "STATUS_FAILURE_BLOCKED" to
                        "Instalarea a fost blocată de sistem / HyperOS Security.$suffix"
                PackageInstaller.STATUS_FAILURE_ABORTED ->
                    "STATUS_FAILURE_ABORTED" to
                        "Instalarea a fost anulată de utilizator sau sistem.$suffix"
                else ->
                    "STATUS_FAILURE_$status" to
                        "Instalarea a eșuat (cod $status).$suffix"
            }
        }
    }
}
