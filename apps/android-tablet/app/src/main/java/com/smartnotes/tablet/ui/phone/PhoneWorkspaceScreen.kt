package com.smartnotes.tablet.ui.phone

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.smartnotes.engine.math.OfflineMathEvaluator
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.profile.FormFactorOverride
import com.smartnotes.tablet.BuildConfig
import com.smartnotes.tablet.R
import com.smartnotes.tablet.data.local.DocumentEntity
import com.smartnotes.tablet.ink.JetpackInkCanvasView
import com.smartnotes.tablet.sync.CloudAccountUiState
import com.smartnotes.tablet.ui.AppUpdateUiState
import com.smartnotes.tablet.ui.WorkspaceUiState
import com.smartnotes.tablet.ui.WorkspaceViewModel
import com.smartnotes.tablet.ui.theme.ElectricViolet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PhoneTab(val label: String, val icon: String) {
    NOTES("Notițe", "📝"),
    SEARCH("Căutare", "🔍"),
    COMPANION("Companion", "📱"),
    ACCOUNT("Cont", "👤"),
}

/**
 * Dedicated One-Handed Phone Experience (`DeviceFormFactor.PHONE`, width < 600dp):
 * - 4-tab Bottom Navigation (`Notițe`, `Căutare`, `Companion`, `Cont / Setări`) + quick FAB
 * - Rich Text / Markdown & Interactive Checklist Note Editor (audio, camera drop, AI, offline Math)
 * - Safe Read-Only Pan & Zoom Viewer for Tablet Notebooks, Sketches & Drawings
 * - Unified Account & Dokploy Cloud Sync
 */
