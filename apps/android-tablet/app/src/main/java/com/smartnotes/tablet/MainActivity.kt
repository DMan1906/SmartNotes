package com.smartnotes.tablet

import android.content.Intent
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.EditText
import androidx.core.content.FileProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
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
import androidx.compose.runtime.LaunchedEffect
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
import com.smartnotes.engine.brush.ProBrushEngine
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.ShapeType
import com.smartnotes.engine.profile.DeviceFormFactor
import com.smartnotes.engine.profile.DeviceFormFactorResolver
import com.smartnotes.engine.profile.WorkspaceCapability
import com.smartnotes.engine.stylus.FingerInputMode
import com.smartnotes.tablet.ink.FocusPenGestureManager
import com.smartnotes.tablet.ink.HardwareStylusBus
import com.smartnotes.tablet.ink.JetpackInkCanvasView
import com.smartnotes.tablet.math.InkModelDownloadState
import com.smartnotes.tablet.ui.AppScreen
import com.smartnotes.tablet.ui.WorkspaceViewModel
import com.smartnotes.tablet.ui.components.AiAssistantDialog
import com.smartnotes.tablet.ui.components.AiCardTransformBar
import com.smartnotes.tablet.ui.components.AppUpdateDialog
import com.smartnotes.tablet.ui.components.BrushLibraryStudioDrawer
import com.smartnotes.tablet.ui.components.EditAiCardDialog
import com.smartnotes.tablet.ui.components.EnhancedColorPickerPanel
import com.smartnotes.tablet.ui.components.FloatingMathResultChip
import com.smartnotes.tablet.ui.components.HyperOsDiagnosticPanel
import com.smartnotes.tablet.ui.components.InsertSmartPopover
import com.smartnotes.tablet.ui.components.InsertTextBoxDialog
import com.smartnotes.tablet.ui.components.LayersPanel
import com.smartnotes.tablet.ui.components.MathLabelTransformBar
import com.smartnotes.tablet.ui.components.MathNotesPlotDialog
import com.smartnotes.tablet.ui.components.NotebookSidebar
import com.smartnotes.tablet.ui.components.OcrModelDownloadingBadge
import com.smartnotes.tablet.ui.components.PerformanceHudBadge
import com.smartnotes.tablet.ui.components.PrecisionGuidesPopover
import com.smartnotes.tablet.ui.components.ProSideQuickSliders
import com.smartnotes.tablet.ui.components.ProStudioTopBar
import com.smartnotes.tablet.ui.components.RadialMenuOverlay
import com.smartnotes.tablet.ui.components.ReferenceCanvasWindow
import com.smartnotes.tablet.ui.components.SemanticLassoActionBar
import com.smartnotes.tablet.ui.components.SmartTapeContextMenu
import com.smartnotes.tablet.ui.components.SmartTapeSecondaryBar
import com.smartnotes.tablet.ui.components.TransientGestureHudPill
import com.smartnotes.tablet.ui.components.WorkspaceSettingsDialog
import com.smartnotes.tablet.ui.components.XiaomiCanvasPillDock
import com.smartnotes.tablet.ui.components.XiaomiToolSettingsPopover
import com.smartnotes.tablet.ui.library.CreateDocumentDialog
import com.smartnotes.tablet.ui.library.LibraryScreen
import com.smartnotes.tablet.ui.phone.PhoneWorkspaceRoot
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

        val rawKey = HardwareStylusBus.inspectKeyEvent(event)
        if (rawKey != null) {
            val wasRecording = viewModel.focusPenGestureManager.state.value.recordingSlot != null
            val isEditorActive = viewModel.uiState.value.currentScreen == AppScreen.EDITOR &&
                !viewModel.uiState.value.showSettingsDialog
            val cmd = viewModel.focusPenGestureManager.processRawEvent(
                rawEvent = rawKey,
                isTextInputFocused = false,
                isEditorActive = isEditorActive,
            )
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
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        val rawEvents = HardwareStylusBus.inspectGenericMotionEvent(ev)
        if (rawEvents.isNotEmpty()) {
            val isTextFocused = viewModel.isTextInputFocused || currentFocus is EditText
            val isEditorActive = viewModel.uiState.value.currentScreen == AppScreen.EDITOR &&
                !viewModel.uiState.value.showSettingsDialog
            for (raw in rawEvents) {
                if (raw.isHoverOnly) continue
                val wasRecording = viewModel.focusPenGestureManager.state.value.recordingSlot != null
                val cmd = viewModel.focusPenGestureManager.processRawEvent(
                    rawEvent = raw,
                    isTextInputFocused = isTextFocused,
                    isEditorActive = isEditorActive,
                )
                if (wasRecording) {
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
            }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val rawEvents = HardwareStylusBus.inspectTouchEvent(ev)
        if (rawEvents.isNotEmpty()) {
            val isTextFocused = viewModel.isTextInputFocused || currentFocus is EditText
            val isEditorActive = viewModel.uiState.value.currentScreen == AppScreen.EDITOR &&
                !viewModel.uiState.value.showSettingsDialog
            for (raw in rawEvents) {
                val wasRecording = viewModel.focusPenGestureManager.state.value.recordingSlot != null
                val cmd = viewModel.focusPenGestureManager.processRawEvent(
                    rawEvent = raw,
                    isTextInputFocused = isTextFocused,
                    isEditorActive = isEditorActive,
                )
                if (wasRecording) {
                    window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                } else if (cmd != null) {
                    viewModel.executeFocusPenHardwareCommand(cmd)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onPause() {
        super.onPause()
        viewModel.flushPendingStateOnLifecyclePause()
    }

    override fun onStop() {
        super.onStop()
        viewModel.flushPendingStateOnLifecyclePause()
    }

    override fun onDestroy() {
        HardwareStylusBus.stopMonitoringInputDevices()
        super.onDestroy()
    }

    private fun shareExportedDocumentPng() {
        lifecycleScope.launch {
            viewModel.exportCurrentDocumentPng()
                .onSuccess { file ->
                    runCatching {
                        val uri = FileProvider.getUriForFile(
                            this@MainActivity,
                            "${packageName}.fileprovider",
                            file,
                        )
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(shareIntent, "Partajează documentul"))
                    }.onFailure { err ->
                        viewModel.showTransientHud("Eroare partajare: ${err.message ?: "necunoscută"}")
                    }
                }
                .onFailure { err ->
                    viewModel.showTransientHud("Eroare export PNG: ${err.message ?: "necunoscută"}")
                }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        HardwareStylusBus.startMonitoringInputDevices(this)
        setContent {
            val state by viewModel.uiState.collectAsState()

            // Bug 2: Adapt system status & navigation bar icon colors automatically to Dark/Light theme
            SideEffect {
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.isAppearanceLightStatusBars = !state.isDarkMode
                controller.isAppearanceLightNavigationBars = !state.isDarkMode
            }
            val unknownSourcesLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult(),
            ) {
                viewModel.resumePendingApkInstallAfterPermission()
            }
            LaunchedEffect(state.appUpdate.pendingPermissionIntent) {
                val intent = state.appUpdate.pendingPermissionIntent
                if (intent != null) {
                    viewModel.consumePendingUnknownSourcesIntent()
                    unknownSourcesLauncher.launch(intent)
                }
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

            val brushImportLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri != null) viewModel.importBrushPackFromUri(uri)
            }
            val launchBrushImport: () -> Unit = {
                brushImportLauncher.launch(arrayOf("*/*"))
            }

            val config = LocalConfiguration.current
            val resolvedFormFactor = DeviceFormFactorResolver.resolve(
                smallestScreenWidthDp = config.smallestScreenWidthDp,
                windowWidthDp = config.screenWidthDp,
                override = state.formFactorOverride,
            )

            SmartNotesTheme(darkTheme = state.isDarkMode) {
                if (resolvedFormFactor == DeviceFormFactor.PHONE) {
                    PhoneWorkspaceRoot(
                        state = state,
                        viewModel = viewModel,
                        onLaunchImportPicker = launchImport,
                    )
                } else {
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
                            onLaunchBrushImportPicker = launchBrushImport,
                            onExportShareDocument = ::shareExportedDocumentPng,
                        )
                    }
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
                        cloudAccount = state.cloudAccount,
                        formFactorOverride = state.formFactorOverride,
                        gestureManager = viewModel.focusPenGestureManager,
                        appUpdateState = state.appUpdate,
                        onCheckForUpdate = { viewModel.checkForAppUpdate(silentIfUpToDate = false) },
                        onDownloadAndInstallUpdate = viewModel::downloadAndInstallAppUpdate,
                        onUpdatePenSettings = viewModel::updatePenSettings,
                        onToggleShapeSnap = viewModel::setShapeSnapEnabled,
                        onToggleScribbleToErase = viewModel::setScribbleToEraseEnabled,
                        onTogglePerfHud = viewModel::setShowPerfHud,
                        onUpdateSyncUrl = viewModel::setSyncBackendUrl,
                        onTestCloudConnection = viewModel::testCloudConnection,
                        onLoginCloudAccount = viewModel::loginCloudAccount,
                        onRegisterCloudAccount = viewModel::registerCloudAccount,
                        onLogoutCloudAccount = viewModel::logoutCloudAccount,
                        onForceCloudSyncNow = viewModel::forceCloudSyncNow,
                        onSelectFormFactorOverride = viewModel::setFormFactorOverride,
                        onToggleDarkMode = viewModel::toggleDarkMode,
                        onTextInputFocusChanged = viewModel::setTextInputFocused,
                        onDismiss = viewModel::toggleSettingsDialog,
                    )
                }

                if (state.appUpdate.showUpdateDialog &&
                    (state.appUpdate.availableUpdate != null || state.appUpdate.installErrorTitle != null)
                ) {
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
    onLaunchBrushImportPicker: () -> Unit,
    onExportShareDocument: () -> Unit,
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

    val activeConfig = state.activeToolConfig
    val activeBrushDef = ProBrushEngine.definitionFor(activeConfig.tool)

    Column(modifier = Modifier.fillMaxSize()) {
        // LEVEL 1A — Ultra-Slim Top Bar (max 4 icon actions on right, Artsy|Eng toggle ONLY in SKETCH)
        if (!state.isFocusMode) {
            ProStudioTopBar(
                openTabs = state.openTabs,
                activeDocumentId = state.documentId,
                mode = state.mode,
                sketchSubMode = state.sketchSubMode,
                modeBadge = profile.badgeRo,
                pageCount = state.pages.size,
                onBackToLibrary = viewModel::backToLibrary,
                onSelectTab = viewModel::openDocument,
                onCloseTab = viewModel::closeTab,
                onNewTabRequest = { viewModel.setShowCreateInEditor(true) },
                onSelectSketchSubMode = viewModel::setSketchSubMode,
                onToggleLayersOrPages = {
                    if (state.mode == DocumentMode.NOTEBOOK) viewModel.togglePagesSidebar()
                    else viewModel.toggleLayersDrawer()
                },
                onToggleInsertSmart = viewModel::toggleInsertSmartPopover,
                onTogglePrecisionOrShare = {
                    if (state.mode == DocumentMode.NOTEBOOK) {
                        onExportShareDocument()
                    } else {
                        viewModel.togglePrecisionPopover()
                    }
                },
                onOpenSettings = viewModel::toggleSettingsDialog,
                onToggleFocusMode = viewModel::toggleFocusMode,
                onOpenDiagnostics = viewModel::toggleDiagnosticsDialog,
                onToggleDockEdge = viewModel::toggleToolbarDockEdge,
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            // 1. Unified 120Hz Pro Studio 6-Engine Native Canvas (>90% clean canvas)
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
                        onLassoTransformCommitted = { sIds, lIds, aIds, transform ->
                            viewModel.commitLassoTransform(sIds, lIds, aIds, transform)
                        },
                        strokeLookup = viewModel::getStrokeById,
                        attachedMasksLookup = viewModel::getAttachedEraserMasks,
                        onEraseSessionStarted = viewModel::beginEraseSession,
                        onEraseStep = { wx, wy, radius, tool -> viewModel.applyLiveEraseStep(wx, wy, radius, tool) },
                        onErasePathCommitted = viewModel::commitTwoPhaseErasePath,
                        onEraseSessionCommitted = viewModel::commitEraseSession,
                        onEraseSessionCanceled = viewModel::cancelEraseSession,
                        onSmartTapeCreated = viewModel::createSmartTape,
                        onSmartTapeTapped = viewModel::toggleSmartTape,
                        onSmartTapeLongPressed = viewModel::showSmartTapeContextMenu,
                        onSmartTapeDeletedByEraser = viewModel::deleteSmartTape,
                        onMathLabelSelected = viewModel::selectMathLabel,
                        onMathLabelTransformed = viewModel::updateMathLabelLive,
                        onMathLabelTransformFinished = viewModel::commitMathLabelTransform,
                        onMathLabelDeletedByEraser = viewModel::deleteMathLabel,
                        onTextToolEmptyTap = { wx, wy -> viewModel.openInsertTextDialog(wx, wy) },
                        onAiCardSelected = viewModel::selectAiCard,
                        onAiCardTransformed = viewModel::updateAiCardLive,
                        onAiCardTransformFinished = viewModel::commitAiCardTransform,
                        onAiCardDeletedByEraser = viewModel::deleteAiCard,
                        onCanvasDrawTouchStart = viewModel::onCanvasDrawTouchStart,
                        onCanvasDrawTouchEnd = viewModel::onCanvasDrawTouchEnd,
                        onFloodFillTapped = viewModel::applyFloodFillAt,
                        onLiquifyDrag = viewModel::applyLiquifyAt,
                        onPerfMetrics = viewModel::updatePerfMetrics,
                    )
                },
                update = { view ->
                    view.documentMode = state.mode
                    view.notebookPages = state.pages
                    view.activeBrushPreset = state.activeBrush
                    view.activeToolConfig = activeConfig
                    view.activeColorHex = activeConfig.colorHex
                    view.activeLayerId = state.activeLayerId
                    view.eyedropperActive = state.eyedropperActive
                    view.highlighterAutoStraight = activeConfig.params.autoStraighten || state.highlighterAutoStraight
                    view.shapeSnapEnabled = state.shapeSnapEnabled
                    view.scribbleToEraseEnabled = state.scribbleToEraseEnabled
                    view.showPerfHud = state.showPerfHud
                    view.rulerState = state.ruler
                    view.gridConfig = state.grid
                    view.symmetryConfig = state.symmetry
                    view.precisionGuides = state.precisionGuides
                    view.isDarkMode = state.isDarkMode
                    view.selectedStrokeIds = state.selectedStrokeIds
                    view.selectedMathLabelId = state.selectedMathLabelId
                    view.selectedMathLabelIds = state.selectedMathLabelIds
                    view.selectedAiCardId = state.selectedAiCardId
                    view.selectedAiCardIds = state.selectedAiCardIds
                    view.smartTapes = if (state.mode == DocumentMode.NOTEBOOK) state.smartTapes else emptyList()
                    view.canvasTextLabels = state.canvasTextLabels
                    view.pinnedAiCards = state.pinnedAiCards
                    view.importedPdfPath = state.importedFilePath
                    view.applyExternalViewport(state.viewport)
                    view.applyCacheMutation(state.lastCacheMutation)
                    @Suppress("UNUSED_VARIABLE")
                    val rev = state.renderRevision
                    view.updateSceneContent(state.layers, viewModel.strokeRTree)
                },
            )

            // LEVEL 1C — Procreate-style Side Quick-Sliders (ONLY in SKETCH and DRAWING)
            if (!state.isFocusMode && state.mode != DocumentMode.NOTEBOOK) {
                ProSideQuickSliders(
                    thickness = activeConfig.thickness,
                    minThickness = activeBrushDef.minThickness,
                    maxThickness = activeBrushDef.maxThickness,
                    opacity = activeConfig.params.opacity,
                    eyedropperActive = state.eyedropperActive,
                    activeColorHex = activeConfig.colorHex,
                    onThicknessChange = viewModel::setBrushWidth,
                    onOpacityChange = viewModel::setBrushOpacity,
                    onToggleEyedropper = viewModel::toggleEyedropper,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .displayCutoutPadding()
                        .padding(start = 10.dp),
                )
            }

            // LEVEL 1B — Xiaomi Canvas Floating Pill Dock (max 6–7 customizable vertical tool slots)
            if (!state.isFocusMode) {
                val dockAlign = if (state.toolbarDockedBottom) Alignment.BottomCenter else Alignment.TopCenter
                Column(
                    modifier = Modifier
                        .align(dockAlign)
                        .displayCutoutPadding()
                        .then(if (state.toolbarDockedBottom) Modifier.navigationBarsPadding() else Modifier)
                        .padding(vertical = 10.dp, horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Contextual bars ONLY when relevant tool/selection is active
                    if (state.mode == DocumentMode.NOTEBOOK && state.activeBrush.tool == BrushTool.SMART_TAPE) {
                        val pageTapes = state.smartTapes.filter { it.pageIndex == state.activePageIndex }
                        SmartTapeSecondaryBar(
                            tapeCount = pageTapes.size,
                            allRevealed = pageTapes.isNotEmpty() && pageTapes.all { it.revealed },
                            onToggleRevealAll = viewModel::toggleRevealAllSmartTapesOnPage,
                            onDeleteAllOnPage = viewModel::deleteAllSmartTapesOnPage,
                        )
                    }

                    SemanticLassoActionBar(
                        selectedCount = state.selectedStrokeIds.size + state.selectedMathLabelIds.size + state.selectedAiCardIds.size,
                        supportsMath = profile.hasCapability(WorkspaceCapability.MATH_FX),
                        onDuplicate = viewModel::duplicateSelectedStrokes,
                        onRecolor = viewModel::recolorSelectedStrokes,
                        onFlipHorizontal = viewModel::flipSelectedHorizontal,
                        onFlipVertical = viewModel::flipSelectedVertical,
                        onDelete = viewModel::deleteSelectedStrokes,
                        onExplain = viewModel::toggleAiDialog,
                        onCalculateMath = viewModel::calculateSelectedLassoStrokes,
                        onClearSelection = { viewModel.setLassoSelection(emptySet(), emptySet(), emptySet()) },
                    )

                    // LEVEL 2 — Dedicated Xiaomi Canvas Per-Tool Popover anchored cleanly right above the dock
                    if (state.showBrushPopover) {
                        XiaomiToolSettingsPopover(
                            config = activeConfig,
                            onUpdateConfig = viewModel::updateActiveToolConfig,
                            onSelectEraserMode = viewModel::selectBrush,
                            onOpenBrushLibrary = { viewModel.openBrushLibrary(startInStudio = false, slotIndex = null) },
                            onOpenBrushStudio = { viewModel.openBrushLibrary(startInStudio = true, slotIndex = null) },
                            onClose = viewModel::toggleBrushPopover,
                        )
                    }

                    // Bottom Floating Pill Dock
                    XiaomiCanvasPillDock(
                        dockSlots = state.dockSlots,
                        activeTool = state.activeBrush.tool,
                        toolConfigs = state.toolConfigs,
                        quickColors = state.quickColors,
                        canUndo = state.canUndo,
                        canRedo = state.canRedo,
                        autoMinimiseDock = state.autoMinimiseDock,
                        drawWithFingers = state.penSettings.fingerInputMode == FingerInputMode.DRAW_WITH_FINGER,
                        isMinimisedWhileDrawing = state.isDrawingActive,
                        onUndo = viewModel::undo,
                        onRedo = viewModel::redo,
                        onToolTap = viewModel::onDockToolTap,
                        onToolLongPress = { slotIdx, _ -> viewModel.onDockToolLongPress(slotIdx) },
                        onQuickColorTap = viewModel::selectColor,
                        onQuickColorLongPress = viewModel::saveActiveColorToQuickSlot,
                        onToggleColorWheel = viewModel::toggleColorPicker,
                        onInsertText = { viewModel.openInsertTextDialog() },
                        onInsertShape = { viewModel.insertVectorShape(ShapeType.RECTANGLE, viewportWidthPx, viewportHeightPx) },
                        onToggleAutoMinimise = viewModel::toggleAutoMinimiseDock,
                        onToggleDrawWithFingers = viewModel::toggleDrawWithFingers,
                        onOpenStylusSettings = viewModel::toggleSettingsDialog,
                        onToggleDockEdge = viewModel::toggleToolbarDockEdge,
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

            // Floating Reference Window (Drawing mode when enabled in Precision & Guides)
            if (!state.isFocusMode && state.mode == DocumentMode.DRAWING && state.precisionGuides.referenceWindowVisible) {
                ReferenceCanvasWindow(
                    contentBounds = state.contentBounds,
                    viewport = state.viewport,
                    viewportWidthPx = viewportWidthPx,
                    viewportHeightPx = viewportHeightPx,
                    onClose = { viewModel.updatePrecisionGuides(state.precisionGuides.copy(referenceWindowVisible = false)) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .displayCutoutPadding()
                        .padding(top = 12.dp, end = 12.dp),
                )
            }

            // 6. Smart Tape Long-Press Floating Context Menu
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

            // 7. Auto-Detected '=' Floating Math Result Chip (inserts value ONLY, never duplicate '=')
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

            // 7b. Floating Transform Action Bar above selected MathResultObject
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

            // 7b-2. Floating Action Bar directly above selected AI Explain Card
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

            // 7c. Discreet Performance HUD (FPS / Frame ms / Draw Calls)
            if (state.showPerfHud) {
                PerformanceHudBadge(
                    metrics = state.perfMetrics,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .displayCutoutPadding()
                        .then(if (state.isFocusMode) Modifier.statusBarsPadding() else Modifier)
                        .padding(start = 14.dp, top = 14.dp),
                )
            }

            // 7d-bis. Discreet indicator while ML Kit Math OCR offline model is downloading (no silent failure)
            if (state.mathOcrModelState == InkModelDownloadState.DOWNLOADING) {
                OcrModelDownloadingBadge(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .displayCutoutPadding()
                        .then(if (state.isFocusMode) Modifier.statusBarsPadding() else Modifier)
                        .padding(top = 14.dp, end = 14.dp),
                )
            }

            // 7d. Focus Pen Pro Transient 1s Gesture HUD Pill
            state.hudToastText?.let { hudText ->
                TransientGestureHudPill(
                    text = hudText,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .then(if (state.isFocusMode) Modifier.statusBarsPadding() else Modifier)
                        .padding(top = 14.dp),
                )
            }

            // LEVEL 2 — On-Demand Popovers & Drawers (auto-dismiss immediately on canvas stylus touch!)
            if (state.showBrushLibraryDrawer && !state.isFocusMode) {
                BrushLibraryStudioDrawer(
                    initialStudioTab = state.brushLibraryStartStudio,
                    mode = state.mode,
                    activeConfig = activeConfig,
                    activePressureCurve = state.penSettings.pressureCurve,
                    replacingSlotIndex = state.replacingDockSlotIndex,
                    artBrushPresets = state.artBrushPresets,
                    activeArtBrushId = state.activeArtBrushId,
                    brushImportStatus = state.brushImportStatus,
                    onSelectBrushFromLibrary = viewModel::selectBrushFromLibrary,
                    onSelectArtBrushPreset = viewModel::selectArtBrushPreset,
                    onLaunchBrushImportPicker = onLaunchBrushImportPicker,
                    onUpdateConfig = viewModel::updateActiveToolConfig,
                    onUpdatePressureCurve = viewModel::setBrushPressureCurve,
                    onSaveFavoritePreset = viewModel::saveFavoriteBrushPreset,
                    onClose = viewModel::closeBrushLibrary,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .displayCutoutPadding()
                        .padding(bottom = 86.dp),
                )
            }

            if (state.showColorPicker && !state.isFocusMode) {
                EnhancedColorPickerPanel(
                    activeColorHex = activeConfig.colorHex,
                    recentColors = state.recentColors,
                    eyedropperActive = state.eyedropperActive,
                    onColorSelected = viewModel::selectColor,
                    onToggleEyedropper = viewModel::toggleEyedropper,
                    onClose = viewModel::toggleColorPicker,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .displayCutoutPadding()
                        .padding(end = 18.dp, bottom = 86.dp),
                )
            }

            if (state.showPrecisionPopover && !state.isFocusMode && state.mode != DocumentMode.NOTEBOOK) {
                PrecisionGuidesPopover(
                    mode = state.mode,
                    profile = profile,
                    ruler = state.ruler,
                    grid = state.grid,
                    symmetry = state.symmetry,
                    guides = state.precisionGuides,
                    onToggleRuler = viewModel::toggleRuler,
                    onUpdateGrid = viewModel::updateGridConfig,
                    onUpdateSymmetry = viewModel::updateSymmetry,
                    onUpdateGuides = viewModel::updatePrecisionGuides,
                    onSelectProTool = viewModel::selectBrush,
                    onClose = viewModel::togglePrecisionPopover,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .displayCutoutPadding()
                        .padding(top = 10.dp, end = 14.dp),
                )
            }

            if (state.showInsertSmartPopover && !state.isFocusMode) {
                InsertSmartPopover(
                    profile = profile,
                    isAudioRecording = state.isAudioRecording,
                    sceneCount = state.scenes.size,
                    onInsertText = { viewModel.openInsertTextDialog() },
                    onInsertShape = { st -> viewModel.insertVectorShape(st, viewportWidthPx, viewportHeightPx) },
                    onImportFile = onLaunchImportPicker,
                    onOpenMath = { viewModel.openMathDialogWithExpression("") },
                    onOpenAi = viewModel::toggleAiDialog,
                    onSelectSmartTape = { viewModel.selectBrush(BrushTool.SMART_TAPE) },
                    onToggleAudioRecord = viewModel::toggleAudioRecording,
                    onPlayAudio = viewModel::playDocumentAudioFromStart,
                    onSaveScene = { viewModel.saveCurrentViewportAsScene(viewportWidthPx, viewportHeightPx) },
                    onNextScene = { viewModel.nextPresentationScene(viewportWidthPx, viewportHeightPx) },
                    onClose = viewModel::toggleInsertSmartPopover,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .displayCutoutPadding()
                        .padding(top = 10.dp, end = 14.dp),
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
                    onLayerHsbChange = viewModel::setLayerHsb,
                    onClose = viewModel::toggleLayersDrawer,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .displayCutoutPadding()
                        .navigationBarsPadding()
                        .padding(top = 10.dp, end = 14.dp),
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
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .displayCutoutPadding()
                        .navigationBarsPadding()
                        .padding(top = 10.dp, end = 14.dp),
                )
            }

            if (state.showDiagnosticsDialog) {
                HyperOsDiagnosticPanel(
                    snapshot = state.diagnostics,
                    onClose = viewModel::toggleDiagnosticsDialog,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            // Mode-Aware Stylus Radial Menu (Gentle Pinch)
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
                        "focus" -> viewModel.toggleFocusMode()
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

    if (state.showInsertTextDialog) {
        InsertTextBoxDialog(
            onConfirm = { text -> viewModel.insertTextBoxOnCanvas(text, viewportWidthPx, viewportHeightPx) },
            onDismiss = viewModel::dismissInsertTextDialog,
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
