package com.smartnotes.tablet

import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsControllerCompat
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.PageTemplate
import com.smartnotes.engine.model.SketchSubMode
import com.smartnotes.engine.profile.WorkspaceCapability
import com.smartnotes.tablet.ink.FocusPenGestureManager
import com.smartnotes.tablet.ink.JetpackInkCanvasView
import com.smartnotes.tablet.ui.AppScreen
import com.smartnotes.tablet.ui.WorkspaceViewModel
import com.smartnotes.tablet.ui.components.AiAssistantDialog
import com.smartnotes.tablet.ui.components.AiCardTransformBar
import com.smartnotes.tablet.ui.components.AppUpdateDialog
import com.smartnotes.tablet.ui.components.BrushSettingsPopover
import com.smartnotes.tablet.ui.components.DocumentTabBar
import com.smartnotes.tablet.ui.components.EditAiCardDialog
import com.smartnotes.tablet.ui.components.EnhancedColorPickerPanel
import com.smartnotes.tablet.ui.components.FavoriteBrushPresetsBar
import com.smartnotes.tablet.ui.components.FloatingMathResultChip
import com.smartnotes.tablet.ui.components.GridConfigPopover
import com.smartnotes.tablet.ui.components.HyperOsDiagnosticPanel
import com.smartnotes.tablet.ui.components.InteractiveMinimapOverlay
import com.smartnotes.tablet.ui.components.LayersPanel
import com.smartnotes.tablet.ui.components.MathLabelTransformBar
import com.smartnotes.tablet.ui.components.MathNotesPlotDialog
import com.smartnotes.tablet.ui.components.NotebookSidebar
import com.smartnotes.tablet.ui.components.PerformanceHudBadge
import com.smartnotes.tablet.ui.components.RadialMenuOverlay
import com.smartnotes.tablet.ui.components.SemanticLassoActionBar
import com.smartnotes.tablet.ui.components.SmartTapeContextMenu
import com.smartnotes.tablet.ui.components.SmartTapeSecondaryBar
import com.smartnotes.tablet.ui.components.TransientGestureHudPill
import com.smartnotes.tablet.ui.components.WorkspaceSettingsDialog
import com.smartnotes.tablet.ui.library.CreateDocumentDialog
import com.smartnotes.tablet.ui.library.LibraryScreen
import com.smartnotes.tablet.ui.theme.ElectricViolet
import com.smartnotes.tablet.ui.theme.GlassSurfaceDark
import com.smartnotes.tablet.ui.theme.SmartNotesTheme

class MainActivity : ComponentActivity() {
    private val viewModel: WorkspaceViewModel by viewModels()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Bug 1: NEVER intercept standard typing/deletion/navigation keys or ANY key while a text input has focus
        val isTextFocused = viewModel.isTextInputFocused || currentFocus is EditText
        if (isTextFocused || FocusPenGestureManager.isStandardKeyboardOrNavigationKey(event.keyCode)) {
            return super.dispatchKeyEvent(event)
        }

        val wasRecording = viewModel.focusPenGestureManager.state.value.recordingSlot != null
        val isEditorActive = viewModel.uiState.value.currentScreen == AppScreen.EDITOR
        if (!wasRecording && !isEditorActive) {
            return super.dispatchKeyEvent(event)
        }