@Composable
fun PhoneWorkspaceRoot(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    onLaunchImportPicker: () -> Unit,
) {
    var activeTab by remember { mutableStateOf(PhoneTab.NOTES) }
    var showFabMenu by remember { mutableStateOf(false) }

    // If a document is open on the phone, show the dedicated Phone Note Editor OR Read-Only Tablet Viewer
    if (state.documentId != null && state.currentScreen == com.smartnotes.tablet.ui.AppScreen.EDITOR) {
        val activeDoc = state.activeDocuments.firstOrNull { it.id == state.documentId }
        val isTextNote = activeDoc?.tagsCsv?.contains("phone_note") == true ||
            (state.mode == DocumentMode.NOTEBOOK && viewModel.strokeRTree.size == 0 && !activeDoc?.ocrSearchText.isNullOrBlank())

        if (isTextNote) {
            PhoneMarkdownNoteEditor(
                title = state.documentTitle,
                body = activeDoc?.ocrSearchText.orEmpty(),
                isAudioRecording = state.isAudioRecording,
                onBack = viewModel::backToLibrary,
                onTitleChange = { newTitle ->
                    state.documentId?.let { viewModel.renameDocument(it, newTitle) }
                },
                onBodyChange = { newBody ->
                    state.documentId?.let { viewModel.savePhoneNoteBody(it, newBody) }
                },
                onToggleAudio = viewModel::toggleAudioRecording,
                onAttachPhoto = onLaunchImportPicker,
                onOpenAi = viewModel::toggleAiDialog,
                onTextFocusChanged = viewModel::setTextInputFocused,
            )
        } else {
            PhoneTabletCanvasViewer(
                state = state,
                viewModel = viewModel,
                onBack = viewModel::backToLibrary,
                onAddQuickTextNote = { text -> viewModel.insertTextBoxOnCanvas(text) },
                onSwitchToCompanion = {
                    viewModel.backToLibrary()
                    activeTab = PhoneTab.COMPANION
                },
            )
        }
        return
    }

    val bg = if (state.isDarkMode) Color(0xFF0D0E12) else Color(0xFFF8FAFC)
    val surface = if (state.isDarkMode) Color(0xFF161822) else Color.White
    val onSurface = if (state.isDarkMode) Color.White else Color(0xFF0F172A)

    Scaffold(
        containerColor = bg,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surface)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_brand_logo),
                        contentDescription = "Smart Notes Logo",
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                    Column {
                        Text("Smart Notes", color = onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (state.cloudAccount.isLoggedIn) {
                                "Cont: ${state.cloudAccount.user?.email}"
                            } else {
                                "Mod Telefon • Offline-First"
                            },
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                        )
                    }
                }
                FilterChip(
                    selected = state.cloudAccount.isLoggedIn,
                    onClick = { activeTab = PhoneTab.ACCOUNT },
                    label = {
                        Text(
                            if (state.cloudAccount.isLoggedIn) "☁ Sync ✓" else "☁ Conectează",
                            fontSize = 11.sp,
                        )
                    },
                )
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = surface,
                modifier = Modifier.navigationBarsPadding(),
            ) {
                PhoneTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = { Text(tab.icon, fontSize = 18.sp) },
                        label = { Text(tab.label, fontSize = 11.sp) },
                    )
                }
            }
        },
        floatingActionButton = {
            if (activeTab == PhoneTab.NOTES) {
                Box {
                    FloatingActionButton(
                        onClick = { showFabMenu = true },
                        containerColor = ElectricViolet,
                        contentColor = Color.White,
                        shape = CircleShape,
                    ) {
                        Text("+", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    }
                    DropdownMenu(
                        expanded = showFabMenu,
                        onDismissRequest = { showFabMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("📝 Notiță text / Markdown") },
                            onClick = {
                                showFabMenu = false
                                viewModel.createQuickPhoneNote(isChecklist = false, startAudio = false)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("☑ Listă TODO interactivă") },
                            onClick = {
                                showFabMenu = false
                                viewModel.createQuickPhoneNote(isChecklist = true, startAudio = false)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("🎙 Notiță vocală (Audio Sync)") },
                            onClick = {
                                showFabMenu = false
                                viewModel.createQuickPhoneNote(isChecklist = false, startAudio = true)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("📷 Scanare document / Poză") },
                            onClick = {
                                showFabMenu = false
                                onLaunchImportPicker()
                            },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (activeTab) {
                PhoneTab.NOTES -> PhoneNotesListTab(
                    documents = state.activeDocuments,
                    isDarkMode = state.isDarkMode,
                    onOpenDocument = viewModel::openDocument,
                )
                PhoneTab.SEARCH -> PhoneSearchTab(
                    documents = state.activeDocuments,
                    query = state.searchQuery,
                    onQueryChange = viewModel::setSearchQuery,
                    onOpenDocument = viewModel::openDocument,
                    onTextFocusChanged = viewModel::setTextInputFocused,
                )
                PhoneTab.COMPANION -> PhoneCompanionDockTab(
                    serverUrl = state.syncBackendUrl,
                    onSendTool = { tool ->
                        viewModel.selectBrush(tool)
                        viewModel.showTransientHud("Companion: ${tool.name}")
                    },
                    onUndo = viewModel::undo,
                    onRedo = viewModel::redo,
                    onCameraDrop = onLaunchImportPicker,
                )
                PhoneTab.ACCOUNT -> PhoneAccountAndSettingsTab(
                    account = state.cloudAccount,
                    serverUrl = state.syncBackendUrl,
                    isDarkMode = state.isDarkMode,
                    formFactorOverride = state.formFactorOverride,
                    appUpdate = state.appUpdate,
                    onUpdateServerUrl = viewModel::setSyncBackendUrl,
                    onTestConnection = viewModel::testCloudConnection,
                    onLogin = viewModel::loginCloudAccount,
                    onRegister = viewModel::registerCloudAccount,
                    onLogout = viewModel::logoutCloudAccount,
                    onForceSync = viewModel::forceCloudSyncNow,
                    onSelectFormFactor = viewModel::setFormFactorOverride,
                    onToggleDarkMode = viewModel::toggleDarkMode,
                    onCheckForUpdate = { viewModel.checkForAppUpdate(silentIfUpToDate = false) },
                    onDownloadAndInstall = viewModel::downloadAndInstallAppUpdate,
                    onTextFocusChanged = viewModel::setTextInputFocused,
                )
            }
        }
    }
}

@Composable
private fun PhoneNotesListTab(
    documents: List<DocumentEntity>,
    isDarkMode: Boolean,
    onOpenDocument: (String) -> Unit,
) {
    var filterMode by remember { mutableStateOf<String?>(null) }
    val filtered = remember(documents, filterMode) {
        documents.filter { doc ->
            when (filterMode) {
                "phone_note" -> doc.tagsCsv.contains("phone_note")
                "notebook" -> doc.mode == "notebook"
                "sketch" -> doc.mode == "sketch" || doc.mode == "drawing"
                else -> true
            }
        }
    }
    val dateFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                null to "Toate (${documents.size})",
                "phone_note" to "📝 Notițe Text",
                "notebook" to "📓 Caiete Tabletă",
                "sketch" to "🎨 Schițe & Desene",
            ).forEach { (key, label) ->
                FilterChip(
                    selected = filterMode == key,
                    onClick = { filterMode = key },
                    label = { Text(label, fontSize = 11.sp) },
                )
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Apasă + pentru a crea prima notiță text, listă TODO sau notiță vocală.",
                    color = Color(0xFF94A3B8),
                    fontSize = 13.sp,
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { doc ->
                    val isPhoneNote = doc.tagsCsv.contains("phone_note")
                    val badge = when {
                        isPhoneNote -> "📝 Notiță"
                        doc.mode == "notebook" -> "📓 Caiet (Viewer)"
                        doc.mode == "drawing" -> "🖌 Desen (Viewer)"
                        else -> "✏ Schiță (Viewer)"
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenDocument(doc.id) }
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp)),
                        shape = RoundedCornerShape(14.dp),
                        color = if (isDarkMode) Color(0xFF161822) else Color.White,
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = doc.title,
                                    color = if (isDarkMode) Color.White else Color(0xFF0F172A),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(badge, color = ElectricViolet, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                            }
                            if (doc.ocrSearchText.isNotBlank()) {
                                Text(
                                    text = doc.ocrSearchText.replace('\n', ' '),
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "Actualizat: ${dateFmt.format(Date(doc.updatedAt))}",
                                color = Color(0xFF64748B),
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneSearchTab(
    documents: List<DocumentEntity>,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenDocument: (String) -> Unit,
    onTextFocusChanged: (Boolean) -> Unit,
) {
    val q = query.trim().lowercase()
    val results = remember(documents, q) {
        if (q.isEmpty()) documents
        else documents.filter {
            it.title.lowercase().contains(q) ||
                it.ocrSearchText.lowercase().contains(q) ||
                it.tagsCsv.lowercase().contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onTextFocusChanged(it.isFocused) },
            singleLine = true,
            label = { Text("Caută în toate notițele, caietele și etichetele...") },
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.id }) { doc ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenDocument(doc.id) },
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF161822),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(doc.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        if (doc.ocrSearchText.isNotBlank()) {
                            Text(
                                doc.ocrSearchText.take(120),
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneCompanionDockTab(
    serverUrl: String,
    onSendTool: (BrushTool) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onCameraDrop: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Companion Dock — Xiaomi Pad 8 Pro", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(
            "Folosește telefonul ca telecomandă rapidă pentru instrumente, culori și Instant Camera Drop către tableta conectată pe $serverUrl.",
            color = Color(0xFF94A3B8),
            fontSize = 12.sp,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onCameraDrop,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
            ) { Text("📷 Instant Camera Drop") }
        }

        Text("Comutare rapidă instrumente", color = ElectricViolet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { onSendTool(BrushTool.FOUNTAIN_PEN) }, modifier = Modifier.weight(1f)) { Text("✒ Stilou") }
            OutlinedButton(onClick = { onSendTool(BrushTool.HIGHLIGHTER) }, modifier = Modifier.weight(1f)) { Text("🖍 Marker") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { onSendTool(BrushTool.ERASER_PARTIAL) }, modifier = Modifier.weight(1f)) { Text("⌫ Gumă") }
            OutlinedButton(onClick = { onSendTool(BrushTool.SEMANTIC_LASSO) }, modifier = Modifier.weight(1f)) { Text("◯ Lasso") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onUndo, modifier = Modifier.weight(1f)) { Text("↶ Undo") }
            OutlinedButton(onClick = onRedo, modifier = Modifier.weight(1f)) { Text("↷ Redo") }
        }
    }
}

@Composable
private fun PhoneMarkdownNoteEditor(
    title: String,
    body: String,
    isAudioRecording: Boolean,
    onBack: () -> Unit,
    onTitleChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onToggleAudio: () -> Unit,
    onAttachPhoto: () -> Unit,
    onOpenAi: () -> Unit,
    onTextFocusChanged: (Boolean) -> Unit,
) {
    var titleState by remember(title) { mutableStateOf(title) }
    var bodyState by remember(body) { mutableStateOf(body) }
    var mathResultPreview by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0E12))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Clean mobile top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF161822))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("← Notițe", color = ElectricViolet, fontWeight = FontWeight.SemiBold) }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = onToggleAudio) {
                    Text(if (isAudioRecording) "⏹ Rec" else "🎙", color = if (isAudioRecording) Color(0xFFF87171) else Color.White)
                }
                TextButton(onClick = onAttachPhoto) { Text("📷", color = Color.White) }
                TextButton(onClick = onOpenAi) { Text("✨ AI", color = ElectricViolet, fontWeight = FontWeight.SemiBold) }
            }
        }

        // Rich Markdown & Quick Math toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "H1" to "\n# ",
                "Bold" to " **text** ",
                "• Listă" to "\n- ",
                "☑ TODO" to "\n- [ ] ",
                "Cod" to "\n```\n\n```\n",
            ).forEach { (label, snippet) ->
                FilterChip(
                    selected = false,
                    onClick = {
                        bodyState += snippet
                        onBodyChange(bodyState)
                    },
                    label = { Text(label, fontSize = 11.sp) },
                )
            }
            FilterChip(
                selected = mathResultPreview != null,
                onClick = {
                    val eval = OfflineMathEvaluator.evaluateScript(bodyState)
                    mathResultPreview = eval.latestDisplayAnswer?.let { "= $it" }
                        ?: "Nu s-a găsit nicio expresie matematică (ex: 15 * 4 + 8 =)"
                },
                label = { Text("fx Calculează", fontSize = 11.sp, color = Color(0xFF34D399)) },
            )
        }

        mathResultPreview?.let { res ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF14281E))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Math: $res", color = Color(0xFF34D399), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = {
                    bodyState += "\n$res"
                    onBodyChange(bodyState)
                    mathResultPreview = null
                }) { Text("Inserează", color = Color.White, fontSize = 11.sp) }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = titleState,
                onValueChange = {
                    titleState = it
                    onTitleChange(it)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { onTextFocusChanged(it.isFocused) },
                singleLine = true,
                label = { Text("Titlu notiță") },
            )

            // Interactive TODO Checklist preview for lines starting with "- [ ]" or "- [x]"
            val lines = bodyState.lines()
            val todoIndices = lines.indices.filter {
                lines[it].trimStart().startsWith("- [ ]") || lines[it].trimStart().startsWith("- [x]", ignoreCase = true)
            }
            if (todoIndices.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF161822))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Checklist interactiv (${todoIndices.size})", color = ElectricViolet, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    todoIndices.forEach { idx ->
                        val raw = lines[idx].trimStart()
                        val checked = raw.startsWith("- [x]", ignoreCase = true)
                        val taskText = raw.substring(5).trim()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { next ->
                                    val mutable = lines.toMutableList()
                                    mutable[idx] = if (next) "- [x] $taskText" else "- [ ] $taskText"
                                    bodyState = mutable.joinToString("\n")
                                    onBodyChange(bodyState)
                                },
                            )
                            Text(
                                text = taskText.ifBlank { "(sarcină goală)" },
                                color = if (checked) Color(0xFF64748B) else Color.White,
                                textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = bodyState,
                onValueChange = {
                    bodyState = it
                    onBodyChange(it)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .onFocusChanged { onTextFocusChanged(it.isFocused) },
                label = { Text("Conținut Markdown / Notițe / Formule") },
            )
        }
    }
}

