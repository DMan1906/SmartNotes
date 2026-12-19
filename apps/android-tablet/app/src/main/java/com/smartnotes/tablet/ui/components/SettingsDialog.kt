package com.smartnotes.tablet.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.smartnotes.engine.profile.FormFactorOverride
import com.smartnotes.engine.stylus.FingerInputMode
import com.smartnotes.engine.stylus.FocusPenSettings
import com.smartnotes.engine.stylus.HyperOsDiagnosticSnapshot
import com.smartnotes.engine.stylus.SlideGestureTarget
import com.smartnotes.tablet.BuildConfig
import com.smartnotes.tablet.R
import com.smartnotes.tablet.ink.FocusPenGestureManager
import com.smartnotes.tablet.ink.FocusPenGestureSlot
import com.smartnotes.tablet.ink.FocusPenMappedAction
import com.smartnotes.tablet.ink.HardwareStylusBus
import com.smartnotes.tablet.sync.CloudAccountUiState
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
    cloudAccount: CloudAccountUiState = CloudAccountUiState(),
    formFactorOverride: FormFactorOverride = FormFactorOverride.AUTO,
    gestureManager: FocusPenGestureManager,
    appUpdateState: AppUpdateUiState,
    onCheckForUpdate: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    onUpdatePenSettings: (FocusPenSettings) -> Unit,
    onToggleShapeSnap: (Boolean) -> Unit,
    onToggleScribbleToErase: (Boolean) -> Unit,
    onTogglePerfHud: (Boolean) -> Unit,
    onUpdateSyncUrl: (String) -> Unit,
    onTestCloudConnection: () -> Unit = {},
    onLoginCloudAccount: (String, String) -> Unit = { _, _ -> },
    onRegisterCloudAccount: (String, String, String) -> Unit = { _, _, _ -> },
    onLogoutCloudAccount: () -> Unit = {},
    onForceCloudSyncNow: () -> Unit = {},
    onSelectFormFactorOverride: (FormFactorOverride) -> Unit = {},
    onToggleDarkMode: () -> Unit,
    onTextInputFocusChanged: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val recorderState by gestureManager.state.collectAsState()
    val detectedDevices by HardwareStylusBus.detectedDevices.collectAsState()
    val rawEvents by HardwareStylusBus.recentEvents.collectAsState()

    Dialog(onDismissRequest = {
        gestureManager.cancelRecording()
        onTextInputFocusChanged(false)
        onDismiss()
    }) {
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_brand_logo),
                        contentDescription = "Smart Notes Logo",
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                    Column {
                        Text(
                            text = "${stringResource(R.string.nav_settings)} — Smart Notes",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}) • Xiaomi Pad 8 Pro / Phone",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                        )
                    }
                }

                // Adaptive Device Form Factor Override (Phone vs Tablet testing)
                Text("Mod Interfață (Telefon vs. Tabletă)", color = Color(0xFF94A3B8), fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FormFactorOverride.entries.forEach { mode ->
                        FilterChip(
                            selected = formFactorOverride == mode,
                            onClick = { onSelectFormFactorOverride(mode) },
                            label = { Text(mode.labelRo, fontSize = 11.sp) },
                        )
                    }
                }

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

                // Focus Pen Pro Barrel Slide default target
                Text("Focus Pen Pro — Slide pe corpul pixului (implicit)", color = Color(0xFF94A3B8), fontSize = 12.sp)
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

                // =========================================================================
                // CALIBRARE & GESTURI FOCUS PEN PRO (HYPEROS / ANDROID 14+ HARDWARE BUS)
                // =========================================================================
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF0D0E12))
                        .border(1.dp, ElectricViolet.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Calibrare & Gesturi Focus Pen Pro (HyperOS)",
                            color = ElectricViolet,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { gestureManager.resetDefaults() }) {
                            Text("Reset", color = Color(0xFF94A3B8), fontSize = 10.sp)
                        }
                    }

                    // SECȚIUNEA 1 — Dispozitive Detectate (InputDevice live)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("1. Dispozitive Detectate (${detectedDevices.size})", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "↻ Reîmprospătează",
                            color = Color(0xFF38BDF8),
                            fontSize = 10.sp,
                            modifier = Modifier.clickable { HardwareStylusBus.refreshDetectedDevices(context) },
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF14161F))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (detectedDevices.isEmpty()) {
                            Text("Niciun stylus sau dispozitiv HID extern detectat încă.", color = Color(0xFF94A3B8), fontSize = 10.sp)
                        } else {
                            detectedDevices.take(6).forEach { dev ->
                                Text(
                                    text = "${if (dev.isStylus) "✒️" else "⌨️"} ${dev.name} [${dev.sourcesLabel}]",
                                    color = if (dev.isStylus) Color(0xFF34D399) else Color(0xFFCBD5E1),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }

                    // SECȚIUNEA 2 — Raw Event Stream (Live Monitor din HardwareStylusBus — ultimele 15 evenimente)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("2. Raw Event Stream (Live — ultimele 15)", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        if (rawEvents.isNotEmpty()) {
                            Text(
                                "Curăță",
                                color = Color(0xFFF87171),
                                fontSize = 10.sp,
                                modifier = Modifier.clickable { HardwareStylusBus.clearRecentEvents() },
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF07080B))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (rawEvents.isEmpty()) {
                            Text(
                                "Atinge, apasă butoanele sau fă swipe/pinch pe Focus Pen Pro — evenimentele brute apar instant aici.",
                                color = Color(0xFF64748B),
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        } else {
                            rawEvents.take(15).forEach { ev ->
                                Text(
                                    text = ev.formattedLine,
                                    color = if (ev.isHoverOnly) Color(0xFF38BDF8) else Color(0xFF34D399),
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }

                    // SECȚIUNEA 3 — Gesture Recorder (Mapare Reală cu Listening 5s + Acțiune per gest)
                    Text("3. Gesture Recorder (Mapare Reală)", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    recorderState.statusHint?.let { hint ->
                        Text(
                            text = hint,
                            color = if (recorderState.recordingSlot != null) Color(0xFF34D399) else Color(0xFFFBBF24),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    FocusPenGestureSlot.entries.forEach { slot ->
                        val binding = recorderState.bindings.bindingFor(slot)
                        val isRec = recorderState.recordingSlot == slot
                        var actionMenuOpen by remember(slot) { mutableStateOf(false) }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isRec) ElectricViolet.copy(alpha = 0.16f) else Color(0xFF14161F))
                                .border(
                                    1.dp,
                                    if (isRec) Color(0xFF34D399) else Color.White.copy(alpha = 0.06f),
                                    RoundedCornerShape(10.dp),
                                )
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(slot.labelRo, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        binding.signature.displayLabel(),
                                        color = Color(0xFF94A3B8),
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (isRec) gestureManager.cancelRecording() else gestureManager.startRecording(slot)
                                    },
                                ) {
                                    Text(
                                        if (isRec) "Listening (${recorderState.recordingRemainingSec}s)..." else "Înregistrează gest",
                                        fontSize = 10.sp,
                                        color = if (isRec) Color(0xFF34D399) else Color.White,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Acțiune asociată:", color = Color(0xFF94A3B8), fontSize = 10.sp)
                                Box {
                                    FilterChip(
                                        selected = true,
                                        onClick = { actionMenuOpen = true },
                                        label = { Text("${binding.action.labelRo} ▾", fontSize = 10.sp) },
                                    )
                                    DropdownMenu(expanded = actionMenuOpen, onDismissRequest = { actionMenuOpen = false }) {
                                        FocusPenMappedAction.entries.forEach { act ->
                                            DropdownMenuItem(
                                                text = { Text(act.labelRo, fontSize = 12.sp) },
                                                onClick = {
                                                    actionMenuOpen = false
                                                    gestureManager.setSlotAction(slot, act)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // SECȚIUNEA 4 — Avertizare & Ajutor HyperOS
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x26FBBF24))
                            .border(1.dp, Color(0x66FBBF24), RoundedCornerShape(8.dp))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text("4. Avertizare HyperOS (Xiaomi Pad 8 Pro)", color = Color(0xFFFBBF24), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Dacă un gest de pe Focus Pen Pro declanșează o acțiune globală HyperOS (ex. screenshot sau deschidere Mi Canvas) și nu apare deloc în Raw Event Stream, dezactivează scurtătura de sistem din: Setări Tabletă → Stylus și tastatură.",
                            color = Color(0xFFE2E8F0),
                            fontSize = 10.sp,
                        )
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

                // =========================================================================
                // CLOUD & SYNC (DOKPLOY HTTPS/WSS + CONT UNIC MULTI-DEVICE)
                // =========================================================================
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0D0E12))
                        .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    var emailInput by remember { mutableStateOf(cloudAccount.user?.email ?: "") }
                    var passInput by remember { mutableStateOf("") }
                    var nameInput by remember { mutableStateOf("") }
                    var registerMode by remember { mutableStateOf(false) }

                    Text(
                        text = "Cloud & Sync (Dokploy HTTPS / WSS)",
                        color = Color(0xFF38BDF8),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    OutlinedTextField(
                        value = syncBackendUrl,
                        onValueChange = onUpdateSyncUrl,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { onTextInputFocusChanged(it.isFocused) },
                        singleLine = true,
                        label = { Text("Server URL (ex: https://api.domeniul-tau.ro)", fontSize = 11.sp) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onTestCloudConnection,
                            enabled = !cloudAccount.isTestingConnection,
                        ) {
                            Text(
                                if (cloudAccount.isTestingConnection) "Se testează..." else "Testează conexiunea",
                                fontSize = 11.sp,
                                color = Color.White,
                            )
                        }
                        if (cloudAccount.isLoggedIn) {
                            Button(
                                onClick = onForceCloudSyncNow,
                                enabled = !cloudAccount.isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                            ) {
                                Text("Forțează Sync acum", fontSize = 11.sp)
                            }
                        }
                    }
                    Text(
                        text = cloudAccount.connectionStatus,
                        color = when (cloudAccount.connectionHealthy) {
                            true -> Color(0xFF34D399)
                            false -> Color(0xFFF87171)
                            null -> Color(0xFF94A3B8)
                        },
                        fontSize = 11.sp,
                    )

                    if (cloudAccount.isLoggedIn && cloudAccount.user != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Cont conectat: ${cloudAccount.user.displayName.ifBlank { cloudAccount.user.email }}",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(cloudAccount.syncStatusText, color = Color(0xFF94A3B8), fontSize = 10.sp)
                            }
                            TextButton(onClick = onLogoutCloudAccount) {
                                Text("Deconectare", color = Color(0xFFF87171), fontSize = 11.sp)
                            }
                        }
                    } else {
                        if (registerMode) {
                            OutlinedTextField(
                                value = nameInput,
                                onValueChange = { nameInput = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { onTextInputFocusChanged(it.isFocused) },
                                singleLine = true,
                                label = { Text("Nume afișat", fontSize = 11.sp) },
                            )
                        }
                        OutlinedTextField(
                            value = emailInput,
                            onValueChange = { emailInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { onTextInputFocusChanged(it.isFocused) },
                            singleLine = true,
                            label = { Text("Email cont unic (Telefon + Tabletă + Web)", fontSize = 11.sp) },
                        )
                        OutlinedTextField(
                            value = passInput,
                            onValueChange = { passInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { onTextInputFocusChanged(it.isFocused) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            label = { Text("Parolă", fontSize = 11.sp) },
                        )
                        cloudAccount.authError?.let { err ->
                            Text(err, color = Color(0xFFF87171), fontSize = 11.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (registerMode) {
                                        onRegisterCloudAccount(emailInput, passInput, nameInput)
                                    } else {
                                        onLoginCloudAccount(emailInput, passInput)
                                    }
                                },
                                enabled = !cloudAccount.isBusy && emailInput.isNotBlank() && passInput.length >= 6,
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                            ) {
                                Text(
                                    if (registerMode) "Creează cont" else "Autentifică-te",
                                    fontSize = 11.sp,
                                )
                            }
                            TextButton(onClick = { registerMode = !registerMode }) {
                                Text(
                                    if (registerMode) "Ai deja cont? Login" else "Cont nou",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }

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

                Button(
                    onClick = {
                        gestureManager.cancelRecording()
                        onTextInputFocusChanged(false)
                        onDismiss()
                    },
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text("Închide")
                }
            }
        }
    }
}