        val cmd = viewModel.focusPenGestureManager.handleActivityKeyEvent(event, isTextInputFocused = false)
        if (wasRecording && event.action == KeyEvent.ACTION_DOWN) {
            window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            return true
        }
        if (cmd != null) {
            viewModel.executeFocusPenHardwareCommand(cmd)
            if (viewModel.uiState.value.penSettings.hapticsEnabled) {
                window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val cmd = viewModel.focusPenGestureManager.handleGenericMotionEvent(event)
        if (cmd != null) {
            viewModel.executeFocusPenHardwareCommand(cmd)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val state by viewModel.uiState.collectAsState()

            // Bug 2: Adapt system status & navigation bar icon colors automatically to Dark/Light theme
            SideEffect {
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.isAppearanceLightStatusBars = !state.isDarkMode
                controller.isAppearanceLightNavigationBars = !state.isDarkMode
            }
            val importLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri != null) viewModel.importDocumentFromUri(uri)
            }
            val launchImport: () -> Unit = {
                importLauncher.launch(
                    arrayOf(
                        "application/pdf",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "application/vnd.oasis.opendocument.text",
                        "image/*",
                    ),
                )
            }

            SmartNotesTheme(darkTheme = state.isDarkMode) {
                when (state.currentScreen) {
                    AppScreen.LIBRARY -> LibraryScreen(
                        activeDocuments = state.activeDocuments,
                        trashedDocuments = state.trashedDocuments,
                        folders = state.folders,
                        selectedSection = state.selectedSection,
                        selectedFolderId = state.selectedFolderId,
                        searchQuery = state.searchQuery,
                        sortOrder = state.sortOrder,
                        isGridView = state.isGridView,
                        isDarkMode = state.isDarkMode,
                        onSelectSection = viewModel::selectLibrarySection,
                        onSearchChange = viewModel::setSearchQuery,
                        onSortChange = viewModel::setSortOrder,
                        onToggleGridView = viewModel::toggleGridView,
                        onOpenDocument = viewModel::openDocument,
                        onCreateDocument = viewModel::createAndOpenDocument,
                        onCreateFolder = viewModel::createFolder,
                        onLaunchImportPicker = launchImport,
                        onRenameDocument = viewModel::renameDocument,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onDuplicateDocument = viewModel::duplicateDocument,
                        onMoveToFolder = viewModel::moveDocumentToFolder,
                        onUpdateTags = viewModel::updateDocumentTags,
                        onMoveToTrash = viewModel::moveToTrash,
                        onRestoreFromTrash = viewModel::restoreFromTrash,
                        onDeleteForever = viewModel::deleteDocumentPermanently,
                        onEmptyTrash = viewModel::emptyTrash,
                        onOpenSettings = viewModel::toggleSettingsDialog,
                        onTextInputFocusChanged = viewModel::setTextInputFocused,
                    )

                    AppScreen.EDITOR -> SmartNotesEditorScreen(
                        viewModel = viewModel,
                        onLaunchImportPicker = launchImport,
                    )
                }

                if (state.showSettingsDialog) {
                    WorkspaceSettingsDialog(
                        penSettings = state.penSettings,
                        diagnostics = state.diagnostics,
                        isDarkMode = state.isDarkMode,
                        shapeSnapEnabled = state.shapeSnapEnabled,
                        scribbleToEraseEnabled = state.scribbleToEraseEnabled,
                        showPerfHud = state.showPerfHud,
                        syncBackendUrl = state.syncBackendUrl,
                        gestureManager = viewModel.focusPenGestureManager,
                        appUpdateState = state.appUpdate,
                        onCheckForUpdate = { viewModel.checkForAppUpdate(silentIfUpToDate = false) },
                        onDownloadAndInstallUpdate = viewModel::downloadAndInstallAppUpdate,
                        onUpdatePenSettings = viewModel::updatePenSettings,
                        onToggleShapeSnap = viewModel::setShapeSnapEnabled,
                        onToggleScribbleToErase = viewModel::setScribbleToEraseEnabled,
                        onTogglePerfHud = viewModel::setShowPerfHud,
                        onUpdateSyncUrl = viewModel::setSyncBackendUrl,
                        onToggleDarkMode = viewModel::toggleDarkMode,
                        onDismiss = viewModel::toggleSettingsDialog,
                    )
                }

                if (state.appUpdate.showUpdateDialog && state.appUpdate.availableUpdate != null) {
                    AppUpdateDialog(
                        updateState = state.appUpdate,
                        onInstallOrDownload = viewModel::downloadAndInstallAppUpdate,
                        onDismiss = viewModel::dismissUpdateDialog,
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartNotesEditorScreen(
    viewModel: WorkspaceViewModel,
    onLaunchImportPicker: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val profile = state.toolProfile
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val clipboardManager = LocalClipboardManager.current
    val viewportWidthPx = with(density) { config.screenWidthDp.dp.toPx() }
    val viewportHeightPx = with(density) { config.screenHeightDp.dp.toPx() }
    val statusBarTopPx = WindowInsets.statusBars.getTop(density)
    val minFloatingTopPx = (if (state.isFocusMode) statusBarTopPx else 0) + with(density) { 8.dp.roundToPx() }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!state.isFocusMode) {
            DocumentTabBar(
                openTabs = state.openTabs,
                activeDocumentId = state.documentId,
                onBackToLibrary = viewModel::backToLibrary,
                onSelectTab = viewModel::openDocument,
                onCloseTab = viewModel::closeTab,
                onNewTabRequest = { viewModel.setShowCreateInEditor(true) },
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            // 1. Unified 120Hz Pan/Zoom/Palm-Rejection/ShapeSnap/SmartTape Native Canvas
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    JetpackInkCanvasView(
                        context = ctx,
                        controller = viewModel.focusPenController,
                        onStrokeCommitted = viewModel::onStrokeCommitted,
                        onViewportChanged = viewModel::onViewportChanged,
                        onPenActions = viewModel::handlePenActions,
                        onEyedropperSampled = viewModel::onEyedropperSampled,
                        onLassoSelectionChanged = { sIds, lIds, aIds -> viewModel.setLassoSelection(sIds, lIds, aIds) },
                        onSmartTapeCreated = viewModel::createSmartTape,
                        onSmartTapeTapped = viewModel::toggleSmartTape,
                        onSmartTapeLongPressed = viewModel::showSmartTapeContextMenu,
                        onSmartTapeDeletedByEraser = viewModel::deleteSmartTape,
                        onMathLabelSelected = viewModel::selectMathLabel,
                        onMathLabelTransformed = viewModel::updateMathLabel,
                        onMathLabelDeletedByEraser = viewModel::deleteMathLabel,
                        onAiCardSelected = viewModel::selectAiCard,
                        onAiCardTransformed = viewModel::updateAiCardLive,
                        onAiCardTransformFinished = viewModel::commitAiCardTransform,
                        onAiCardDeletedByEraser = viewModel::deleteAiCard,
                        onPerfMetrics = viewModel::updatePerfMetrics,
                    )
                },
                update = { view ->
                    view.documentMode = state.mode
                    view.notebookPages = state.pages
                    view.activeBrushPreset = state.activeBrush
                    view.activeColorHex = state.activeColorHex
                    view.activeLayerId = state.activeLayerId
                    view.eyedropperActive = state.eyedropperActive
                    view.highlighterAutoStraight = state.highlighterAutoStraight
                    view.shapeSnapEnabled = state.shapeSnapEnabled
                    view.scribbleToEraseEnabled = state.scribbleToEraseEnabled
                    view.showPerfHud = state.showPerfHud
                    view.rulerState = state.ruler
                    view.gridConfig = state.grid
                    view.isDarkMode = state.isDarkMode
                    view.selectedStrokeIds = state.selectedStrokeIds
                    view.selectedMathLabelId = state.selectedMathLabelId
                    view.selectedAiCardId = state.selectedAiCardId
                    view.selectedAiCardIds = state.selectedAiCardIds
                    view.smartTapes = if (state.mode == DocumentMode.NOTEBOOK) state.smartTapes else emptyList()
                    view.canvasTextLabels = state.canvasTextLabels
                    view.pinnedAiCards = state.pinnedAiCards
                    view.importedPdfPath = state.importedFilePath
                    view.applyExternalViewport(state.viewport)
                    @Suppress("UNUSED_VARIABLE")
                    val rev = state.renderRevision
                    view.updateSceneContent(state.layers, viewModel.strokeRTree)
                },
            )

            // 2. Bug 1: Dynamic Mode-Specific Floating Toolbar driven strictly by WorkspaceToolProfile
            if (!state.isFocusMode) {
                val toolbarAlignment = if (state.toolbarDockedBottom) Alignment.BottomCenter else Alignment.TopCenter
                Column(
                    modifier = Modifier
                        .align(toolbarAlignment)
                        .displayCutoutPadding()
                        .then(if (state.toolbarDockedBottom) Modifier.navigationBarsPadding() else Modifier)
                        .padding(vertical = 10.dp, horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)),
                        shape = RoundedCornerShape(18.dp),
                        color = GlassSurfaceDark,
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Mode Badge (Caiet / Schiță / Desen)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ElectricViolet.copy(alpha = 0.25f))
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = profile.badgeRo,
                                    color = ElectricViolet,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }

                            // Prominent Artsy | Engineering sub-mode toggle ONLY in SKETCH mode
                            if (state.mode == DocumentMode.SKETCH) {
                                FilterChip(
                                    selected = state.sketchSubMode == SketchSubMode.ARTSY,
                                    onClick = { viewModel.setSketchSubMode(SketchSubMode.ARTSY) },
                                    label = { Text("Artsy", fontSize = 11.sp) },
                                )
                                FilterChip(
                                    selected = state.sketchSubMode == SketchSubMode.ENGINEERING,
                                    onClick = { viewModel.setSketchSubMode(SketchSubMode.ENGINEERING) },
                                    label = { Text("Engineering", fontSize = 11.sp) },
                                )
                            }

                            // Strictly mode-specific tools & brushes from WorkspaceToolProfile
                            profile.tools.forEach { desc ->
                                val selected = state.activeBrush.tool == desc.tool ||
                                    (desc.tool == BrushTool.ERASER_STROKE && state.activeBrush.tool == BrushTool.ERASER_PARTIAL)
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        if (selected && desc.tool != BrushTool.HAND_PAN &&
                                            desc.tool != BrushTool.SEMANTIC_LASSO &&
                                            desc.tool != BrushTool.SMART_TAPE
                                        ) {
                                            viewModel.toggleBrushPopover()
                                        } else {
                                            viewModel.selectBrush(desc.tool)
                                        }
                                    },
                                    label = { Text("${desc.icon} ${desc.labelRo}", fontSize = 11.sp) },
                                )
                            }

                            TextButton(onClick = viewModel::toggleBrushPopover) { Text("🎚", fontSize = 14.sp) }
                            TextButton(onClick = viewModel::toggleColorPicker) { Text("🎨", fontSize = 14.sp) }

                            // Layers (Simple on Sketch, Full Pro on Drawing; hidden on Notebook)
                            if (profile.hasCapability(WorkspaceCapability.SIMPLE_LAYERS) ||
                                profile.hasCapability(WorkspaceCapability.FULL_LAYERS_PRO)
                            ) {
                                TextButton(onClick = viewModel::toggleLayersDrawer) {
                                    Text(stringResource(R.string.layers_title), fontSize = 11.sp, color = Color.White)
                                }
                            }

                            // Notebook Pages & Margin Expansion ONLY on NOTEBOOK
                            if (profile.hasCapability(WorkspaceCapability.NOTEBOOK_PAGES)) {
                                TextButton(onClick = viewModel::togglePagesSidebar) {
                                    Text("${stringResource(R.string.pages_sidebar)} (${state.pages.size})", fontSize = 11.sp, color = ElectricViolet)
                                }
                            }

                            // Dynamic Grids ONLY on SKETCH / DRAWING
                            if (profile.hasCapability(WorkspaceCapability.DYNAMIC_GRIDS)) {
                                TextButton(onClick = viewModel::toggleGridPopover) {
                                    Text(stringResource(R.string.grid_title), fontSize = 11.sp, color = Color.White)
                                }
                            }

                            // Magnetic Ruler ONLY on SKETCH
                            if (profile.hasCapability(WorkspaceCapability.RULER_PROTRACTOR)) {
                                TextButton(onClick = viewModel::toggleRuler) {
                                    Text(
                                        stringResource(R.string.ruler_toggle),
                                        fontSize = 11.sp,
                                        color = if (state.ruler.visible) ElectricViolet else Color.White,
                                    )
                                }
                            }

                            // Math (fx) ONLY on NOTEBOOK & SKETCH (Engineering)
                            if (profile.hasCapability(WorkspaceCapability.MATH_FX)) {
                                TextButton(onClick = { viewModel.openMathDialogWithExpression("") }) {
                                    Text("fx", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ElectricViolet)
                                }
                            }

                            // Audio Sync ONLY on NOTEBOOK
                            if (profile.hasCapability(WorkspaceCapability.AUDIO_SYNC)) {
                                TextButton(onClick = viewModel::toggleAudioRecording) {
                                    Text(
                                        if (state.isAudioRecording) "⏹ Rec" else "🎙",
                                        fontSize = 12.sp,
                                        color = if (state.isAudioRecording) Color(0xFFF87171) else Color.White,
                                    )
                                }
                            }

                            TextButton(onClick = viewModel::toggleAiDialog) { Text("✨ AI", fontSize = 11.sp, color = ElectricViolet) }
                            TextButton(onClick = viewModel::undo) { Text("↶", color = Color.White, fontSize = 16.sp) }
                            TextButton(onClick = viewModel::redo) { Text("↷", color = Color.White, fontSize = 16.sp) }
                            TextButton(onClick = viewModel::toggleToolbarDockEdge) { Text("⇅", color = Color.LightGray, fontSize = 13.sp) }
                            TextButton(onClick = viewModel::toggleSettingsDialog) { Text("⚙", color = Color.White) }
                            TextButton(onClick = viewModel::toggleDiagnosticsDialog) { Text("✒️", color = ElectricViolet) }
                            TextButton(onClick = viewModel::toggleFocusMode) { Text("Focus", fontSize = 11.sp, color = ElectricViolet) }
                        }
                    }

                    // Bug 2: Smart Tape Secondary Bar (ONLY in NOTEBOOK when SMART_TAPE is active)
                    if (state.mode == DocumentMode.NOTEBOOK && state.activeBrush.tool == BrushTool.SMART_TAPE) {
                        val pageTapes = state.smartTapes.filter { it.pageIndex == state.activePageIndex }
                        SmartTapeSecondaryBar(
                            tapeCount = pageTapes.size,
                            allRevealed = pageTapes.isNotEmpty() && pageTapes.all { it.revealed },
                            onToggleRevealAll = viewModel::toggleRevealAllSmartTapesOnPage,
                            onDeleteAllOnPage = viewModel::deleteAllSmartTapesOnPage,
                        )
                    }

                    // Favorite Brush Presets Bar
                    FavoriteBrushPresetsBar(
                        presets = state.favoriteBrushPresets,
                        onApplyPreset = viewModel::applyFavoriteBrushPreset,
                        onDeletePreset = viewModel::deleteFavoriteBrushPreset,
                    )

                    // Semantic Lasso contextual action bar (covers strokes + MathResultObjects + AI Note Cards)
                    SemanticLassoActionBar(
                        selectedCount = state.selectedStrokeIds.size + state.selectedMathLabelIds.size + state.selectedAiCardIds.size,
                        supportsMath = profile.hasCapability(WorkspaceCapability.MATH_FX),
                        onDuplicate = viewModel::duplicateSelectedStrokes,
                        onRecolor = viewModel::recolorSelectedStrokes,
                        onDelete = viewModel::deleteSelectedStrokes,
                        onExplain = viewModel::toggleAiDialog,
                        onCalculateMath = viewModel::calculateSelectedLassoStrokes,
                        onClearSelection = { viewModel.setLassoSelection(emptySet(), emptySet(), emptySet()) },
                    )
                }
            } else {
                TextButton(
                    onClick = viewModel::toggleFocusMode,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .padding(12.dp)
                        .background(GlassSurfaceDark, RoundedCornerShape(12.dp)),
                ) {
                    Text("Ieși din Focus", color = ElectricViolet, fontSize = 11.sp)
                }
            }

            // 3. Bottom-Left Controls: Notebook (+ Page & Audio Play) vs Endless Canvas (Scenes)
            if (!state.isFocusMode) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .displayCutoutPadding()
                        .padding(14.dp)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    color = GlassSurfaceDark,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (profile.hasCapability(WorkspaceCapability.NOTEBOOK_PAGES)) {
                            TextButton(onClick = { viewModel.appendNotebookPage(PageTemplate.DOTTED) }) {
                                Text(stringResource(R.string.add_page), color = ElectricViolet, fontSize = 12.sp)
                            }
                            if (profile.hasCapability(WorkspaceCapability.AUDIO_SYNC)) {
                                TextButton(onClick = viewModel::playDocumentAudioFromStart) {
                                    Text("▶ Audio", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                }
                            }
                        } else {
                            Text(stringResource(R.string.scenes_title), color = Color.LightGray, fontSize = 11.sp)
                            TextButton(onClick = { viewModel.saveCurrentViewportAsScene(viewportWidthPx, viewportHeightPx) }) {
                                Text("+ ${stringResource(R.string.add_scene)}", fontSize = 11.sp, color = ElectricViolet)
                            }
                            if (state.scenes.isNotEmpty()) {
                                TextButton(onClick = { viewModel.nextPresentationScene(viewportWidthPx, viewportHeightPx) }) {
                                    Text("▶ (${state.scenes.size})", fontSize = 11.sp, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }

            // 4. Discreet Zoom Controls (- | 100% | +)
            if (!state.isFocusMode) {
                Surface(
                    modifier = Modifier
                        .align(if (state.toolbarDockedBottom) Alignment.TopEnd else Alignment.BottomCenter)
                        .displayCutoutPadding()
                        .then(if (!state.toolbarDockedBottom) Modifier.navigationBarsPadding() else Modifier)
                        .padding(14.dp)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    color = GlassSurfaceDark,
                ) {
                    Row(modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { viewModel.zoomOut(viewportWidthPx, viewportHeightPx) }) {
                            Text("−", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { viewModel.resetZoomTo100(viewportWidthPx, viewportHeightPx) }) {
                            Text("${(state.viewport.zoom * 100).toInt()}%", color = ElectricViolet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = { viewModel.zoomIn(viewportWidthPx, viewportHeightPx) }) {
                            Text("+", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 5. Interactive Minimap (Endless Canvas ONLY)
            if (!state.isFocusMode && state.mode != DocumentMode.NOTEBOOK) {
                InteractiveMinimapOverlay(
                    contentBounds = state.contentBounds,
                    viewport = state.viewport,
                    viewportWidthPx = viewportWidthPx,
                    viewportHeightPx = viewportHeightPx,
                    onJumpToNormalized = { nx, ny, bounds ->
                        viewModel.jumpToMinimapNormalized(nx, ny, bounds, viewportWidthPx, viewportHeightPx)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .displayCutoutPadding()
                        .padding(14.dp),
                )
            }

            // 6. Bug 2: Smart Tape Long-Press Floating Context Menu
            state.longPressedTape?.let { (tape, sx, sy) ->
                if (state.mode == DocumentMode.NOTEBOOK) {
                    SmartTapeContextMenu(
                        tape = tape,
                        screenX = sx,
                        screenY = sy,
                        minTopPx = minFloatingTopPx,
                        onToggleReveal = { viewModel.toggleSmartTape(tape) },
                        onDelete = { viewModel.deleteSmartTape(tape.tapeId) },
                        onDismiss = viewModel::dismissSmartTapeContextMenu,
                    )
                }
            }

            // 7. Bug 3 & 4: Auto-Detected '=' Floating Math Result Chip (inserts value ONLY, never duplicate '=')
            state.floatingMathSuggestion?.let { sug ->
                val (sx, sy) = state.viewport.worldToScreen(sug.worldAnchorX, sug.worldAnchorY)
                FloatingMathResultChip(
                    suggestion = sug,
                    screenX = sx,
                    screenY = sy,
                    minTopPx = minFloatingTopPx,
                    onInsertOnCanvas = {
                        sug.computedAnswer?.let { ans ->
                            viewModel.insertMathResultOnCanvas(
                                text = ans,
                                worldX = sug.worldAnchorX,
                                worldY = sug.worldAnchorY,
                                sourceEquation = sug.recognizedExpression,
                                sourceAlreadyHasEquals = true,
                            )
                        }
                    },
                    onOpenPlotOrEdit = { viewModel.openMathDialogWithExpression(sug.recognizedExpression) },
                    onDismiss = viewModel::dismissFloatingMathSuggestion,
                )
            }

            // 7b. Fix 2: Floating Transform Action Bar above selected MathResultObject
            state.selectedMathLabelId?.let { selId ->
                state.canvasTextLabels.firstOrNull { it.id == selId }?.let { lbl ->
                    val bb = lbl.worldBoundingBox()
                    val (sx, sy) = state.viewport.worldToScreen(bb.minX, bb.minY)
                    MathLabelTransformBar(
                        screenX = sx,
                        screenY = sy,
                        minTopPx = minFloatingTopPx,
                        onDecreaseFont = { viewModel.adjustSelectedMathLabelFontSize(-4f) },
                        onIncreaseFont = { viewModel.adjustSelectedMathLabelFontSize(+4f) },
                        onEdit = viewModel::startEditingSelectedMathLabel,
                        onRecolor = viewModel::recolorSelectedMathLabel,
                        onDuplicate = viewModel::duplicateSelectedMathLabel,
                        onDelete = { viewModel.deleteMathLabel(selId) },
                        onDismiss = { viewModel.selectMathLabel(null) },
                    )
                }
            }

            // 7b-2. Bug 5: Floating Action Bar directly above selected AI Explain Card
            state.selectedAiCardId?.let { selAiId ->
                state.pinnedAiCards.firstOrNull { it.cardId == selAiId }?.let { card ->
                    val bb = card.worldBoundingBox()
                    val (sx, sy) = state.viewport.worldToScreen(bb.minX, bb.minY)
                    AiCardTransformBar(
                        screenX = sx,
                        screenY = sy,
                        isCollapsed = card.isCollapsed,
                        minTopPx = minFloatingTopPx,
                        onEdit = { viewModel.startEditingAiCard(card.cardId) },
                        onToggleCollapse = { viewModel.toggleAiCardCollapsed(card.cardId) },
                        onCopy = {
                            clipboardManager.setText(AnnotatedString("${card.title}\n\n${card.markdownBody}"))
                            viewModel.showTransientHud("Copiat în clipboard")
                        },
                        onDelete = { viewModel.deleteAiCard(card.cardId) },
                        onDismiss = { viewModel.selectAiCard(null) },
                    )
                }
            }

            // 7c. Fix 1: Discreet Performance HUD (FPS / Frame ms / Draw Calls)
            if (state.showPerfHud) {
                PerformanceHudBadge(
                    metrics = state.perfMetrics,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .displayCutoutPadding()
                        .then(if (state.isFocusMode) Modifier.statusBarsPadding() else Modifier)
                        .padding(start = 14.dp, top = 74.dp),
                )
            }

            // 7d. Fix 5: Focus Pen Pro Transient 1s Gesture HUD Pill
            state.hudToastText?.let { hudText ->
                TransientGestureHudPill(
                    text = hudText,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .then(if (state.isFocusMode) Modifier.statusBarsPadding() else Modifier)
                        .padding(top = 74.dp),
                )
            }

            // 8. Floating Popovers & Side Drawers
            if (state.showBrushPopover && !state.isFocusMode) {
                BrushSettingsPopover(
                    preset = state.activeBrush,
                    activeColorHex = state.activeColorHex,
                    highlighterAutoStraight = state.highlighterAutoStraight,
                    onWidthChange = viewModel::setBrushWidth,
                    onOpacityChange = viewModel::setBrushOpacity,
                    onStabilizerChange = viewModel::setBrushStabilizer,
                    onPressureCurveChange = viewModel::setBrushPressureCurve,
                    onHighlighterStraightToggle = viewModel::setHighlighterAutoStraight,
                    onEraserModeChange = viewModel::selectBrush,
                    onSaveFavoritePreset = viewModel::saveFavoriteBrushPreset,
                    onClose = viewModel::toggleBrushPopover,
                    modifier = Modifier.align(Alignment.CenterStart).displayCutoutPadding().navigationBarsPadding().padding(start = 14.dp),
                )
            }

            if (state.showColorPicker && !state.isFocusMode) {
                EnhancedColorPickerPanel(
                    activeColorHex = state.activeColorHex,
                    recentColors = state.recentColors,
                    eyedropperActive = state.eyedropperActive,
                    onColorSelected = viewModel::selectColor,
                    onToggleEyedropper = viewModel::toggleEyedropper,
                    onClose = viewModel::toggleColorPicker,
                    modifier = Modifier.align(Alignment.CenterStart).displayCutoutPadding().navigationBarsPadding().padding(start = 14.dp),
                )
            }

            if (state.showGridPopover && !state.isFocusMode && profile.hasCapability(WorkspaceCapability.DYNAMIC_GRIDS)) {
                GridConfigPopover(
                    config = state.grid,
                    onUpdate = viewModel::updateGridConfig,
                    onClose = viewModel::toggleGridPopover,
                    modifier = Modifier.align(Alignment.CenterEnd).displayCutoutPadding().navigationBarsPadding().padding(end = 14.dp),
                )
            }

            if (state.showLayersDrawer && !state.isFocusMode &&
                (profile.hasCapability(WorkspaceCapability.SIMPLE_LAYERS) || profile.hasCapability(WorkspaceCapability.FULL_LAYERS_PRO))
            ) {
                LayersPanel(
                    layers = state.layers,
                    activeLayerId = state.activeLayerId,
                    onAddLayer = viewModel::addLayer,
                    onSelectLayer = viewModel::selectLayer,
                    onRenameLayer = viewModel::renameLayer,
                    onDuplicateLayer = viewModel::duplicateLayer,
                    onDeleteLayer = viewModel::deleteLayer,
                    onMoveLayer = viewModel::moveLayer,
                    onToggleVisibility = viewModel::toggleLayerVisibility,
                    onToggleLock = viewModel::toggleLayerLock,
                    onOpacityChange = viewModel::setLayerOpacity,
                    onBlendModeCycle = viewModel::setLayerBlendMode,
                    onToggleAlphaLock = viewModel::toggleAlphaLock,
                    onToggleClippingMask = viewModel::toggleClippingMask,
                    onToggleReference = viewModel::toggleReferenceLayer,
                    onMergeDown = viewModel::mergeLayerDown,
                    onClose = viewModel::toggleLayersDrawer,
                    modifier = Modifier.align(Alignment.CenterEnd).displayCutoutPadding().navigationBarsPadding().padding(end = 14.dp),
                )
            }

            if (state.showPagesSidebar && profile.hasCapability(WorkspaceCapability.NOTEBOOK_PAGES) && !state.isFocusMode) {
                NotebookSidebar(
                    pages = state.pages,
                    activePageIndex = state.activePageIndex,
                    onSelectPage = { idx -> viewModel.selectNotebookPage(idx, viewportWidthPx) },
                    onAddPage = viewModel::appendNotebookPage,
                    onChangePageTemplate = viewModel::setNotebookPageTemplate,
                    onDeletePage = viewModel::deleteNotebookPage,
                    onMarginExpansionChange = viewModel::setMarginExpansion,
                    modifier = Modifier.align(Alignment.CenterEnd).displayCutoutPadding().navigationBarsPadding().padding(end = 14.dp),
                )
            }

            if (state.showDiagnosticsDialog) {
                HyperOsDiagnosticPanel(
                    snapshot = state.diagnostics,
                    onClose = viewModel::toggleDiagnosticsDialog,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            // 9. Bug 1: Mode-Aware Stylus Radial Menu (Gentle Pinch)
            RadialMenuOverlay(
                state = state.radialMenu,
                slots = profile.radialSlots,
                onSelectBrush = viewModel::selectBrush,
                onRadialAction = { actionId ->
                    when (actionId) {
                        "colors" -> viewModel.toggleColorPicker()
                        "undo" -> viewModel.undo()
                        "layers" -> viewModel.toggleLayersDrawer()
                        "math" -> viewModel.openMathDialogWithExpression("")
                        "ruler" -> viewModel.toggleRuler()
                    }
                },
                onDismiss = {
                    viewModel.handlePenActions(listOf(com.smartnotes.engine.stylus.PenAction.CloseRadialMenu))
                },
            )
        }
    }

    if (state.showMathDialog) {
        MathNotesPlotDialog(
            initialExpression = state.mathDialogInitialText,
            ocrModelState = state.mathOcrModelState,
            onStartMathLasso = { viewModel.selectBrush(BrushTool.SEMANTIC_LASSO) },
            onInsertResultOnCanvas = { text, srcExpr, sourceEndsWithEquals ->
                viewModel.insertMathResultOnCanvas(
                    text = text,
                    sourceEquation = srcExpr,
                    sourceAlreadyHasEquals = sourceEndsWithEquals,
                )
            },
            onDismiss = viewModel::toggleMathDialog,
        )
    }

    state.editingAiCardId?.let { editId ->
        state.pinnedAiCards.firstOrNull { it.cardId == editId }?.let { card ->
            EditAiCardDialog(
                card = card,
                onSave = { newTitle, newBody ->
                    viewModel.saveEditedAiCard(card.cardId, newTitle, newBody)
                },
                onDismiss = viewModel::dismissEditingAiCard,
            )
        }
    }

    if (state.showAiDialog) {
        AiAssistantDialog(
            documentTitle = state.documentTitle,
            strokeCount = viewModel.strokeRTree.size,
            pinnedCards = state.pinnedAiCards,
            onPinExplainCard = { mode, title, md ->
                viewModel.pinAiExplainCard(mode, title, md, viewportWidthPx, viewportHeightPx)
            },
            onJumpToDeepLink = { ref -> viewModel.jumpToSpatialDeepLink(ref, viewportWidthPx, viewportHeightPx) },
            onDismiss = viewModel::toggleAiDialog,
        )
    }

    if (state.showCreateInEditorDialog) {
        CreateDocumentDialog(
            initialFolderId = state.selectedFolderId,
            onDismiss = { viewModel.setShowCreateInEditor(false) },
            onCreate = viewModel::createAndOpenDocument,
            onLaunchImportPicker = onLaunchImportPicker,
        )
    }
}