/**
 * Read-Only Pan & Zoom Viewer for Tablet Notebooks / Sketches / Drawings opened on Phone.
 * Prevents accidental finger drawing on layers while letting users inspect, comment, and use AI/Audio.
 */
@Composable
private fun PhoneTabletCanvasViewer(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    onBack: () -> Unit,
    onAddQuickTextNote: (String) -> Unit,
    onSwitchToCompanion: () -> Unit,
) {
    var quickComment by remember { mutableStateOf("") }
    var showCommentBox by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0E12))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF161822))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("← Înapoi", color = ElectricViolet, fontWeight = FontWeight.SemiBold) }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                Text(state.documentTitle, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Viewer Pan & Zoom (Read-Only)", color = Color(0xFF34D399), fontSize = 10.sp)
            }
            TextButton(onClick = onSwitchToCompanion) { Text("📱 Dock", color = Color.White, fontSize = 11.sp) }
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    JetpackInkCanvasView(
                        context = ctx,
                        controller = viewModel.focusPenController,
                        onStrokeCommitted = {}, // Strictly read-only viewer on phone!
                        onViewportChanged = viewModel::onViewportChanged,
                        onPenActions = {},
                        onSmartTapeTapped = viewModel::toggleSmartTape,
                    )
                },
                update = { view ->
                    view.documentMode = state.mode
                    view.notebookPages = state.pages
                    view.activeBrushPreset = state.activeBrush.copy(tool = BrushTool.HAND_PAN)
                    view.gridConfig = state.grid
                    view.isDarkMode = state.isDarkMode
                    view.smartTapes = if (state.mode == DocumentMode.NOTEBOOK) state.smartTapes else emptyList()
                    view.canvasTextLabels = state.canvasTextLabels
                    view.pinnedAiCards = state.pinnedAiCards
                    view.importedPdfPath = state.importedFilePath
                    view.applyExternalViewport(state.viewport)
                    view.applyCacheMutation(state.lastCacheMutation)
                    view.updateSceneContent(state.layers, viewModel.strokeRTree)
                },
            )

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xEB161822))
                    .border(1.dp, ElectricViolet.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TextButton(onClick = { showCommentBox = !showCommentBox }) { Text("💬 Notă text", color = Color.White, fontSize = 11.sp) }
                TextButton(onClick = viewModel::toggleAiDialog) { Text("✨ AI Explain", color = ElectricViolet, fontSize = 11.sp) }
                TextButton(onClick = viewModel::playDocumentAudioFromStart) { Text("▶ Audio", color = Color(0xFF34D399), fontSize = 11.sp) }
            }
        }

        if (showCommentBox) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF161822))
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = quickComment,
                    onValueChange = { quickComment = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("Adaugă o adnotare text pe document...") },
                )
                Button(
                    onClick = {
                        if (quickComment.isNotBlank()) {
                            onAddQuickTextNote(quickComment.trim())
                            quickComment = ""
                            showCommentBox = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                ) { Text("Adaugă") }
            }
        }
    }
}

