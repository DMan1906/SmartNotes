package com.smartnotes.tablet.ui.components

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.smartnotes.engine.stylus.FingerInputMode
import com.smartnotes.engine.stylus.FocusPenSettings
import com.smartnotes.engine.stylus.HyperOsDiagnosticSnapshot
import com.smartnotes.engine.stylus.SlideGestureTarget
import com.smartnotes.tablet.BuildConfig
import com.smartnotes.tablet.R
import com.smartnotes.tablet.ink.FocusPenGestureManager
import com.smartnotes.tablet.ink.FocusPenGestureSlot
import com.smartnotes.tablet.ink.FocusPenMappedAction
import com.smartnotes.tablet.ui.AppUpdateUiState
import com.smartnotes.tablet.ui.theme.ElectricViolet

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkspaceSettingsDialog(
    penSettings: FocusPenSettings,
    diagnostics: HyperOsDiagnosticSnapshot,
    isDarkMode: Boolean,
    shapeSnapEnabled: Boolean,
    scribbleToEraseEnabled: Boolean,
    showPerfHud: Boolean,
    syncBackendUrl: String,
    gestureManager: FocusPenGestureManager,
    appUpdateState: AppUpdateUiState,
    onCheckForUpdate: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    onUpdatePenSettings: (FocusPenSettings) -> Unit,
    onToggleShapeSnap: (Boolean) -> Unit,
    onToggleScribbleToErase: (Boolean) -> Unit,
    onTogglePerfHud: (Boolean) -> Unit,
    onUpdateSyncUrl: (String) -> Unit,
    onToggleDarkMode: () -> Unit,
    onDismiss: () -> Unit,
) {
    val recorderState by gestureManager.state.collectAsState()

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .border(1.dp, ElectricViolet.copy(alpha = 0.4f), RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF161822),
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "${stringResource(R.string.nav_settings)} — Xiaomi Pad 8 Pro",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                Text(stringResource(R.string.finger_mode_title), color = Color(0xFF94A3B8), fontSize = 12.sp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        FingerInputMode.PAN_CANVAS to stringResource(R.string.finger_mode_pan),
                        FingerInputMode.STRICT_PALM_IGNORE to stringResource(R.string.finger_mode_strict),
                        FingerInputMode.DRAW_WITH_FINGER to stringResource(R.string.finger_mode_draw),
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = penSettings.fingerInputMode == mode,
                            onClick = { onUpdatePenSettings(penSettings.copy(fingerInputMode = mode)) },
                            label = { Text(label, fontSize = 11.sp) },
                        )
                    }
                }

                // Focus Pen Pro Barrel Slide & Double-Press Mapping
                Text("Focus Pen Pro — Slide pe corpul pixului", color = Color(0xFF94A3B8), fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        SlideGestureTarget.BRUSH_WIDTH to "Grosime",
                        SlideGestureTarget.OPACITY to "Opacitate",
                        SlideGestureTarget.ZOOM to "Zoom",
                    ).forEach { (target, lbl) ->
                        FilterChip(
                            selected = penSettings.slideTarget == target,
                            onClick = { onUpdatePenSettings(penSettings.copy(slideTarget = target)) },
                            label = { Text(lbl, fontSize = 11.sp) },
                        )
                    }
                }

                Text("Focus Pen Pro — Acțiune Double-Tap / Buton Principal", color = Color(0xFF94A3B8), fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FocusPenMappedAction.entries.forEach { act ->
                        FilterChip(
                            selected = recorderState.bindings.doubleTapAction == act,
                            onClick = { gestureManager.setDoubleTapAction(act) },
                            label = { Text(act.labelRo, fontSize = 11.sp) },
                        )
                    }
                }

                // Fix 5C: Interactive HyperOS Gesture Recorder ("Învață Gestul / Detectează gest")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0D0E12))
                        .border(1.dp, ElectricViolet.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "Calibrare & Înregistrare Gesturi Focus Pen Pro (HyperOS)",
                        color = ElectricViolet,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Apasă „Detectează gest” și execută gestul fizic pe pix pentru a salva automat KeyCode-ul HyperOS.",
                        color = Color(0xFF94A3B8),
                        fontSize = 10.sp,
                    )
                    val b = recorderState.bindings
                    listOf(
                        FocusPenGestureSlot.DOUBLE_TAP to b.doubleTapKeyCode,
                        FocusPenGestureSlot.SWIPE_UP to b.swipeUpKeyCode,
                        FocusPenGestureSlot.SWIPE_DOWN to b.swipeDownKeyCode,
                        FocusPenGestureSlot.PINCH to b.pinchKeyCode,
                    ).forEach { (slot, code) ->
                        val isRec = recorderState.recordingSlot == slot
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(slot.labelRo, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "KeyCode: $code (${KeyEvent.keyCodeToString(code)})",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 10.sp,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    if (isRec) gestureManager.cancelRecording() else gestureManager.startRecording(slot)
                                },
                            ) {
                                Text(
                                    if (isRec) "Aștept gest..." else "Detectează gest",
                                    fontSize = 10.sp,
                                    color = if (isRec) Color(0xFF34D399) else Color.White,
                                )
                            }
                        }
                    }

                    if (recorderState.rawEventLog.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text("Log evenimente brute HyperOS:", color = Color(0xFF94A3B8), fontSize = 10.sp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF07080B))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            recorderState.rawEventLog.take(6).forEach { line ->
                                Text(
                                    text = line,
                                    color = Color(0xFF34D399),
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Gentle Pinch → Meniu Radial", color = Color.White, fontSize = 12.sp)
                    Switch(
                        checked = penSettings.gentlePinchOpensRadialMenu,
                        onCheckedChange = { onUpdatePenSettings(penSettings.copy(gentlePinchOpensRadialMenu = it)) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Shape Snap (Hold 0.45s → Formă perfectă)", color = Color.White, fontSize = 12.sp)
                    Switch(checked = shapeSnapEnabled, onCheckedChange = onToggleShapeSnap)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Ștergere prin mâzgălire (Scribble-to-Erase — doar Caiet)", color = Color.White, fontSize = 12.sp)
                    Switch(checked = scribbleToEraseEnabled, onCheckedChange = onToggleScribbleToErase)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Performance HUD (FPS / Frame ms / Draw Calls)", color = Color.White, fontSize = 12.sp)
                    Switch(checked = showPerfHud, onCheckedChange = onTogglePerfHud)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Haptic Feedback (Snap & Radial)", color = Color.White, fontSize = 12.sp)
                    Switch(
                        checked = penSettings.hapticsEnabled,
                        onCheckedChange = { onUpdatePenSettings(penSettings.copy(hapticsEnabled = it)) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.canvas_rotation_lock), color = Color.White, fontSize = 12.sp)
                    Switch(
                        checked = penSettings.allowCanvasRotation,
                        onCheckedChange = { onUpdatePenSettings(penSettings.copy(allowCanvasRotation = it)) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Dark Mode (#0D0E12)", color = Color.White, fontSize = 12.sp)
                    Switch(checked = isDarkMode, onCheckedChange = { onToggleDarkMode() })
                }

                OutlinedTextField(
                    value = syncBackendUrl,
                    onValueChange = onUpdateSyncUrl,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Sync & AI Server URL", fontSize = 11.sp) },
                )

                // GitHub Releases Auto-Updater (compiled active ONLY in `github` flavor -> DMan1906/SmartNotes)
                if (appUpdateState.enabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0D0E12))
                            .border(1.dp, ElectricViolet.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Actualizări GitHub (${BuildConfig.GITHUB_REPO})",
                            color = ElectricViolet,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(appUpdateState.statusMessage, color = Color(0xFF94A3B8), fontSize = 11.sp)
                        if (appUpdateState.isDownloading) {
                            LinearProgressIndicator(
                                progress = { appUpdateState.downloadProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = ElectricViolet,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onCheckForUpdate,
                                enabled = !appUpdateState.isChecking && !appUpdateState.isDownloading,
                            ) {
                                Text(
                                    if (appUpdateState.isChecking) "Se verifică..." else "Verifică actualizări",
                                    fontSize = 11.sp,
                                    color = Color.White,
                                )
                            }

                            if (appUpdateState.availableUpdate != null || appUpdateState.downloadedApkPath != null) {
                                Button(
                                    onClick = onDownloadAndInstallUpdate,
                                    enabled = !appUpdateState.isDownloading,
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                                ) {
                                    Text(
                                        when {
                                            appUpdateState.isDownloading -> "Se descarcă..."
                                            appUpdateState.downloadedApkPath != null -> "Instalează APK"
                                            else -> "Descarcă & Instalează"
                                        },
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${stringResource(R.string.focus_pen_diagnostics)}: " +
                        "P=${diagnostics.pressureLevel16384}/16384 • " +
                        "Tilt=${"%.1f".format(diagnostics.tiltDegrees)}° • " +
                        "Roll=${"%.1f".format(diagnostics.barrelRollDegrees)}° • " +
                        "Gest=${diagnostics.lastGestureLabel}",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                )

                Button(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text("Închide")
                }
            }
        }
    }
}