@Composable
private fun PhoneAccountAndSettingsTab(
    account: CloudAccountUiState,
    serverUrl: String,
    isDarkMode: Boolean,
    formFactorOverride: FormFactorOverride,
    appUpdate: AppUpdateUiState,
    onUpdateServerUrl: (String) -> Unit,
    onTestConnection: () -> Unit,
    onLogin: (email: String, password: String) -> Unit,
    onRegister: (email: String, password: String, displayName: String) -> Unit,
    onLogout: () -> Unit,
    onForceSync: () -> Unit,
    onSelectFormFactor: (FormFactorOverride) -> Unit,
    onToggleDarkMode: () -> Unit,
    onCheckForUpdate: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onTextFocusChanged: (Boolean) -> Unit,
) {
    var isRegisterMode by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf(account.user?.email.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Unified Account Card
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, ElectricViolet.copy(alpha = 0.45f), RoundedCornerShape(16.dp)),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF161822),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_brand_logo),
                        contentDescription = "Smart Notes",
                        modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)),
                    )
                    Column {
                        Text(
                            if (account.isLoggedIn) account.user?.displayName.orEmpty().ifBlank { "Cont activ" } else "Cont Unic Smart Notes",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (account.isLoggedIn) account.user?.email.orEmpty() else "Sincronizează Telefon + Tabletă + Web",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                        )
                    }
                }

                if (account.isLoggedIn) {
                    Text("Status Sync: ${account.syncStatusText}", color = Color(0xFF34D399), fontSize = 11.sp)
                    Text("Dispozitive: ${account.connectedDevices.joinToString(" • ")}", color = Color(0xFFCBD5E1), fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onForceSync,
                            enabled = !account.isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                        ) { Text("↻ Forțează Sync acum", fontSize = 11.sp) }
                        OutlinedButton(onClick = onLogout) { Text("Deconectare", fontSize = 11.sp, color = Color(0xFFF87171)) }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = !isRegisterMode, onClick = { isRegisterMode = false }, label = { Text("Autentificare", fontSize = 11.sp) })
                        FilterChip(selected = isRegisterMode, onClick = { isRegisterMode = true }, label = { Text("Cont nou", fontSize = 11.sp) })
                    }
                    if (isRegisterMode) {
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            modifier = Modifier.fillMaxWidth().onFocusChanged { onTextFocusChanged(it.isFocused) },
                            singleLine = true,
                            label = { Text("Nume afișat") },
                        )
                    }
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        modifier = Modifier.fillMaxWidth().onFocusChanged { onTextFocusChanged(it.isFocused) },
                        singleLine = true,
                        label = { Text("Email") },
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth().onFocusChanged { onTextFocusChanged(it.isFocused) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("Parolă (min. 8 caractere)") },
                    )
                    account.authError?.let { err ->
                        Text(err, color = Color(0xFFF87171), fontSize = 11.sp)
                    }
                    Button(
                        onClick = {
                            if (isRegisterMode) onRegister(email, password, displayName)
                            else onLogin(email, password)
                        },
                        enabled = !account.isBusy && email.isNotBlank() && password.length >= 6,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (account.isBusy) "Se conectează..." else if (isRegisterMode) "Creează cont" else "Intră în cont")
                    }
                }
            }
        }

        // Dokploy Cloud & Sync URL Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF161822),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Cloud & Sync (Dokploy HTTPS/WSS)", color = ElectricViolet, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = onUpdateServerUrl,
                    modifier = Modifier.fillMaxWidth().onFocusChanged { onTextFocusChanged(it.isFocused) },
                    singleLine = true,
                    label = { Text("Server URL (ex: https://api.notes.domeniul-tau.ro)") },
                )
                Text(
                    text = account.connectionStatus,
                    color = when (account.connectionHealthy) {
                        true -> Color(0xFF34D399)
                        false -> Color(0xFFF87171)
                        null -> Color(0xFF94A3B8)
                    },
                    fontSize = 11.sp,
                )
                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = !account.isTestingConnection,
                ) {
                    Text(if (account.isTestingConnection) "Se testează..." else "🔌 Testează conexiunea", fontSize = 11.sp, color = Color.White)
                }
            }
        }

        // Form Factor Override + Theme
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF161822),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mod Interfață (Telefon vs. Tabletă)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FormFactorOverride.entries.forEach { opt ->
                        FilterChip(
                            selected = formFactorOverride == opt,
                            onClick = { onSelectFormFactor(opt) },
                            label = { Text(opt.labelRo, fontSize = 10.sp) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Dark Mode (#0D0E12)", color = Color.White, fontSize = 12.sp)
                    Switch(checked = isDarkMode, onCheckedChange = { onToggleDarkMode() })
                }
            }
        }

        // GitHub Auto-Updater
        if (appUpdate.enabled) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF161822),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Actualizări GitHub (v${BuildConfig.VERSION_NAME})", color = ElectricViolet, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(appUpdate.statusMessage, color = Color(0xFF94A3B8), fontSize = 11.sp)
                    if (appUpdate.isDownloading) {
                        LinearProgressIndicator(progress = { appUpdate.downloadProgress }, modifier = Modifier.fillMaxWidth(), color = ElectricViolet)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onCheckForUpdate, enabled = !appUpdate.isChecking) {
                            Text("Verifică actualizări", fontSize = 11.sp, color = Color.White)
                        }
                        if (appUpdate.availableUpdate != null || appUpdate.downloadedApkPath != null) {
                            Button(onClick = onDownloadAndInstall, colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet)) {
                                Text("Actualizează", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
