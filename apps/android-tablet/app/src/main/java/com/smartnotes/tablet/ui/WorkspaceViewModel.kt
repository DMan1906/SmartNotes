package com.smartnotes.tablet.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.smartnotes.engine.ai.AiDeepLinkNavigator
import com.smartnotes.engine.ai.PinnedAiNoteCard
import com.smartnotes.engine.ai.SpatialSourceRef
import com.smartnotes.engine.brush.ArtBrushPreset
import com.smartnotes.engine.brush.BrushEngine
import com.smartnotes.engine.brush.BrushPreset
import com.smartnotes.engine.brush.ContinuousArcResampler
import com.smartnotes.engine.brush.ProBrushEngine
import com.smartnotes.engine.brush.StrokeSplitter
import com.smartnotes.engine.brush.ToolConfig
import com.smartnotes.engine.grid.DynamicGridType
import com.smartnotes.engine.grid.GridConfig
import com.smartnotes.engine.layer.LayerStackManager
import com.smartnotes.engine.math.EqualsSignDetector
import com.smartnotes.engine.math.OfflineMathEvaluator
import com.smartnotes.engine.model.BlendModeType
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.CameraViewport
import com.smartnotes.engine.model.CanvasLayer
import com.smartnotes.engine.model.CanvasScene
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.LayerKind
import com.smartnotes.engine.model.PageOrientation
import com.smartnotes.engine.model.PageTemplate
import com.smartnotes.engine.model.PressureCurve
import com.smartnotes.engine.model.ShapeType
import com.smartnotes.engine.model.SketchSubMode
import com.smartnotes.engine.model.StrokeBrushParams
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import com.smartnotes.engine.notebook.NotebookPage
import com.smartnotes.engine.notebook.NotebookPageLayout
import com.smartnotes.engine.notebook.NotebookPageManager
import com.smartnotes.engine.notebook.PageSizePreset
import com.smartnotes.engine.profile.FormFactorOverride
import com.smartnotes.engine.profile.WorkspaceCapability
import com.smartnotes.engine.profile.WorkspaceToolProfile
import com.smartnotes.engine.smart.LassoSelectionController
import com.smartnotes.engine.smart.LassoTransform
import com.smartnotes.engine.smart.ShapeSnapRecognizer
import com.smartnotes.engine.smart.SmartTapeBlock
import com.smartnotes.engine.spatial.SceneNavigator
import com.smartnotes.engine.spatial.SpatialEntry
import com.smartnotes.engine.spatial.SpatialRTree
import com.smartnotes.engine.stylus.FocusPenInputController
import com.smartnotes.engine.stylus.FocusPenSettings
import com.smartnotes.engine.stylus.HyperOsDiagnosticSnapshot
import com.smartnotes.engine.stylus.PenAction
import com.smartnotes.engine.stylus.RadialMenuState
import com.smartnotes.engine.stylus.SlideGestureTarget
import com.smartnotes.engine.tools.LiquifyEngine
import com.smartnotes.engine.tools.PrecisionGuidesState
import com.smartnotes.engine.tools.RulerState
import com.smartnotes.engine.tools.SymmetryConfig
import com.smartnotes.engine.tools.SymmetryEngine
import com.smartnotes.engine.tools.SymmetryMode
import com.smartnotes.tablet.audio.AudioRecorderPlayer
import com.smartnotes.tablet.data.local.BrushPresetEntity
import com.smartnotes.tablet.data.local.CanvasAiNoteEntity
import com.smartnotes.tablet.data.local.CanvasTextLabelEntity
import com.smartnotes.tablet.data.local.DockSlotEntity
import com.smartnotes.tablet.data.local.DocumentEntity
import com.smartnotes.tablet.data.local.FolderEntity
import com.smartnotes.tablet.data.local.LayerEntity
import com.smartnotes.tablet.data.local.PageEntity
import com.smartnotes.tablet.data.local.SceneEntity
import com.smartnotes.tablet.data.local.SmartNotesDatabase
import com.smartnotes.tablet.data.local.SmartTapeEntity
import com.smartnotes.tablet.data.local.StrokeEntity
import com.smartnotes.tablet.data.local.ThumbnailGenerator
import com.smartnotes.tablet.data.local.ToolConfigEntity
import com.smartnotes.tablet.ink.ArtBrushLibraryManager
import com.smartnotes.tablet.ink.CanvasPerfMetrics
import com.smartnotes.tablet.ink.FocusPenGestureManager
import com.smartnotes.tablet.ink.FocusPenHardwareCommand
import com.smartnotes.tablet.ink.FocusPenMappedAction
import com.smartnotes.tablet.math.InkModelDownloadState
import com.smartnotes.tablet.math.OnDeviceMathRecognizer
import com.smartnotes.tablet.ui.components.FloatingMathSuggestion
import com.smartnotes.tablet.ui.library.LibrarySection
import com.smartnotes.tablet.ui.library.LibrarySortOrder
import com.smartnotes.tablet.ui.library.NewDocumentSpec
import com.smartnotes.tablet.BuildConfig
import com.smartnotes.tablet.sync.AccountSyncClient
import com.smartnotes.tablet.sync.CloudAccountUiState
import com.smartnotes.tablet.updater.ApkValidator
import com.smartnotes.tablet.updater.GitHubUpdater
import com.smartnotes.tablet.updater.InstallLaunchResult
import com.smartnotes.tablet.updater.InstallSessionEvent
import com.smartnotes.tablet.updater.PackageInstallEventBus
import com.smartnotes.tablet.updater.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class AppScreen {
    LIBRARY,
    EDITOR,
}

sealed interface CanvasCacheMutation {
    val seq: Long
    data class IncrementalCommit(override val seq: Long, val strokes: List<VectorStroke>) : CanvasCacheMutation
    data class InvalidateRegion(
        override val seq: Long,
        val bounds: BoundingBox,
        val layerId: String? = null,
        val invalidatedStrokeIds: Set<String> = emptySet(),
    ) : CanvasCacheMutation
    data class InvalidateAll(override val seq: Long) : CanvasCacheMutation
}

data class AppUpdateUiState(
    val enabled: Boolean = BuildConfig.ENABLE_GITHUB_UPDATER,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val isInstalling: Boolean = false,
    val downloadProgress: Float = 0f,
    val availableUpdate: UpdateCheckResult? = null,
    val showUpdateDialog: Boolean = false,
    val downloadedApkPath: String? = null,
    val pendingPermissionIntent: android.content.Intent? = null,
    val installErrorTitle: String? = null,
    val installErrorDetail: String? = null,
    val isSignatureMismatch: Boolean = false,
    val statusMessage: String = "Versiune curentă: v${BuildConfig.VERSION_NAME}",
)

data class WorkspaceUiState(
    // Navigation & Library State
    val currentScreen: AppScreen = AppScreen.LIBRARY,
    val activeDocuments: List<DocumentEntity> = emptyList(),
    val trashedDocuments: List<DocumentEntity> = emptyList(),
    val folders: List<FolderEntity> = emptyList(),
    val selectedSection: LibrarySection = LibrarySection.ALL,
    val selectedFolderId: String? = null,
    val searchQuery: String = "",
    val sortOrder: LibrarySortOrder = LibrarySortOrder.UPDATED_DESC,
    val isGridView: Boolean = true,
    val openTabs: List<DocumentEntity> = emptyList(),

    // Active Editor Document State
    val documentId: String? = null,
    val documentTitle: String = "",
    val coverColorHex: String = "#8B5CF6FF",
    val mode: DocumentMode = DocumentMode.SKETCH,
    val sketchSubMode: SketchSubMode = SketchSubMode.ARTSY,
    val toolProfile: WorkspaceToolProfile = WorkspaceToolProfile.forMode(DocumentMode.SKETCH, SketchSubMode.ARTSY),
    val isDarkMode: Boolean = true,
    val isFocusMode: Boolean = false,
    val shapeSnapEnabled: Boolean = true,
    val scribbleToEraseEnabled: Boolean = false, // Fix 4: OFF by default, NOTEBOOK writing pens only
    val showPerfHud: Boolean = false,            // Fix 1: Performance HUD toggle in Settings
    val perfMetrics: CanvasPerfMetrics = CanvasPerfMetrics(),
    val hudToastText: String? = null,            // Fix 5: Transient 1s Focus Pen Pro gesture HUD pill
    val penSettings: FocusPenSettings = FocusPenSettings(),
    val activeBrush: BrushPreset = BrushEngine.defaultPreset(BrushTool.TECHNICAL_PEN),
    val toolConfigs: Map<BrushTool, ToolConfig> = ProBrushEngine.defaultToolConfigMap(),
    val dockSlots: List<BrushTool> = WorkspaceToolProfile.forMode(DocumentMode.SKETCH, SketchSubMode.ARTSY).defaultDockSlots,
    val quickColors: List<String> = listOf("#F8FAFCFF", "#EF4444FF", "#3B82F6FF", "#2DD4BFFF"),
    val activeColorHex: String = "#F8FAFCFF",
    val recentColors: List<String> = listOf("#F8FAFCFF", "#8B5CF6FF", "#38BDF8FF", "#34D399FF", "#FBBF24FF", "#F43F5EFF"),
    val layers: List<CanvasLayer> = emptyList(),
    val activeLayerId: String = "lyr_main",
    val pages: List<NotebookPage> = emptyList(),
    val activePageIndex: Int = 0,
    val scenes: List<CanvasScene> = emptyList(),
    val viewport: CameraViewport = CameraViewport(),
    val contentBounds: BoundingBox? = null,
    val ruler: RulerState = RulerState(),
    val grid: GridConfig = GridConfig(type = DynamicGridType.DOTS),
    val symmetry: SymmetryConfig = SymmetryConfig(),
    val precisionGuides: PrecisionGuidesState = PrecisionGuidesState(),
    val radialMenu: RadialMenuState = RadialMenuState(),
    val diagnostics: HyperOsDiagnosticSnapshot = HyperOsDiagnosticSnapshot(),
    val showLayersDrawer: Boolean = false,
    val showPagesSidebar: Boolean = false,
    val showColorPicker: Boolean = false,
    val showBrushPopover: Boolean = false,
    val showBrushLibraryDrawer: Boolean = false,
    val brushLibraryStartStudio: Boolean = false,
    val replacingDockSlotIndex: Int? = null,
    val showPrecisionPopover: Boolean = false,
    val showInsertSmartPopover: Boolean = false,
    val showGridPopover: Boolean = false,
    val showMathDialog: Boolean = false,
    val showAiDialog: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val showDiagnosticsDialog: Boolean = false,
    val showCreateInEditorDialog: Boolean = false,
    val showInsertTextDialog: Boolean = false,
    val pendingTextInsertWorldPos: Pair<Float, Float>? = null,
    val eyedropperActive: Boolean = false,
    val highlighterAutoStraight: Boolean = false,
    val toolbarDockedBottom: Boolean = true, // Xiaomi Canvas Bottom Floating Pill Dock by default
    val autoMinimiseDock: Boolean = false,
    val isDrawingActive: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val favoriteBrushPresets: List<BrushPresetEntity> = emptyList(),
    val artBrushPresets: List<ArtBrushPreset> = emptyList(),
    val activeArtBrushId: String? = null,
    val brushImportStatus: String? = null,
    val selectedStrokeIds: Set<String> = emptySet(),
    val selectedMathLabelId: String? = null,
    val selectedMathLabelIds: Set<String> = emptySet(),
    val editingMathLabelId: String? = null,
    val selectedAiCardId: String? = null,
    val selectedAiCardIds: Set<String> = emptySet(),
    val editingAiCardId: String? = null,
    val smartTapes: List<SmartTapeBlock> = emptyList(),
    val longPressedTape: Triple<SmartTapeBlock, Float, Float>? = null,
    val canvasTextLabels: List<CanvasTextLabelEntity> = emptyList(),
    val floatingMathSuggestion: FloatingMathSuggestion? = null,
    val mathDialogInitialText: String = "",
    val mathOcrModelState: InkModelDownloadState = InkModelDownloadState.NOT_CHECKED,
    val pinnedAiCards: List<PinnedAiNoteCard> = emptyList(),
    val importedFilePath: String? = null,
    val isAudioRecording: Boolean = false,
    val syncBackendUrl: String = "https://api.notes.example.com",
    val cloudAccount: CloudAccountUiState = CloudAccountUiState(),
    val formFactorOverride: FormFactorOverride = FormFactorOverride.AUTO,
    val appUpdate: AppUpdateUiState = AppUpdateUiState(),
    val lastCacheMutation: CanvasCacheMutation = CanvasCacheMutation.InvalidateAll(0L),
    val renderRevision: Long = 0L,
) {
    val activeToolConfig: ToolConfig
        get() = toolConfigs[activeBrush.tool] ?: ProBrushEngine.defaultToolConfig(activeBrush.tool)
}

class WorkspaceViewModel(application: Application) : AndroidViewModel(application) {
    private val db = SmartNotesDatabase.getInstance(application)
    private val json = Json { ignoreUnknownKeys = true }
    private val audioEngine = AudioRecorderPlayer(application)
    private val mathRecognizer = OnDeviceMathRecognizer()
    private val gitHubUpdater = GitHubUpdater(application)
    private val accountSyncClient = AccountSyncClient(application)
    private val artBrushLibraryManager = ArtBrushLibraryManager(application)
    private var equalsDetectJob: Job? = null
    private var hudClearJob: Job? = null
    private var autoSaveJob: Job? = null
    private var lastLassoMathBounds: BoundingBox? = null
    private var cacheMutationSeq: Long = 0L
    private var nextOrderIndex: Long = 1L
    private val viewportPrefs = application.getSharedPreferences("smartnotes_viewport_v1", android.content.Context.MODE_PRIVATE)

    private fun nextStrokeOrderIndex(): Long {
        val now = System.currentTimeMillis()
        nextOrderIndex = maxOf(nextOrderIndex + 1L, now)
        return nextOrderIndex
    }

    val focusPenController = FocusPenInputController()
    val focusPenGestureManager = FocusPenGestureManager(application)
    val strokeRTree = SpatialRTree<VectorStroke>()
    private var layerManager = LayerStackManager()
    private var pageManager = NotebookPageManager()
    private var sceneNavigator = SceneNavigator()

    @Volatile
    var isTextInputFocused: Boolean = false
        private set

    fun setTextInputFocused(focused: Boolean) {
        isTextInputFocused = focused
    }

    private sealed interface UndoableOp {
        data class StrokesBatchAdded(val strokes: List<VectorStroke>) : UndoableOp
        data class StrokesDeleted(val strokes: List<VectorStroke>) : UndoableOp
        data class EraseCommand(
            val removedStrokes: List<VectorStroke>,
            val addedSubStrokes: List<VectorStroke>,
            val removedTapes: List<SmartTapeBlock> = emptyList(),
            val removedLabels: List<CanvasTextLabelEntity> = emptyList(),
            val removedAiCards: List<PinnedAiNoteCard> = emptyList(),
        ) : UndoableOp
        data class AddEraserMaskCommand(
            val maskStroke: VectorStroke,
            val removedTapes: List<SmartTapeBlock> = emptyList(),
            val removedLabels: List<CanvasTextLabelEntity> = emptyList(),
            val removedAiCards: List<PinnedAiNoteCard> = emptyList(),
        ) : UndoableOp
        data class TransformSelectionCommand(
            val beforeStrokes: List<VectorStroke>,
            val afterStrokes: List<VectorStroke>,
            val addedClonedMasks: List<VectorStroke> = emptyList(),
            val beforeLabels: List<CanvasTextLabelEntity>,
            val afterLabels: List<CanvasTextLabelEntity>,
            val beforeAiCards: List<PinnedAiNoteCard>,
            val afterAiCards: List<PinnedAiNoteCard>,
        ) : UndoableOp
        data class DuplicateSelectionCommand(
            val addedStrokes: List<VectorStroke>,
            val addedLabels: List<CanvasTextLabelEntity>,
            val addedAiCards: List<PinnedAiNoteCard>,
        ) : UndoableOp
        data class LabelAdded(val label: CanvasTextLabelEntity) : UndoableOp
        data class LabelDeleted(val label: CanvasTextLabelEntity) : UndoableOp
        data class LabelUpdated(val before: CanvasTextLabelEntity, val after: CanvasTextLabelEntity) : UndoableOp
        data class SmartTapeAdded(val tape: SmartTapeBlock) : UndoableOp
        data class SmartTapeDeleted(val tape: SmartTapeBlock) : UndoableOp
        data class AiCardAdded(val card: PinnedAiNoteCard) : UndoableOp
        data class AiCardDeleted(val card: PinnedAiNoteCard) : UndoableOp
        data class AiCardUpdated(val before: PinnedAiNoteCard, val after: PinnedAiNoteCard) : UndoableOp
        data class LayersSnapshotChanged(
            val before: List<CanvasLayer>,
            val after: List<CanvasLayer>,
            val beforeActiveId: String,
            val afterActiveId: String,
        ) : UndoableOp
    }

    private class ActiveEraseSession {
        val originalRemovedById = LinkedHashMap<String, VectorStroke>()
        val currentAddedIds = LinkedHashSet<String>()
        val removedTapes = ArrayList<SmartTapeBlock>()
        val removedLabels = ArrayList<CanvasTextLabelEntity>()
        val removedAiCards = ArrayList<PinnedAiNoteCard>()
        var dirtyBounds: BoundingBox? = null

        fun expandDirty(box: BoundingBox) {
            dirtyBounds = dirtyBounds?.union(box) ?: box
        }

        val hasAnyChange: Boolean
            get() = originalRemovedById.isNotEmpty() ||
                removedTapes.isNotEmpty() ||
                removedLabels.isNotEmpty() ||
                removedAiCards.isNotEmpty()
    }

    private var activeEraseSession: ActiveEraseSession? = null

    private val loadedStrokes = LinkedHashMap<String, VectorStroke>()
    private val undoStack = ArrayDeque<UndoableOp>()
    private val redoStack = ArrayDeque<UndoableOp>()

    fun getStrokeById(strokeId: String): VectorStroke? = loadedStrokes[strokeId]

    fun getAttachedEraserMasks(selectedStrokeIds: Set<String>): List<VectorStroke> {
        val selected = selectedStrokeIds.mapNotNull { loadedStrokes[it] }
        return LassoSelectionController.findAttachedLocalMasks(selected, loadedStrokes.values)
    }

    private fun nextInvalidateAll(): CanvasCacheMutation.InvalidateAll =
        CanvasCacheMutation.InvalidateAll(++cacheMutationSeq)

    private fun nextInvalidateRegion(
        bounds: BoundingBox?,
        layerId: String? = null,
        invalidatedStrokeIds: Set<String> = emptySet(),
    ): CanvasCacheMutation =
        if (bounds != null) {
            CanvasCacheMutation.InvalidateRegion(++cacheMutationSeq, bounds, layerId, invalidatedStrokeIds)
        } else {
            CanvasCacheMutation.InvalidateAll(++cacheMutationSeq)
        }

    private fun nextIncrementalCommit(strokes: List<VectorStroke>): CanvasCacheMutation.IncrementalCommit =
        CanvasCacheMutation.IncrementalCommit(++cacheMutationSeq, strokes)

    private fun unionStrokeBounds(strokes: List<VectorStroke>): BoundingBox? {
        var acc: BoundingBox? = null
        for (s in strokes) {
            val padded = s.bbox.expandBy((s.baseWidth * 1.5f).coerceAtLeast(10f))
            acc = acc?.union(padded) ?: padded
        }
        return acc
    }

    private val _uiState = MutableStateFlow(WorkspaceUiState())
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()

    init {
        val savedServerUrl = accountSyncClient.loadSavedServerUrl()
        val savedAccount = accountSyncClient.loadSavedAccountState()
        val savedOverride = viewportPrefs.getString("form_factor_override", FormFactorOverride.AUTO.name)
            ?.let { runCatching { FormFactorOverride.valueOf(it) }.getOrNull() }
            ?: FormFactorOverride.AUTO
        _uiState.update {
            it.copy(
                syncBackendUrl = savedServerUrl,
                cloudAccount = savedAccount,
                formFactorOverride = savedOverride,
            )
        }
        observeLibraryData()
        observePackageInstallEvents()
        loadSavedToolConfigs()
        loadArtBrushLibrary()
        if (gitHubUpdater.isEnabled()) {
            checkForAppUpdate(silentIfUpToDate = true)
        }
    }

    private fun observePackageInstallEvents() {
        viewModelScope.launch {
            PackageInstallEventBus.events.collect { event ->
                when (event) {
                    is InstallSessionEvent.UserConfirmationLaunched -> {
                        _uiState.update { st ->
                            st.copy(
                                appUpdate = st.appUpdate.copy(
                                    isInstalling = false,
                                    statusMessage = "Confirmă actualizarea în fereastra de sistem Android / HyperOS.",
                                ),
                            )
                        }
                    }
                    is InstallSessionEvent.Success -> {
                        _uiState.update { st ->
                            st.copy(
                                appUpdate = st.appUpdate.copy(
                                    isInstalling = false,
                                    downloadedApkPath = null,
                                    installErrorTitle = null,
                                    installErrorDetail = null,
                                    isSignatureMismatch = false,
                                    statusMessage = "Actualizare instalată cu succes!",
                                ),
                            )
                        }
                    }
                    is InstallSessionEvent.Failure -> {
                        _uiState.update { st ->
                            st.copy(
                                appUpdate = st.appUpdate.copy(
                                    isInstalling = false,
                                    showUpdateDialog = true,
                                    installErrorTitle = "Eroare instalare (${event.statusLabel})",
                                    installErrorDetail = event.message,
                                    isSignatureMismatch = event.statusLabel == "STATUS_FAILURE_CONFLICT",
                                    statusMessage = "Instalare eșuată: ${event.statusLabel}",
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun loadSavedToolConfigs() {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = db.dao().getAllToolConfigs()
            if (saved.isEmpty()) return@launch
            val merged = ProBrushEngine.defaultToolConfigMap().toMutableMap()
            for (entity in saved) {
                val tool = runCatching { BrushTool.valueOf(entity.toolId.uppercase()) }.getOrNull() ?: continue
                val blend = runCatching { BlendModeType.valueOf(entity.blendMode.uppercase()) }.getOrDefault(BlendModeType.NORMAL)
                val params = runCatching { json.decodeFromString<StrokeBrushParams>(entity.paramsJson) }
                    .getOrDefault(ProBrushEngine.defaultToolConfig(tool).params)
                merged[tool] = ToolConfig(tool, entity.colorHex, entity.thickness, params, blend)
            }
            _uiState.update { st ->
                val activeCfg = merged[st.activeBrush.tool] ?: st.activeToolConfig
                st.copy(
                    toolConfigs = merged,
                    activeBrush = ProBrushEngine.toLegacyBrushPreset(activeCfg),
                    activeColorHex = activeCfg.colorHex,
                )
            }
        }
    }

    // --- GitHub Releases Auto-Updater (DMan1906/SmartNotes) ---
    fun checkForAppUpdate(silentIfUpToDate: Boolean = false) {
        if (!gitHubUpdater.isEnabled() || _uiState.value.appUpdate.isChecking) return
        _uiState.update { st ->
            st.copy(
                appUpdate = st.appUpdate.copy(
                    isChecking = true,
                    installErrorTitle = null,
                    installErrorDetail = null,
                    isSignatureMismatch = false,
                    statusMessage = if (silentIfUpToDate) st.appUpdate.statusMessage else "Se verifică GitHub Releases (${BuildConfig.GITHUB_REPO})...",
                ),
            )
        }
        viewModelScope.launch {
            gitHubUpdater.checkForUpdate()
                .onSuccess { res ->
                    _uiState.update { st ->
                        val msg = when {
                            res.updateAvailable -> "Actualizare disponibilă: v${res.latestVersion} (curent: v${res.currentVersion})"
                            res.noReleasePublishedYet -> "Versiune curentă: v${res.currentVersion} (niciun release publicat încă)"
                            else -> "Ești la zi (v${res.currentVersion})"
                        }
                        val versionChanged = res.latestVersion != st.appUpdate.availableUpdate?.latestVersion
                        st.copy(
                            appUpdate = st.appUpdate.copy(
                                isChecking = false,
                                availableUpdate = if (res.updateAvailable) res else null,
                                downloadedApkPath = if (versionChanged) null else st.appUpdate.downloadedApkPath,
                                showUpdateDialog = if (res.updateAvailable) true else st.appUpdate.showUpdateDialog,
                                statusMessage = msg,
                            ),
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { st ->
                        st.copy(
                            appUpdate = st.appUpdate.copy(
                                isChecking = false,
                                statusMessage = if (silentIfUpToDate) {
                                    "Versiune curentă: v${BuildConfig.VERSION_NAME}"
                                } else {
                                    "Verificare eșuată: ${err.message ?: "lipsă conexiune"}"
                                },
                            ),
                        )
                    }
                }
        }
    }

    fun dismissUpdateDialog() {
        _uiState.update { st ->
            st.copy(
                appUpdate = st.appUpdate.copy(
                    showUpdateDialog = false,
                    pendingPermissionIntent = null,
                ),
            )
        }
    }

    fun consumePendingUnknownSourcesIntent() {
        _uiState.update { st ->
            st.copy(appUpdate = st.appUpdate.copy(pendingPermissionIntent = null))
        }
    }

    /**
     * Auto-resume callback invoked immediately when the user returns from
     * `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` via ActivityResultLauncher.
     */
    fun resumePendingApkInstallAfterPermission() {
        val path = _uiState.value.appUpdate.downloadedApkPath ?: return
        val file = File(path)
        if (!file.exists()) return
        if (gitHubUpdater.canRequestPackageInstalls()) {
            viewModelScope.launch { launchInstallerAndUpdateStatus(file) }
        } else {
            _uiState.update { st ->
                st.copy(
                    appUpdate = st.appUpdate.copy(
                        isInstalling = false,
                        installErrorTitle = "Permisiune neacordată",
                        installErrorDetail = "Permisiunea „Instalează aplicații necunoscute” nu a fost activată pentru Smart Notes.",
                        statusMessage = "Activează „Permite din această sursă” în Setări pentru a instala actualizarea.",
                    ),
                )
            }
        }
    }

    fun downloadAndInstallAppUpdate() {
        val st = _uiState.value.appUpdate
        if (!st.enabled || st.isDownloading || st.isInstalling) return

        val existingPath = st.downloadedApkPath
        if (existingPath != null) {
            val existingFile = File(existingPath)
            if (existingFile.exists() && existingFile.length() > ApkValidator.MIN_VALID_APK_SIZE_BYTES) {
                viewModelScope.launch { launchInstallerAndUpdateStatus(existingFile) }
                return
            }
        }

        val url = st.availableUpdate?.apkDownloadUrl ?: return
        _uiState.update { cur ->
            cur.copy(
                appUpdate = cur.appUpdate.copy(
                    isDownloading = true,
                    isInstalling = false,
                    downloadProgress = 0f,
                    installErrorTitle = null,
                    installErrorDetail = null,
                    isSignatureMismatch = false,
                    statusMessage = "Se descarcă APK v${st.availableUpdate.latestVersion}...",
                ),
            )
        }
        viewModelScope.launch {
            gitHubUpdater.downloadApk(url) { progress ->
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            downloadProgress = progress,
                            statusMessage = "Se descarcă APK... ${(progress * 100).toInt()}%",
                        ),
                    )
                }
            }.onSuccess { file ->
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            isDownloading = false,
                            downloadProgress = 1f,
                            downloadedApkPath = file.absolutePath,
                            statusMessage = "Se validează integritatea și semnătura APK...",
                        ),
                    )
                }
                launchInstallerAndUpdateStatus(file)
            }.onFailure { err ->
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            isDownloading = false,
                            isInstalling = false,
                            downloadProgress = 0f,
                            installErrorTitle = "Eroare descărcare APK",
                            installErrorDetail = err.message ?: "Descărcarea a eșuat.",
                            statusMessage = "Eroare descărcare: ${err.message ?: "necunoscută"}",
                        ),
                    )
                }
            }
        }
    }

    private suspend fun launchInstallerAndUpdateStatus(apkFile: File) {
        _uiState.update { cur ->
            cur.copy(
                appUpdate = cur.appUpdate.copy(
                    isInstalling = true,
                    installErrorTitle = null,
                    installErrorDetail = null,
                    isSignatureMismatch = false,
                    statusMessage = "Se pregătește sesiunea PackageInstaller...",
                ),
            )
        }
        when (val result = gitHubUpdater.installApk(apkFile)) {
            is InstallLaunchResult.SessionCommitted -> {
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            isInstalling = true,
                            downloadedApkPath = apkFile.absolutePath,
                            statusMessage = "Sesiune #${result.sessionId} pornită — aștept confirmarea sistemului...",
                        ),
                    )
                }
            }
            InstallLaunchResult.FallbackIntentLaunched -> {
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            isInstalling = false,
                            downloadedApkPath = apkFile.absolutePath,
                            statusMessage = "Installer pornit prin FileProvider — confirmă actualizarea.",
                        ),
                    )
                }
            }
            is InstallLaunchResult.NeedsUnknownSourcesPermission -> {
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            isInstalling = false,
                            downloadedApkPath = apkFile.absolutePath,
                            pendingPermissionIntent = result.settingsIntent,
                            statusMessage = "Activează „Permite din această sursă” — instalarea va relua automat la revenire.",
                        ),
                    )
                }
            }
            is InstallLaunchResult.ValidationFailed -> {
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            isInstalling = false,
                            showUpdateDialog = true,
                            downloadedApkPath = if (result.isSignatureMismatch) apkFile.absolutePath else null,
                            installErrorTitle = result.title,
                            installErrorDetail = result.message,
                            isSignatureMismatch = result.isSignatureMismatch,
                            statusMessage = "${result.title}: ${result.message}",
                        ),
                    )
                }
            }
            is InstallLaunchResult.SessionError -> {
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            isInstalling = false,
                            showUpdateDialog = true,
                            installErrorTitle = "Eroare PackageInstaller",
                            installErrorDetail = result.message,
                            statusMessage = result.message,
                        ),
                    )
                }
            }
            InstallLaunchResult.FileMissing -> {
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            isInstalling = false,
                            downloadedApkPath = null,
                            statusMessage = "Fișierul APK lipsește. Apasă din nou pentru descărcare.",
                        ),
                    )
                }
            }
            InstallLaunchResult.Disabled -> {
                _uiState.update { cur ->
                    cur.copy(
                        appUpdate = cur.appUpdate.copy(
                            isInstalling = false,
                            statusMessage = "Actualizările GitHub sunt dezactivate în acest build.",
                        ),
                    )
                }
            }
        }
    }

    private fun observeLibraryData() {
        viewModelScope.launch {
            db.dao().observeActiveDocuments().collect { docs ->
                _uiState.update { st ->
                    // Keep open tabs synchronized with latest titles/metadata
                    val docMap = docs.associateBy { it.id }
                    val updatedTabs = st.openTabs.mapNotNull { docMap[it.id] }
                    st.copy(activeDocuments = docs, openTabs = updatedTabs)
                }
            }
        }
        viewModelScope.launch {
            db.dao().observeTrashedDocuments().collect { trashed ->
                _uiState.update { it.copy(trashedDocuments = trashed) }
            }
        }
        viewModelScope.launch {
            db.dao().observeFolders().collect { folders ->
                _uiState.update { it.copy(folders = folders) }
            }
        }
        viewModelScope.launch {
            db.dao().observeBrushPresets().collect { presets ->
                _uiState.update { it.copy(favoriteBrushPresets = presets) }
            }
        }
        viewModelScope.launch {
            mathRecognizer.modelState.collect { st ->
                _uiState.update { it.copy(mathOcrModelState = st) }
            }
        }
    }

    // --- Library Navigation & Organization ---
    fun selectLibrarySection(section: LibrarySection, folderId: String?) {
        _uiState.update { it.copy(selectedSection = section, selectedFolderId = folderId) }
    }

    fun setSearchQuery(q: String) {
        _uiState.update { it.copy(searchQuery = q) }
    }

    fun setSortOrder(order: LibrarySortOrder) {
        _uiState.update { it.copy(sortOrder = order) }
    }

    fun toggleGridView() {
        _uiState.update { it.copy(isGridView = !it.isGridView) }
    }

    fun backToLibrary() {
        saveActiveDocumentThumbnailAsync()
        clearActiveCanvasState()
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.LIBRARY,
                showLayersDrawer = false,
                showPagesSidebar = false,
                showColorPicker = false,
                showBrushPopover = false,
                showGridPopover = false,
            )
        }
    }

    /**
     * Bug 2: Strictly clears all active document/canvas in-memory state on doc switch or exit
     * so Smart Tapes, selections, math suggestions, or strokes NEVER leak across workspaces!
     */
    private fun clearActiveCanvasState() {
        equalsDetectJob?.cancel()
        strokeRTree.clear()
        loadedStrokes.clear()
        undoStack.clear()
        redoStack.clear()
        _uiState.update {
            it.copy(
                smartTapes = emptyList(),
                longPressedTape = null,
                canvasTextLabels = emptyList(),
                pinnedAiCards = emptyList(),
                selectedStrokeIds = emptySet(),
                selectedMathLabelId = null,
                selectedMathLabelIds = emptySet(),
                editingMathLabelId = null,
                selectedAiCardId = null,
                selectedAiCardIds = emptySet(),
                editingAiCardId = null,
                floatingMathSuggestion = null,
            )
        }
    }

    fun createFolder(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().upsertFolder(
                FolderEntity(
                    id = "fld_${UUID.randomUUID().toString().take(8)}",
                    name = name,
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun createAndOpenDocument(spec: NewDocumentSpec) {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val docId = "doc_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val baseW = if (spec.orientation == PageOrientation.LANDSCAPE) {
                spec.pageSizePreset.heightPt
            } else {
                spec.pageSizePreset.widthPt
            }
            val baseH = if (spec.orientation == PageOrientation.LANDSCAPE) {
                spec.pageSizePreset.widthPt
            } else {
                spec.pageSizePreset.heightPt
            }

            val thumbPath = ThumbnailGenerator.generateAndSave(
                context = getApplication(),
                documentId = docId,
                mode = spec.mode,
                coverColorHex = spec.coverColorHex,
                strokes = emptyList(),
            )

            val docEntity = DocumentEntity(
                id = docId,
                title = spec.title,
                mode = spec.mode.name.lowercase(),
                defaultTemplate = spec.template.name.lowercase(),
                pageSizePreset = spec.pageSizePreset.name,
                pageOrientation = spec.orientation.name.lowercase(),
                coverColorHex = spec.coverColorHex,
                folderId = spec.folderId,
                thumbnailPath = thumbPath,
                createdAt = now,
                updatedAt = now,
                lastOpenedAt = now,
            )
            db.dao().upsertDocument(docEntity)

            if (spec.mode == DocumentMode.NOTEBOOK) {
                db.dao().upsertPages(
                    listOf(
                        PageEntity(
                            id = UUID.randomUUID().toString(),
                            documentId = docId,
                            pageIndex = 0,
                            widthPt = baseW,
                            heightPt = baseH,
                            template = spec.template.name.lowercase(),
                        ),
                    ),
                )
            }

            val defaultLayers = listOf(
                LayerEntity("lyr_main_$docId", docId, "Layer 1", "ink", 0, true, false, 1f, "normal", false, false, false),
                LayerEntity("lyr_ai_$docId", docId, "AI Notes", "ai_notes", 1, true, false, 1f, "normal", false, false, false),
            )
            db.dao().upsertLayers(defaultLayers)

            withContext(Dispatchers.Main) {
                openDocument(docId)
            }
        }
    }

    fun importDocumentFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            val resolver = ctx.contentResolver
            val mime = resolver.getType(uri) ?: "application/pdf"
            var displayName = "Document importat"
            runCatching {
                resolver.query(uri, null, null, null, null)?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) {
                        displayName = cursor.getString(idx) ?: displayName
                    }
                }
            }

            val docId = "doc_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val importsDir = File(ctx.filesDir, "imports").apply { mkdirs() }
            val destFile = File(importsDir, "${docId}_${displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}")
            val copyResult = runCatching {
                val inputStream = resolver.openInputStream(uri)
                    ?: throw IllegalStateException("Nu am putut deschide fișierul selectat.")
                inputStream.use { input ->
                    FileOutputStream(destFile).use { output -> input.copyTo(output) }
                }
            }
            if (copyResult.isFailure) {
                withContext(Dispatchers.Main) {
                    showTransientHud("Eroare import: ${copyResult.exceptionOrNull()?.message ?: "fișier inaccesibil"}")
                }
                return@launch
            }

            val now = System.currentTimeMillis()
            val thumb = ThumbnailGenerator.generateAndSave(ctx, docId, DocumentMode.NOTEBOOK, "#38BDF8FF", emptyList())
            val entity = DocumentEntity(
                id = docId,
                title = displayName,
                mode = DocumentMode.NOTEBOOK.name.lowercase(),
                defaultTemplate = PageTemplate.BLANK.name.lowercase(),
                coverColorHex = "#38BDF8FF",
                isImported = true,
                importedFilePath = destFile.absolutePath,
                importedMimeType = mime,
                thumbnailPath = thumb,
                createdAt = now,
                updatedAt = now,
                lastOpenedAt = now,
            )
            db.dao().upsertDocument(entity)
            db.dao().upsertPages(
                listOf(
                    PageEntity(
                        id = UUID.randomUUID().toString(),
                        documentId = docId,
                        pageIndex = 0,
                        widthPt = PageSizePreset.A4.widthPt,
                        heightPt = PageSizePreset.A4.heightPt,
                        template = PageTemplate.BLANK.name.lowercase(),
                        sourceAssetId = docId,
                        sourcePageNumber = 1,
                    ),
                ),
            )
            db.dao().upsertLayers(
                listOf(
                    LayerEntity("lyr_main_$docId", docId, "Adnotări", "ink", 0, true, false, 1f, "normal", false, false, false),
                    LayerEntity("lyr_ai_$docId", docId, "AI Notes", "ai_notes", 1, true, false, 1f, "normal", false, false, false),
                ),
            )
            withContext(Dispatchers.Main) { openDocument(docId) }
        }
    }

    fun openDocument(documentId: String) {
        saveActiveDocumentThumbnailAsync()
        viewModelScope.launch(Dispatchers.IO) {
            val doc = db.dao().getDocumentById(documentId) ?: return@launch
            db.dao().touchLastOpened(documentId, System.currentTimeMillis())

            val mode = when (doc.mode) {
                "notebook" -> DocumentMode.NOTEBOOK
                "drawing" -> DocumentMode.DRAWING
                else -> DocumentMode.SKETCH
            }

            val storedPages = db.dao().getPages(documentId).map { pe ->
                NotebookPage(
                    id = pe.id,
                    pageIndex = pe.pageIndex,
                    widthPt = pe.widthPt,
                    heightPt = pe.heightPt,
                    template = runCatching { PageTemplate.valueOf(pe.template.uppercase()) }.getOrDefault(PageTemplate.DOTTED),
                    marginLeftRatio = pe.marginLeftRatio,
                    marginRightRatio = pe.marginRightRatio,
                    sourceAssetId = pe.sourceAssetId,
                    sourcePageNumber = pe.sourcePageNumber,
                )
            }
            val pages = if (mode == DocumentMode.NOTEBOOK && storedPages.isEmpty()) {
                listOf(NotebookPage(pageIndex = 0))
            } else {
                storedPages
            }

            val storedLayers = db.dao().getLayers(documentId).map { le ->
                CanvasLayer(
                    layerId = le.layerId,
                    name = le.name,
                    kind = runCatching { LayerKind.valueOf(le.kind.uppercase()) }.getOrDefault(LayerKind.INK),
                    order = le.sortOrder,
                    visible = le.visible,
                    locked = le.locked,
                    opacity = le.opacity,
                    blendMode = runCatching { BlendModeType.valueOf(le.blendMode.uppercase()) }.getOrDefault(BlendModeType.NORMAL),
                    alphaLock = le.alphaLock,
                    clippingMask = le.clippingMask,
                    isReferenceLayer = le.isReferenceLayer,
                )
            }
            val layers = storedLayers.ifEmpty {
                listOf(
                    CanvasLayer(layerId = "lyr_main_$documentId", name = "Layer 1", kind = LayerKind.INK, order = 0),
                    CanvasLayer(layerId = "lyr_ai_$documentId", name = "AI Notes", kind = LayerKind.AI_NOTES, order = 1),
                )
            }

            val storedScenes = db.dao().getScenes(documentId).map { se ->
                CanvasScene(se.id, se.name, se.sortOrder, se.x, se.y, se.width, se.height)
            }

            val storedTapes = if (mode == DocumentMode.NOTEBOOK) {
                db.dao().getSmartTapes(documentId).map { te ->
                    SmartTapeBlock(
                        tapeId = te.tapeId,
                        documentId = te.documentId,
                        pageIndex = te.pageIndex,
                        layerId = te.layerId,
                        bbox = BoundingBox(te.minX, te.minY, te.maxX, te.maxY),
                        revealed = te.isRevealed,
                    )
                }
            } else {
                emptyList()
            }

            val rawStoredLabels = db.dao().getCanvasTextLabels(documentId)
            val rawStoredAiCards = db.dao().getAiNoteCards(documentId).map { it.toDomainCard() }

            // Auto-rescue pass on opening NOTEBOOK: pull any off-page labels or AI cards safely back inside pageBounds!
            val storedLabels = if (mode == DocumentMode.NOTEBOOK && pages.isNotEmpty()) {
                rawStoredLabels.map { lbl ->
                    val pBounds = NotebookPageLayout.pageBounds(pages, lbl.pageIndex)
                        ?: NotebookPageLayout.allPageBounds(pages).firstOrNull()?.second
                    if (pBounds != null && !NotebookPageLayout.isStrictlyInsidePage(lbl.worldBoundingBox(), pBounds)) {
                        val curBox = lbl.worldBoundingBox()
                        val safe = NotebookPageLayout.computeSafePlacementBounds(curBox, pBounds, padding = 16f)
                        val baselineOffset = lbl.worldY - curBox.minY
                        val rescued = lbl.copy(
                            worldX = safe.minX + 6f,
                            worldY = safe.minY + baselineOffset,
                            width = safe.width.coerceAtLeast(40f),
                        )
                        db.dao().upsertCanvasTextLabel(rescued)
                        rescued
                    } else {
                        lbl
                    }
                }
            } else {
                rawStoredLabels
            }

            val storedAiCards = if (mode == DocumentMode.NOTEBOOK && pages.isNotEmpty()) {
                rawStoredAiCards.map { card ->
                    val pBounds = NotebookPageLayout.pageBounds(pages, card.pageIndex)
                        ?: NotebookPageLayout.allPageBounds(pages).firstOrNull()?.second
                    if (pBounds != null && !NotebookPageLayout.isStrictlyInsidePage(card.worldBoundingBox(), pBounds)) {
                        val safe = NotebookPageLayout.computeSafePlacementBounds(card.worldBoundingBox(), pBounds, padding = 16f)
                        val rescued = card.copy(
                            cardX = safe.minX,
                            cardY = safe.minY,
                            width = (safe.width / card.scale.coerceAtLeast(0.2f)).coerceIn(PinnedAiNoteCard.MIN_WIDTH, PinnedAiNoteCard.MAX_WIDTH),
                            height = (safe.height / card.scale.coerceAtLeast(0.2f)).coerceIn(PinnedAiNoteCard.MIN_HEIGHT, PinnedAiNoteCard.MAX_HEIGHT),
                        )
                        db.dao().upsertAiNoteCard(rescued.toEntity(documentId))
                        rescued
                    } else {
                        card
                    }
                }
            } else {
                rawStoredAiCards
            }

            val storedStrokes = db.dao().getStrokes(documentId).mapNotNull { se ->
                runCatching {
                    val pts = json.decodeFromString<List<StrokePoint>>(se.pointsJson)
                    val parsedParams = se.brushParamsJson?.let { raw ->
                        runCatching { json.decodeFromString<StrokeBrushParams>(raw) }.getOrNull()
                    }
                    VectorStroke(
                        strokeId = se.strokeId,
                        layerId = se.layerId,
                        tool = runCatching { BrushTool.valueOf(se.tool.uppercase()) }.getOrDefault(BrushTool.TECHNICAL_PEN),
                        color = se.color,
                        baseWidth = se.baseWidth,
                        blendMode = runCatching { BlendModeType.valueOf(se.blendMode.uppercase()) }.getOrDefault(BlendModeType.NORMAL),
                        createdAt = se.createdAt,
                        audioOffsetMs = se.audioOffsetMs,
                        bbox = BoundingBox(se.minX, se.minY, se.maxX, se.maxY),
                        points = pts,
                        pageIndex = se.pageIndex,
                        shapeType = runCatching { ShapeType.valueOf(se.shapeType.uppercase()) }.getOrDefault(ShapeType.FREEHAND),
                        brushParams = parsedParams,
                        isEraserMask = se.isEraserMask,
                        eraserSoftness = se.eraserSoftness,
                        orderIndex = if (se.orderIndex > 0L) se.orderIndex else se.createdAt,
                    )
                }.getOrNull()
            }

            val profileForMode = WorkspaceToolProfile.forMode(mode, _uiState.value.sketchSubMode)
            val modeKey = dockModeKey(mode, _uiState.value.sketchSubMode)
            val savedDockSlots = db.dao().getDockSlots(modeKey)
                .mapNotNull { slot -> runCatching { BrushTool.valueOf(slot.toolId.uppercase()) }.getOrNull() }
                .takeIf { it.isNotEmpty() } ?: profileForMode.defaultDockSlots

            withContext(Dispatchers.Main) {
                clearActiveCanvasState()
                layerManager = LayerStackManager(layers)
                pageManager = NotebookPageManager(pages.ifEmpty { listOf(NotebookPage(pageIndex = 0)) })
                sceneNavigator = SceneNavigator(storedScenes)
                nextOrderIndex = (storedStrokes.maxOfOrNull { maxOf(it.orderIndex, it.createdAt) } ?: 0L) + 1L
                for (s in storedStrokes) {
                    loadedStrokes[s.strokeId] = s
                    strokeRTree.insert(SpatialEntry(s.strokeId, s.bbox, s))
                    if (s.isEraserMask) {
                        undoStack.addLast(UndoableOp.AddEraserMaskCommand(s))
                    } else {
                        undoStack.addLast(UndoableOp.StrokesBatchAdded(listOf(s)))
                    }
                }

                // Bug 1: Rebuild WorkspaceToolProfile strictly for this document's mode & coerce active tool
                val profile = profileForMode
                val coercedTool = profile.coerceTool(_uiState.value.activeBrush.tool)
                focusPenController.setActiveTool(coercedTool)
                val toolCfg = _uiState.value.toolConfigs[coercedTool] ?: ProBrushEngine.defaultToolConfig(coercedTool)
                val coercedBrush = ProBrushEngine.toLegacyBrushPreset(toolCfg)

                // Restore saved viewport for this document if available, else frame nicely
                val savedZoom = viewportPrefs.getFloat("vp_z_${doc.id}", -1f)
                val initialViewport = if (savedZoom > 0.05f) {
                    CameraViewport(
                        offsetX = viewportPrefs.getFloat("vp_x_${doc.id}", 640f),
                        offsetY = viewportPrefs.getFloat("vp_y_${doc.id}", if (mode == DocumentMode.NOTEBOOK) 60f else 400f),
                        zoom = savedZoom.coerceIn(0.08f, 12f),
                    )
                } else if (mode == DocumentMode.NOTEBOOK) {
                    CameraViewport(offsetX = 640f, offsetY = 60f, zoom = 1.15f)
                } else {
                    CameraViewport(offsetX = 640f, offsetY = 400f, zoom = 1.0f)
                }

                _uiState.update { st ->
                    val tabs = if (st.openTabs.any { it.id == doc.id }) st.openTabs else st.openTabs + doc
                    st.copy(
                        currentScreen = AppScreen.EDITOR,
                        openTabs = tabs,
                        documentId = doc.id,
                        documentTitle = doc.title,
                        coverColorHex = doc.coverColorHex,
                        mode = mode,
                        toolProfile = profile,
                        dockSlots = savedDockSlots,
                        activeBrush = coercedBrush,
                        activeColorHex = toolCfg.colorHex,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                        layers = layerManager.getLayers(),
                        activeLayerId = layerManager.getActiveLayer().layerId,
                        pages = if (mode == DocumentMode.NOTEBOOK) pageManager.getPages() else emptyList(),
                        activePageIndex = 0,
                        scenes = sceneNavigator.getScenes(),
                        smartTapes = storedTapes,
                        canvasTextLabels = storedLabels,
                        pinnedAiCards = storedAiCards,
                        viewport = initialViewport,
                        contentBounds = strokeRTree.contentBounds(),
                        importedFilePath = doc.importedFilePath,
                        selectedStrokeIds = emptySet(),
                        floatingMathSuggestion = null,
                        longPressedTape = null,
                        showLayersDrawer = false,
                        showPagesSidebar = false,
                        showBrushPopover = false,
                        showGridPopover = false,
                        lastCacheMutation = nextInvalidateAll(),
                        renderRevision = st.renderRevision + 1,
                    )
                }
            }
        }
    }

    fun closeTab(documentId: String) {
        val current = _uiState.value
        val remaining = current.openTabs.filterNot { it.id == documentId }
        if (current.documentId == documentId) {
            saveActiveDocumentThumbnailAsync()
            if (remaining.isNotEmpty()) {
                _uiState.update { it.copy(openTabs = remaining) }
                openDocument(remaining.last().id)
            } else {
                _uiState.update {
                    it.copy(openTabs = emptyList(), documentId = null, currentScreen = AppScreen.LIBRARY)
                }
            }
        } else {
            _uiState.update { it.copy(openTabs = remaining) }
        }
    }

    fun renameDocument(id: String, newTitle: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().renameDocument(id, newTitle, System.currentTimeMillis())
        }
    }

    fun toggleFavorite(id: String, favorite: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { db.dao().setFavorite(id, favorite) }
    }

    fun moveDocumentToFolder(id: String, folderId: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().moveDocumentToFolder(id, folderId, System.currentTimeMillis())
        }
    }

    fun updateDocumentTags(id: String, tagsCsv: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().updateTags(id, tagsCsv, System.currentTimeMillis())
        }
    }

    fun duplicateDocument(sourceId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val src = db.dao().getDocumentById(sourceId) ?: return@launch
            val newId = "doc_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val now = System.currentTimeMillis()
            db.dao().upsertDocument(
                src.copy(
                    id = newId,
                    title = "${src.title} (Copie)",
                    createdAt = now,
                    updatedAt = now,
                    lastOpenedAt = now,
                ),
            )
            val pages = db.dao().getPages(sourceId).map { it.copy(id = UUID.randomUUID().toString(), documentId = newId) }
            val layers = db.dao().getLayers(sourceId).map { it.copy(layerId = "${it.layerId}_cp", documentId = newId) }
            val strokes = db.dao().getStrokes(sourceId).map {
                it.copy(strokeId = "str_${UUID.randomUUID().toString().take(12)}", documentId = newId, layerId = "${it.layerId}_cp")
            }
            val aiCards = db.dao().getAiNoteCards(sourceId).map {
                it.copy(id = "ai_${UUID.randomUUID().toString().take(8)}", documentId = newId, layerId = "${it.layerId}_cp")
            }
            if (pages.isNotEmpty()) db.dao().upsertPages(pages)
            if (layers.isNotEmpty()) db.dao().upsertLayers(layers)
            if (strokes.isNotEmpty()) db.dao().upsertStrokes(strokes)
            if (aiCards.isNotEmpty()) db.dao().upsertAiNoteCards(aiCards)
        }
    }

    fun moveToTrash(id: String) {
        closeTab(id)
        viewModelScope.launch(Dispatchers.IO) { db.dao().moveToTrash(id, System.currentTimeMillis()) }
    }

    fun restoreFromTrash(id: String) {
        viewModelScope.launch(Dispatchers.IO) { db.dao().restoreFromTrash(id) }
    }

    fun deleteDocumentPermanently(id: String) {
        viewModelScope.launch(Dispatchers.IO) { db.dao().deleteDocumentPermanently(id) }
    }

    fun emptyTrash() {
        viewModelScope.launch(Dispatchers.IO) { db.dao().emptyTrash() }
    }

    // --- Editor Controls & Viewport ---
    fun onViewportChanged(viewport: CameraViewport) {
        _uiState.update { it.copy(viewport = viewport) }
        scheduleDebouncedAutoSave()
    }

    /**
     * Debounced 1.5s auto-save persisting active viewport, tool configs, and thumbnail.
     */
    private fun scheduleDebouncedAutoSave() {
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch(Dispatchers.IO) {
            delay(1500L)
            persistCurrentSessionSnapshot()
        }
    }

    /**
     * Immediate lifecycle flush called from MainActivity.onPause()/onStop() so zero edits/viewport state are lost.
     */
    fun flushPendingStateOnLifecyclePause() {
        autoSaveJob?.cancel()
        val st = _uiState.value
        val docId = st.documentId
        if (docId != null) {
            viewportPrefs.edit()
                .putFloat("vp_x_$docId", st.viewport.offsetX)
                .putFloat("vp_y_$docId", st.viewport.offsetY)
                .putFloat("vp_z_$docId", st.viewport.zoom)
                .apply()
        }
        viewModelScope.launch(Dispatchers.IO) {
            persistCurrentSessionSnapshot()
        }
    }

    private suspend fun persistCurrentSessionSnapshot() {
        val st = _uiState.value
        val docId = st.documentId ?: return
        viewportPrefs.edit()
            .putFloat("vp_x_$docId", st.viewport.offsetX)
            .putFloat("vp_y_$docId", st.viewport.offsetY)
            .putFloat("vp_z_$docId", st.viewport.zoom)
            .apply()
        val cfg = st.activeToolConfig
        runCatching {
            db.dao().upsertToolConfig(
                ToolConfigEntity(
                    toolId = cfg.tool.name.lowercase(),
                    colorHex = cfg.colorHex,
                    thickness = cfg.thickness,
                    blendMode = cfg.blendMode.name.lowercase(),
                    paramsJson = json.encodeToString(cfg.params),
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            refreshThumbnailNow(docId)
        }
    }

    /**
     * Exports the current document to a crisp PNG file in cacheDir/exports for Android Share Sheet.
     */
    suspend fun exportCurrentDocumentPng(): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val st = _uiState.value
            val docId = st.documentId ?: throw IllegalStateException("Niciun document activ.")
            val exportsDir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
            val safeName = st.documentTitle.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { docId }
            val outFile = File(exportsDir, "${safeName}.png")
            val bmp = android.graphics.Bitmap.createBitmap(1600, 2200, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            canvas.drawColor(if (st.isDarkMode) 0xFF161822.toInt() else 0xFFFFFFFF.toInt())
            val strokes = loadedStrokes.values.toList()
            val bounds = strokeRTree.contentBounds() ?: BoundingBox(-300f, 0f, 300f, 840f)
            val pad = 40f
            val scaleX = (bmp.width - 2f * pad) / bounds.width.coerceAtLeast(100f)
            val scaleY = (bmp.height - 2f * pad) / bounds.height.coerceAtLeast(100f)
            val scale = minOf(scaleX, scaleY).coerceIn(0.25f, 3.0f)
            canvas.save()
            canvas.translate(pad - bounds.minX * scale, pad - bounds.minY * scale)
            canvas.scale(scale, scale)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
            }
            for (s in strokes) {
                if (s.points.size < 2) continue
                paint.color = com.smartnotes.engine.color.ColorMath.hexToArgbInt(s.color)
                paint.strokeWidth = s.baseWidth.coerceAtLeast(1.5f)
                val path = android.graphics.Path()
                path.moveTo(s.points[0].x, s.points[0].y)
                for (i in 1 until s.points.size) path.lineTo(s.points[i].x, s.points[i].y)
                canvas.drawPath(path, paint)
            }
            val txtPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            for (lbl in st.canvasTextLabels) {
                txtPaint.color = com.smartnotes.engine.color.ColorMath.hexToArgbInt(lbl.colorHex)
                txtPaint.textSize = (lbl.fontSizeSp * lbl.scale).coerceIn(14f, 120f)
                canvas.drawText(lbl.text, lbl.worldX, lbl.worldY, txtPaint)
            }
            canvas.restore()
            FileOutputStream(outFile).use { fos ->
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 95, fos)
            }
            bmp.recycle()
            outFile
        }
    }

    fun zoomIn(viewportWidthPx: Float, viewportHeightPx: Float) {
        val st = _uiState.value
        val maxZ = if (st.mode == DocumentMode.NOTEBOOK) 6.0f else 12.0f
        val nextZoom = (st.viewport.zoom * 1.25f).coerceAtMost(maxZ)
        val factor = nextZoom / st.viewport.zoom
        val fx = viewportWidthPx * 0.5f
        val fy = viewportHeightPx * 0.5f
        _uiState.update {
            it.copy(
                viewport = CameraViewport(
                    offsetX = fx - (fx - st.viewport.offsetX) * factor,
                    offsetY = fy - (fy - st.viewport.offsetY) * factor,
                    zoom = nextZoom,
                ),
            )
        }
    }

    fun zoomOut(viewportWidthPx: Float, viewportHeightPx: Float) {
        val st = _uiState.value
        val minZ = if (st.mode == DocumentMode.NOTEBOOK) 0.5f else 0.08f
        val nextZoom = (st.viewport.zoom * 0.8f).coerceAtLeast(minZ)
        val factor = nextZoom / st.viewport.zoom
        val fx = viewportWidthPx * 0.5f
        val fy = viewportHeightPx * 0.5f
        _uiState.update {
            it.copy(
                viewport = CameraViewport(
                    offsetX = fx - (fx - st.viewport.offsetX) * factor,
                    offsetY = fy - (fy - st.viewport.offsetY) * factor,
                    zoom = nextZoom,
                ),
            )
        }
    }

    fun resetZoomTo100(viewportWidthPx: Float, viewportHeightPx: Float) {
        val st = _uiState.value
        val next = if (st.mode == DocumentMode.NOTEBOOK) {
            CameraViewport(offsetX = viewportWidthPx * 0.5f, offsetY = 60f, zoom = 1.0f)
        } else {
            CameraViewport(offsetX = viewportWidthPx * 0.5f, offsetY = viewportHeightPx * 0.5f, zoom = 1.0f)
        }
        _uiState.update { it.copy(viewport = next) }
    }

    fun jumpToMinimapNormalized(
        normX: Float,
        normY: Float,
        worldBounds: BoundingBox,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
    ) {
        val st = _uiState.value
        val worldX = worldBounds.minX + normX * worldBounds.width
        val worldY = worldBounds.minY + normY * worldBounds.height
        _uiState.update {
            it.copy(
                viewport = st.viewport.copy(
                    offsetX = viewportWidthPx * 0.5f - worldX * st.viewport.zoom,
                    offsetY = viewportHeightPx * 0.5f - worldY * st.viewport.zoom,
                ),
            )
        }
    }

    fun updatePenSettings(newSettings: FocusPenSettings) {
        focusPenController.updateSettings(newSettings)
        _uiState.update { it.copy(penSettings = newSettings) }
    }

    fun toggleDarkMode() {
        _uiState.update { it.copy(isDarkMode = !it.isDarkMode) }
    }

    fun toggleFocusMode() {
        _uiState.update { it.copy(isFocusMode = !it.isFocusMode) }
    }

    fun toggleLayersDrawer() {
        _uiState.update {
            it.copy(
                showLayersDrawer = !it.showLayersDrawer,
                showPagesSidebar = false,
                showPrecisionPopover = false,
                showInsertSmartPopover = false,
                showBrushPopover = false,
                showBrushLibraryDrawer = false,
                showColorPicker = false,
            )
        }
    }

    fun togglePagesSidebar() {
        _uiState.update {
            it.copy(
                showPagesSidebar = !it.showPagesSidebar,
                showLayersDrawer = false,
                showPrecisionPopover = false,
                showInsertSmartPopover = false,
                showBrushPopover = false,
                showBrushLibraryDrawer = false,
                showColorPicker = false,
            )
        }
    }

    fun toggleColorPicker() {
        _uiState.update {
            it.copy(
                showColorPicker = !it.showColorPicker,
                showBrushPopover = false,
                showBrushLibraryDrawer = false,
                showPrecisionPopover = false,
                showInsertSmartPopover = false,
                showLayersDrawer = false,
                showPagesSidebar = false,
                showGridPopover = false,
            )
        }
    }

    fun toggleBrushPopover() {
        _uiState.update {
            it.copy(
                showBrushPopover = !it.showBrushPopover,
                showColorPicker = false,
                showGridPopover = false,
                showBrushLibraryDrawer = false,
                showPrecisionPopover = false,
                showInsertSmartPopover = false,
                showLayersDrawer = false,
                showPagesSidebar = false,
            )
        }
    }

    fun togglePrecisionPopover() {
        _uiState.update {
            it.copy(
                showPrecisionPopover = !it.showPrecisionPopover,
                showInsertSmartPopover = false,
                showBrushPopover = false,
                showBrushLibraryDrawer = false,
                showColorPicker = false,
                showLayersDrawer = false,
                showPagesSidebar = false,
            )
        }
    }

    fun toggleInsertSmartPopover() {
        _uiState.update {
            it.copy(
                showInsertSmartPopover = !it.showInsertSmartPopover,
                showPrecisionPopover = false,
                showBrushPopover = false,
                showBrushLibraryDrawer = false,
                showColorPicker = false,
                showLayersDrawer = false,
                showPagesSidebar = false,
            )
        }
    }

    fun openBrushLibrary(startInStudio: Boolean = false, slotIndex: Int? = null) {
        _uiState.update {
            it.copy(
                showBrushLibraryDrawer = true,
                brushLibraryStartStudio = startInStudio,
                replacingDockSlotIndex = slotIndex,
                showBrushPopover = false,
                showColorPicker = false,
                showPrecisionPopover = false,
                showInsertSmartPopover = false,
                showLayersDrawer = false,
                showPagesSidebar = false,
                showGridPopover = false,
            )
        }
    }

    fun closeBrushLibrary() {
        _uiState.update { it.copy(showBrushLibraryDrawer = false, replacingDockSlotIndex = null) }
    }

    fun closeAllPopovers() {
        _uiState.update {
            it.copy(
                showBrushPopover = false,
                showBrushLibraryDrawer = false,
                showColorPicker = false,
                showPrecisionPopover = false,
                showInsertSmartPopover = false,
                showGridPopover = false,
                showLayersDrawer = false,
                showPagesSidebar = false,
                replacingDockSlotIndex = null,
            )
        }
    }

    fun onCanvasDrawTouchStart() {
        val st = _uiState.value
        val hasOpenPopover = st.showBrushPopover || st.showBrushLibraryDrawer || st.showColorPicker ||
            st.showPrecisionPopover || st.showInsertSmartPopover || st.showGridPopover ||
            st.showLayersDrawer || st.showPagesSidebar
        if (hasOpenPopover || st.autoMinimiseDock) {
            _uiState.update {
                it.copy(
                    showBrushPopover = false,
                    showBrushLibraryDrawer = false,
                    showColorPicker = false,
                    showPrecisionPopover = false,
                    showInsertSmartPopover = false,
                    showGridPopover = false,
                    showLayersDrawer = false,
                    showPagesSidebar = false,
                    replacingDockSlotIndex = null,
                    isDrawingActive = true,
                )
            }
        }
    }

    fun onCanvasDrawTouchEnd() {
        if (_uiState.value.isDrawingActive) {
            _uiState.update { it.copy(isDrawingActive = false) }
        }
    }

    fun toggleAutoMinimiseDock(enabled: Boolean) {
        _uiState.update { it.copy(autoMinimiseDock = enabled) }
    }

    fun toggleDrawWithFingers(enabled: Boolean) {
        val mode = if (enabled) {
            com.smartnotes.engine.stylus.FingerInputMode.DRAW_WITH_FINGER
        } else {
            com.smartnotes.engine.stylus.FingerInputMode.PAN_CANVAS
        }
        updatePenSettings(_uiState.value.penSettings.copy(fingerInputMode = mode))
    }

    fun saveActiveColorToQuickSlot(slotIdx: Int) {
        _uiState.update { st ->
            if (slotIdx !in st.quickColors.indices) return@update st
            val next = st.quickColors.toMutableList()
            next[slotIdx] = st.activeColorHex
            st.copy(quickColors = next)
        }
        showTransientHud("Culoare salvată pe slot #${slotIdx + 1}")
    }

    fun updateSymmetry(cfg: SymmetryConfig) {
        _uiState.update { it.copy(symmetry = cfg, renderRevision = it.renderRevision + 1) }
    }

    fun updatePrecisionGuides(guides: PrecisionGuidesState) {
        _uiState.update { it.copy(precisionGuides = guides, renderRevision = it.renderRevision + 1) }
    }

    fun updateActiveToolConfig(updated: ToolConfig) {
        val legacy = ProBrushEngine.toLegacyBrushPreset(updated)
        _uiState.update { st ->
            st.copy(
                toolConfigs = st.toolConfigs + (updated.tool to updated),
                activeBrush = legacy,
                activeColorHex = updated.colorHex,
                highlighterAutoStraight = if (updated.tool == BrushTool.HIGHLIGHTER) updated.params.autoStraighten else st.highlighterAutoStraight,
            )
        }
        persistToolConfigAsync(updated)
    }

    fun onDockToolTap(slotIndex: Int, slotTool: BrushTool) {
        val st = _uiState.value
        val isEraserGroup = slotTool == BrushTool.ERASER_STROKE || slotTool == BrushTool.ERASER_PARTIAL || slotTool == BrushTool.KNEADED_ERASER
        val activeIsSameSlot = st.activeBrush.tool == slotTool ||
            (isEraserGroup && (st.activeBrush.tool == BrushTool.ERASER_STROKE || st.activeBrush.tool == BrushTool.ERASER_PARTIAL || st.activeBrush.tool == BrushTool.KNEADED_ERASER))
        if (activeIsSameSlot && slotTool != BrushTool.HAND_PAN && slotTool != BrushTool.SEMANTIC_LASSO && slotTool != BrushTool.SMART_TAPE) {
            toggleBrushPopover()
        } else {
            selectBrush(slotTool)
        }
    }

    fun onDockToolLongPress(slotIndex: Int) {
        openBrushLibrary(startInStudio = false, slotIndex = slotIndex)
    }

    fun selectBrushFromLibrary(tool: BrushTool) {
        val st = _uiState.value
        val slotIdx = st.replacingDockSlotIndex
        if (slotIdx != null && slotIdx in st.dockSlots.indices) {
            val nextSlots = st.dockSlots.toMutableList()
            nextSlots[slotIdx] = tool
            val key = dockModeKey(st.mode, st.sketchSubMode)
            _uiState.update { it.copy(dockSlots = nextSlots, activeArtBrushId = null, showBrushLibraryDrawer = false, replacingDockSlotIndex = null) }
            viewModelScope.launch(Dispatchers.IO) {
                db.dao().upsertDockSlots(
                    nextSlots.mapIndexed { idx, t -> DockSlotEntity(key, idx, t.name.lowercase()) },
                )
            }
        } else {
            _uiState.update { it.copy(activeArtBrushId = null, showBrushLibraryDrawer = false, replacingDockSlotIndex = null) }
        }
        selectBrush(tool)
    }

    private fun loadArtBrushLibrary() {
        viewModelScope.launch {
            val presets = artBrushLibraryManager.loadAllPresets()
            _uiState.update { it.copy(artBrushPresets = presets) }
        }
    }

    fun selectArtBrushPreset(preset: ArtBrushPreset) {
        val st = _uiState.value
        val cfg = preset.toToolConfig(st.activeColorHex)
        val slotIdx = st.replacingDockSlotIndex
        val nextSlots = if (slotIdx != null && slotIdx in st.dockSlots.indices) {
            st.dockSlots.toMutableList().also { it[slotIdx] = preset.mappedTool }
        } else {
            st.dockSlots
        }
        val nextConfigs = st.toolConfigs + (preset.mappedTool to cfg)
        val updatedBrush = ProBrushEngine.toLegacyBrushPreset(cfg).copy(
            pressureCurve = st.penSettings.pressureCurve,
        )
        focusPenController.setActiveTool(preset.mappedTool)
        _uiState.update {
            it.copy(
                activeBrush = updatedBrush,
                toolConfigs = nextConfigs,
                dockSlots = nextSlots,
                activeArtBrushId = preset.id,
                showBrushLibraryDrawer = false,
                replacingDockSlotIndex = null,
            )
        }
        if (slotIdx != null && slotIdx in nextSlots.indices) {
            val key = dockModeKey(st.mode, st.sketchSubMode)
            viewModelScope.launch(Dispatchers.IO) {
                db.dao().upsertDockSlots(
                    nextSlots.mapIndexed { idx, t -> DockSlotEntity(key, idx, t.name.lowercase()) },
                )
            }
        }
        persistToolConfigAsync(cfg)
        showTransientHud("🎨 ${preset.name}")
    }

    fun importBrushPackFromUri(uri: Uri) {
        _uiState.update { it.copy(brushImportStatus = "Se importă pachetul de brush-uri...") }
        viewModelScope.launch {
            artBrushLibraryManager.importBrushFromUri(uri)
                .onSuccess { imported ->
                    val all = artBrushLibraryManager.loadAllPresets()
                    val first = imported.firstOrNull()
                    _uiState.update {
                        it.copy(
                            artBrushPresets = all,
                            brushImportStatus = "Importate cu succes: ${imported.size} brush-uri (${first?.name ?: "Pack"})",
                        )
                    }
                    showTransientHud("Importate ${imported.size} brush-uri noi!")
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(brushImportStatus = "Eroare import: ${err.message ?: "format invalid"}")
                    }
                }
        }
    }

    private fun dockModeKey(mode: DocumentMode, subMode: SketchSubMode): String =
        if (mode == DocumentMode.SKETCH) "sketch_${subMode.name.lowercase()}" else mode.name.lowercase()

    private fun persistToolConfigAsync(cfg: ToolConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().upsertToolConfig(
                ToolConfigEntity(
                    toolId = cfg.tool.name.lowercase(),
                    colorHex = cfg.colorHex,
                    thickness = cfg.thickness,
                    blendMode = cfg.blendMode.name.lowercase(),
                    paramsJson = json.encodeToString(cfg.params),
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun toggleGridPopover() { _uiState.update { it.copy(showGridPopover = !it.showGridPopover, showBrushPopover = false) } }
    fun toggleMathDialog() { _uiState.update { it.copy(showMathDialog = !it.showMathDialog) } }
    fun toggleAiDialog() { _uiState.update { it.copy(showAiDialog = !it.showAiDialog) } }
    fun toggleEyedropper() { _uiState.update { it.copy(eyedropperActive = !it.eyedropperActive) } }
    fun toggleToolbarDockEdge() { _uiState.update { it.copy(toolbarDockedBottom = !it.toolbarDockedBottom) } }
    fun setSyncBackendUrl(url: String) {
        accountSyncClient.saveServerUrl(url)
        _uiState.update { it.copy(syncBackendUrl = url) }
    }

    fun setFormFactorOverride(override: FormFactorOverride) {
        viewportPrefs.edit().putString("form_factor_override", override.name).apply()
        _uiState.update { it.copy(formFactorOverride = override) }
        showTransientHud("Mod interfață: ${override.labelRo}")
    }

    fun testCloudConnection() {
        val serverUrl = _uiState.value.syncBackendUrl
        val token = _uiState.value.cloudAccount.accessToken
        _uiState.update {
            it.copy(
                cloudAccount = it.cloudAccount.copy(
                    isTestingConnection = true,
                    connectionStatus = "Se testează conexiunea la $serverUrl...",
                    authError = null,
                ),
            )
        }
        viewModelScope.launch {
            val result = accountSyncClient.testConnection(serverUrl, token)
            _uiState.update {
                it.copy(
                    cloudAccount = it.cloudAccount.copy(
                        isTestingConnection = false,
                        connectionHealthy = result.reachable,
                        connectionStatus = result.summary,
                    ),
                )
            }
        }
    }

    fun loginCloudAccount(email: String, password: String) {
        val serverUrl = _uiState.value.syncBackendUrl
        accountSyncClient.saveServerUrl(serverUrl)
        _uiState.update {
            it.copy(cloudAccount = it.cloudAccount.copy(isBusy = true, authError = null))
        }
        viewModelScope.launch {
            accountSyncClient.login(serverUrl, email, password)
                .onSuccess { (access, refresh, user) ->
                    val now = System.currentTimeMillis()
                    accountSyncClient.saveLastSyncTime(now)
                    _uiState.update {
                        it.copy(
                            cloudAccount = it.cloudAccount.copy(
                                isLoggedIn = true,
                                user = user,
                                accessToken = access,
                                refreshToken = refresh,
                                isBusy = false,
                                connectionHealthy = true,
                                connectionStatus = "Autentificat ✓ (${AccountSyncClient.toWebSocketBaseUrl(serverUrl)})",
                                lastSyncEpochMs = now,
                                syncStatusText = "Cont activ: ${user.email}",
                                authError = null,
                            ),
                        )
                    }
                    showTransientHud("Autentificat ca ${user.email}")
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            cloudAccount = it.cloudAccount.copy(
                                isBusy = false,
                                authError = err.message ?: "Autentificare eșuată",
                            ),
                        )
                    }
                }
        }
    }

    fun registerCloudAccount(email: String, password: String, displayName: String) {
        val serverUrl = _uiState.value.syncBackendUrl
        accountSyncClient.saveServerUrl(serverUrl)
        _uiState.update {
            it.copy(cloudAccount = it.cloudAccount.copy(isBusy = true, authError = null))
        }
        viewModelScope.launch {
            accountSyncClient.register(serverUrl, email, password, displayName)
                .onSuccess { (access, refresh, user) ->
                    val now = System.currentTimeMillis()
                    accountSyncClient.saveLastSyncTime(now)
                    _uiState.update {
                        it.copy(
                            cloudAccount = it.cloudAccount.copy(
                                isLoggedIn = true,
                                user = user,
                                accessToken = access,
                                refreshToken = refresh,
                                isBusy = false,
                                connectionHealthy = true,
                                connectionStatus = "Cont creat și conectat ✓",
                                lastSyncEpochMs = now,
                                syncStatusText = "Cont activ: ${user.email}",
                                authError = null,
                            ),
                        )
                    }
                    showTransientHud("Cont creat: ${user.email}")
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            cloudAccount = it.cloudAccount.copy(
                                isBusy = false,
                                authError = err.message ?: "Înregistrare eșuată",
                            ),
                        )
                    }
                }
        }
    }

    fun logoutCloudAccount() {
        accountSyncClient.clearSession()
        _uiState.update {
            it.copy(
                cloudAccount = CloudAccountUiState(
                    isLoggedIn = false,
                    connectionStatus = "Deconectat (mod offline-first)",
                    syncStatusText = "Offline-first (neautentificat)",
                ),
            )
        }
        showTransientHud("Deconectat din cont")
    }

    fun forceCloudSyncNow() {
        val serverUrl = _uiState.value.syncBackendUrl
        val token = _uiState.value.cloudAccount.accessToken
        _uiState.update {
            it.copy(
                cloudAccount = it.cloudAccount.copy(
                    isBusy = true,
                    syncStatusText = "Se sincronizează documentele...",
                ),
            )
        }
        viewModelScope.launch {
            val check = accountSyncClient.testConnection(serverUrl, token)
            val now = System.currentTimeMillis()
            if (check.reachable) {
                accountSyncClient.saveLastSyncTime(now)
            }
            _uiState.update {
                it.copy(
                    cloudAccount = it.cloudAccount.copy(
                        isBusy = false,
                        connectionHealthy = check.reachable,
                        connectionStatus = check.summary,
                        lastSyncEpochMs = if (check.reachable) now else it.cloudAccount.lastSyncEpochMs,
                        syncStatusText = if (check.reachable) {
                            "Sincronizat acum • ${_uiState.value.activeDocuments.size} documente"
                        } else {
                            "Server inaccesibil — salvat local (CRDT Outbox)"
                        },
                    ),
                )
            }
        }
    }

    fun createQuickPhoneNote(isChecklist: Boolean, startAudio: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val docId = "doc_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val title = when {
                startAudio -> "Notiță vocală"
                isChecklist -> "Listă TODO"
                else -> "Notiță rapidă"
            }
            val initialBody = when {
                isChecklist -> "- [ ] Primul task\n- [ ] Al doilea task\n"
                startAudio -> "# Notiță vocală\nÎnregistrare audio sincronizată cu notițele.\n"
                else -> "# Notiță nouă\n"
            }
            val thumbPath = ThumbnailGenerator.generateAndSave(
                context = getApplication(),
                documentId = docId,
                mode = DocumentMode.NOTEBOOK,
                coverColorHex = "#8B5CF6FF",
                strokes = emptyList(),
            )
            val docEntity = DocumentEntity(
                id = docId,
                title = title,
                mode = DocumentMode.NOTEBOOK.name.lowercase(),
                defaultTemplate = PageTemplate.LINED.name.lowercase(),
                pageSizePreset = PageSizePreset.A4.name,
                pageOrientation = PageOrientation.PORTRAIT.name.lowercase(),
                coverColorHex = "#8B5CF6FF",
                tagsCsv = if (isChecklist) "phone_note,todo" else "phone_note",
                ocrSearchText = initialBody,
                thumbnailPath = thumbPath,
                createdAt = now,
                updatedAt = now,
                lastOpenedAt = now,
            )
            db.dao().upsertDocument(docEntity)
            db.dao().upsertPages(
                listOf(
                    PageEntity(
                        id = UUID.randomUUID().toString(),
                        documentId = docId,
                        pageIndex = 0,
                        widthPt = PageSizePreset.A4.widthPt,
                        heightPt = PageSizePreset.A4.heightPt,
                        template = PageTemplate.LINED.name.lowercase(),
                    ),
                ),
            )
            db.dao().upsertLayers(
                listOf(
                    LayerEntity("lyr_main_$docId", docId, "Layer 1", "ink", 0, true, false, 1f, "normal", false, false, false),
                ),
            )
            withContext(Dispatchers.Main) {
                openDocument(docId)
                if (startAudio && !_uiState.value.isAudioRecording) {
                    toggleAudioRecording()
                }
            }
        }
    }

    fun savePhoneNoteBody(docId: String, body: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().updateOcrSearchText(docId, body, System.currentTimeMillis())
        }
    }

    fun setBrushOpacity(opacity: Float) {
        val cfg = _uiState.value.activeToolConfig
        updateActiveToolConfig(cfg.copy(params = cfg.params.copy(opacity = opacity.coerceIn(0.05f, 1f))))
    }

    fun setBrushStabilizer(strength: Float) {
        val cfg = _uiState.value.activeToolConfig
        updateActiveToolConfig(cfg.copy(params = cfg.params.copy(stabilizer = strength.coerceIn(0f, 0.9f))))
    }

    fun setBrushPressureCurve(curve: PressureCurve) {
        val nextSettings = _uiState.value.penSettings.copy(pressureCurve = curve)
        focusPenController.updateSettings(nextSettings)
        _uiState.update {
            it.copy(
                penSettings = nextSettings,
                activeBrush = it.activeBrush.copy(pressureCurve = curve),
            )
        }
    }

    fun setHighlighterAutoStraight(enabled: Boolean) {
        _uiState.update { it.copy(highlighterAutoStraight = enabled) }
    }

    fun saveFavoriteBrushPreset(label: String) {
        val st = _uiState.value
        val b = st.activeBrush
        val entity = BrushPresetEntity(
            id = "pr_${UUID.randomUUID().toString().take(8)}",
            label = label,
            tool = b.tool.name,
            colorHex = st.activeColorHex,
            baseWidth = b.baseWidth,
            opacity = b.opacity,
            stabilizerStrength = b.stabilizerStrength,
            pressureCurve = b.pressureCurve.name,
            sortOrder = st.favoriteBrushPresets.size,
        )
        viewModelScope.launch(Dispatchers.IO) { db.dao().upsertBrushPreset(entity) }
    }

    fun applyFavoriteBrushPreset(entity: BrushPresetEntity) {
        val tool = runCatching { BrushTool.valueOf(entity.tool) }.getOrDefault(BrushTool.TECHNICAL_PEN)
        val curve = runCatching { PressureCurve.valueOf(entity.pressureCurve) }.getOrDefault(PressureCurve.LINEAR)
        val preset = BrushEngine.defaultPreset(tool).copy(
            baseWidth = entity.baseWidth,
            opacity = entity.opacity,
            stabilizerStrength = entity.stabilizerStrength,
            pressureCurve = curve,
        )
        focusPenController.setActiveTool(tool)
        _uiState.update { it.copy(activeBrush = preset, activeColorHex = entity.colorHex) }
    }

    fun deleteFavoriteBrushPreset(id: String) {
        viewModelScope.launch(Dispatchers.IO) { db.dao().deleteBrushPreset(id) }
    }

    fun onEyedropperSampled(hexRgba: String) {
        selectColor(hexRgba)
        _uiState.update { it.copy(eyedropperActive = false) }
    }

    fun updateGridConfig(cfg: GridConfig) {
        _uiState.update { it.copy(grid = cfg) }
    }

    // --- Semantic Lasso, Interactive MathResultObject & AI Note Card Actions ---
    fun setLassoSelection(
        ids: Set<String>,
        labelIds: Set<String> = emptySet(),
        aiCardIds: Set<String> = emptySet(),
    ) {
        _uiState.update {
            it.copy(
                selectedStrokeIds = ids,
                selectedMathLabelIds = labelIds,
                selectedMathLabelId = if (ids.isEmpty() && aiCardIds.isEmpty() && labelIds.size == 1) labelIds.first() else null,
                selectedAiCardIds = aiCardIds,
                selectedAiCardId = if (ids.isEmpty() && labelIds.isEmpty() && aiCardIds.size == 1) aiCardIds.first() else null,
            )
        }
    }

    fun selectMathLabel(id: String?) {
        _uiState.update {
            it.copy(
                selectedMathLabelId = id,
                selectedMathLabelIds = if (id != null) setOf(id) else emptySet(),
                selectedAiCardId = if (id != null) null else it.selectedAiCardId,
                selectedAiCardIds = if (id != null) emptySet() else it.selectedAiCardIds,
            )
        }
    }

    fun selectAiCard(id: String?) {
        _uiState.update {
            it.copy(
                selectedAiCardId = id,
                selectedAiCardIds = if (id != null) setOf(id) else emptySet(),
                selectedMathLabelId = if (id != null) null else it.selectedMathLabelId,
                selectedMathLabelIds = if (id != null) emptySet() else it.selectedMathLabelIds,
            )
        }
    }

    fun updateAiCardLive(updated: PinnedAiNoteCard) {
        _uiState.update { st ->
            st.copy(
                pinnedAiCards = st.pinnedAiCards.map { if (it.cardId == updated.cardId) updated else it },
                renderRevision = st.renderRevision + 1,
            )
        }
    }

    fun commitAiCardTransform(before: PinnedAiNoteCard, after: PinnedAiNoteCard) {
        val docId = _uiState.value.documentId ?: return
        undoStack.addLast(UndoableOp.AiCardUpdated(before, after))
        redoStack.clear()
        updateAiCardLive(after)
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().upsertAiNoteCard(after.toEntity(docId))
        }
    }

    fun toggleAiCardCollapsed(id: String) {
        val st = _uiState.value
        val docId = st.documentId ?: return
        val existing = st.pinnedAiCards.firstOrNull { it.cardId == id } ?: return
        var updated = existing.copy(isCollapsed = !existing.isCollapsed)
        if (st.mode == DocumentMode.NOTEBOOK) {
            val pageBounds = NotebookPageLayout.pageBounds(st.pages, updated.pageIndex)
                ?: NotebookPageLayout.allPageBounds(st.pages).firstOrNull()?.second
            if (pageBounds != null) {
                updated = updated.clampedInside(pageBounds)
            }
        }
        undoStack.addLast(UndoableOp.AiCardUpdated(existing, updated))
        redoStack.clear()
        updateAiCardLive(updated)
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().upsertAiNoteCard(updated.toEntity(docId))
        }
    }

    fun startEditingAiCard(id: String) {
        _uiState.update { it.copy(editingAiCardId = id) }
    }

    fun dismissEditingAiCard() {
        _uiState.update { it.copy(editingAiCardId = null) }
    }

    fun saveEditedAiCard(id: String, newTitle: String, newMarkdown: String) {
        val st = _uiState.value
        val docId = st.documentId ?: return
        val existing = st.pinnedAiCards.firstOrNull { it.cardId == id } ?: return
        val updated = existing.copy(
            title = newTitle.trim().ifEmpty { existing.title },
            markdownBody = newMarkdown.trim(),
        )
        undoStack.addLast(UndoableOp.AiCardUpdated(existing, updated))
        redoStack.clear()
        _uiState.update { cur ->
            cur.copy(
                pinnedAiCards = cur.pinnedAiCards.map { if (it.cardId == id) updated else it },
                editingAiCardId = null,
                renderRevision = cur.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().upsertAiNoteCard(updated.toEntity(docId))
        }
    }

    fun deleteAiCard(id: String) {
        val removed = _uiState.value.pinnedAiCards.firstOrNull { it.cardId == id } ?: return
        undoStack.addLast(UndoableOp.AiCardDeleted(removed))
        redoStack.clear()
        _uiState.update { st ->
            st.copy(
                pinnedAiCards = st.pinnedAiCards.filterNot { it.cardId == id },
                selectedAiCardId = if (st.selectedAiCardId == id) null else st.selectedAiCardId,
                selectedAiCardIds = st.selectedAiCardIds - id,
                editingAiCardId = if (st.editingAiCardId == id) null else st.editingAiCardId,
                renderRevision = st.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { db.dao().deleteAiNoteCard(id) }
    }

    fun updateMathLabelLive(updated: CanvasTextLabelEntity) {
        _uiState.update { st ->
            st.copy(
                canvasTextLabels = st.canvasTextLabels.map { if (it.id == updated.id) updated else it },
                renderRevision = st.renderRevision + 1,
            )
        }
    }

    fun commitMathLabelTransform(before: CanvasTextLabelEntity, after: CanvasTextLabelEntity) {
        undoStack.addLast(UndoableOp.LabelUpdated(before, after))
        redoStack.clear()
        updateMathLabelLive(after)
        _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
        viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(after) }
        scheduleDebouncedAutoSave()
    }

    fun updateMathLabel(updated: CanvasTextLabelEntity) {
        val before = _uiState.value.canvasTextLabels.firstOrNull { it.id == updated.id }
        if (before != null && before != updated) {
            undoStack.addLast(UndoableOp.LabelUpdated(before, updated))
            redoStack.clear()
        }
        _uiState.update { st ->
            st.copy(
                canvasTextLabels = st.canvasTextLabels.map { if (it.id == updated.id) updated else it },
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                renderRevision = st.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(updated) }
        scheduleDebouncedAutoSave()
    }

    fun openInsertTextDialog(worldX: Float? = null, worldY: Float? = null) {
        _uiState.update {
            it.copy(
                showInsertTextDialog = true,
                pendingTextInsertWorldPos = if (worldX != null && worldY != null) (worldX to worldY) else null,
                showInsertSmartPopover = false,
                showBrushPopover = false,
            )
        }
    }

    fun dismissInsertTextDialog() {
        _uiState.update { it.copy(showInsertTextDialog = false, pendingTextInsertWorldPos = null) }
    }

    fun insertTextBoxOnCanvas(rawText: String, viewportWidthPx: Float = 1280f, viewportHeightPx: Float = 800f) {
        val clean = rawText.trim()
        if (clean.isEmpty()) return
        val st = _uiState.value
        val docId = st.documentId ?: return
        val (rawX, rawY) = st.pendingTextInsertWorldPos
            ?: st.viewport.screenToWorld(viewportWidthPx * 0.5f, viewportHeightPx * 0.45f)
        val fontSize = 24f
        val estW = (clean.length * fontSize * 0.62f).coerceIn(90f, 520f)
        val estH = (fontSize * 1.45f).coerceAtLeast(34f)
        var finalX = rawX
        var finalY = rawY
        var finalW = estW

        if (st.mode == DocumentMode.NOTEBOOK) {
            val pageBounds = NotebookPageLayout.pageBounds(st.pages, st.activePageIndex)
                ?: NotebookPageLayout.allPageBounds(st.pages).firstOrNull()?.second
            if (pageBounds != null) {
                val pref = BoundingBox(rawX - 6f, rawY - estH * 0.80f, rawX - 6f + estW, rawY + estH * 0.20f)
                val safe = NotebookPageLayout.computeSafePlacementBounds(pref, pageBounds, padding = 16f)
                finalX = safe.minX + 6f
                finalY = safe.minY + safe.height * 0.80f
                finalW = safe.width
            }
        }

        val entity = CanvasTextLabelEntity(
            id = "txt_${UUID.randomUUID().toString().take(8)}",
            documentId = docId,
            pageIndex = st.activePageIndex,
            layerId = st.activeLayerId,
            text = clean,
            worldX = finalX,
            worldY = finalY,
            width = finalW,
            height = estH,
            fontSizeSp = fontSize,
            scale = 1.0f,
            rotationDeg = 0f,
            colorHex = st.activeColorHex,
            sourceEquationId = null,
            createdAt = System.currentTimeMillis(),
        )
        undoStack.addLast(UndoableOp.LabelAdded(entity))
        redoStack.clear()
        _uiState.update {
            it.copy(
                canvasTextLabels = it.canvasTextLabels + entity,
                selectedMathLabelId = entity.id,
                selectedMathLabelIds = setOf(entity.id),
                showInsertTextDialog = false,
                pendingTextInsertWorldPos = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                renderRevision = it.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(entity) }
        scheduleDebouncedAutoSave()
    }

    fun adjustSelectedMathLabelFontSize(deltaSp: Float) {
        val st = _uiState.value
        val id = st.selectedMathLabelId ?: return
        val lbl = st.canvasTextLabels.firstOrNull { it.id == id } ?: return
        val nextSp = (lbl.fontSizeSp + deltaSp).coerceIn(14f, 96f)
        val estW = (lbl.text.length * nextSp * 0.62f).coerceIn(80f, 640f)
        val estH = (nextSp * 1.45f).coerceAtLeast(28f)
        updateMathLabel(lbl.copy(fontSizeSp = nextSp, width = estW, height = estH))
    }

    fun recolorSelectedMathLabel() {
        val st = _uiState.value
        val id = st.selectedMathLabelId ?: return
        val lbl = st.canvasTextLabels.firstOrNull { it.id == id } ?: return
        updateMathLabel(lbl.copy(colorHex = st.activeColorHex))
    }

    fun duplicateSelectedMathLabel() {
        val st = _uiState.value
        val id = st.selectedMathLabelId ?: return
        val src = st.canvasTextLabels.firstOrNull { it.id == id } ?: return
        val copy = src.copy(
            id = "lbl_${UUID.randomUUID().toString().take(8)}",
            worldX = src.worldX + 28f,
            worldY = src.worldY + 34f,
            createdAt = System.currentTimeMillis(),
        )
        _uiState.update {
            it.copy(
                canvasTextLabels = it.canvasTextLabels + copy,
                selectedMathLabelId = copy.id,
                selectedMathLabelIds = setOf(copy.id),
                renderRevision = it.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(copy) }
    }

    fun deleteMathLabel(id: String) {
        val removed = _uiState.value.canvasTextLabels.firstOrNull { it.id == id } ?: return
        undoStack.addLast(UndoableOp.LabelDeleted(removed))
        redoStack.clear()
        _uiState.update { st ->
            st.copy(
                canvasTextLabels = st.canvasTextLabels.filterNot { it.id == id },
                selectedMathLabelId = if (st.selectedMathLabelId == id) null else st.selectedMathLabelId,
                selectedMathLabelIds = st.selectedMathLabelIds - id,
                renderRevision = st.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { db.dao().deleteCanvasTextLabel(id) }
    }

    fun startEditingSelectedMathLabel() {
        val st = _uiState.value
        val id = st.selectedMathLabelId ?: return
        val lbl = st.canvasTextLabels.firstOrNull { it.id == id } ?: return
        val seed = lbl.sourceEquationId?.takeIf { it.isNotBlank() } ?: lbl.text.removePrefix("=").trim()
        _uiState.update {
            it.copy(
                editingMathLabelId = id,
                mathDialogInitialText = seed,
                showMathDialog = true,
            )
        }
    }

    fun duplicateSelectedStrokes() {
        val st = _uiState.value
        val docId = st.documentId ?: return
        val ids = st.selectedStrokeIds
        val lblIds = st.selectedMathLabelIds
        val aiIds = st.selectedAiCardIds
        if (ids.isEmpty() && lblIds.isEmpty() && aiIds.isEmpty()) return

        val density = getApplication<Application>().resources.displayMetrics.density
        val offsetWorld = (24f * density) / st.viewport.zoom.coerceAtLeast(0.4f)
        val clampedOffset = offsetWorld.coerceIn(18f, 48f)

        val newStrokes = mutableListOf<VectorStroke>()
        val newStrokeIds = mutableSetOf<String>()
        for (id in ids) {
            val src = loadedStrokes[id] ?: continue
            val pageBounds = if (st.mode == DocumentMode.NOTEBOOK) {
                NotebookPageLayout.pageBounds(st.pages, src.pageIndex ?: st.activePageIndex)
            } else {
                null
            }
            var dx = clampedOffset
            var dy = clampedOffset
            if (pageBounds != null) {
                val minDx = pageBounds.minX - src.bbox.minX
                val maxDx = pageBounds.maxX - src.bbox.maxX
                val minDy = pageBounds.minY - src.bbox.minY
                val maxDy = pageBounds.maxY - src.bbox.maxY
                if (minDx <= maxDx) dx = dx.coerceIn(minDx, maxDx)
                if (minDy <= maxDy) dy = dy.coerceIn(minDy, maxDy)
            }
            val shiftedPts = src.points.map { pt ->
                val nx = pt.x + dx
                val ny = pt.y + dy
                if (pageBounds != null) {
                    val (cx, cy) = NotebookPageLayout.clampPointToBounds(nx, ny, pageBounds)
                    pt.copy(x = cx, y = cy)
                } else {
                    pt.copy(x = nx, y = ny)
                }
            }
            val copy = src.copy(
                strokeId = "str_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                createdAt = System.currentTimeMillis(),
                bbox = BoundingBox.fromPoints(shiftedPts),
                points = shiftedPts,
            )
            strokeRTree.insert(SpatialEntry(copy.strokeId, copy.bbox, copy))
            loadedStrokes[copy.strokeId] = copy
            newStrokes += copy
            newStrokeIds += copy.strokeId
        }

        val newLabelCopies = mutableListOf<CanvasTextLabelEntity>()
        for (lid in lblIds) {
            val src = st.canvasTextLabels.firstOrNull { it.id == lid } ?: continue
            var copy = src.copy(
                id = "lbl_${UUID.randomUUID().toString().take(8)}",
                worldX = src.worldX + clampedOffset,
                worldY = src.worldY + clampedOffset,
                createdAt = System.currentTimeMillis(),
            )
            if (st.mode == DocumentMode.NOTEBOOK) {
                val pageBounds = NotebookPageLayout.pageBounds(st.pages, copy.pageIndex)
                if (pageBounds != null) {
                    val curBox = copy.worldBoundingBox()
                    val safe = NotebookPageLayout.computeSafePlacementBounds(curBox, pageBounds, padding = 12f)
                    val baselineOffset = copy.worldY - curBox.minY
                    copy = copy.copy(worldX = safe.minX + 6f, worldY = safe.minY + baselineOffset)
                }
            }
            newLabelCopies += copy
            viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(copy) }
        }

        val newAiCopies = mutableListOf<PinnedAiNoteCard>()
        for (aid in aiIds) {
            val src = st.pinnedAiCards.firstOrNull { it.cardId == aid } ?: continue
            var copy = src.copy(
                cardId = "ai_${UUID.randomUUID().toString().take(8)}",
                cardX = src.cardX + clampedOffset,
                cardY = src.cardY + clampedOffset,
            )
            if (st.mode == DocumentMode.NOTEBOOK) {
                val pageBounds = NotebookPageLayout.pageBounds(st.pages, copy.pageIndex)
                if (pageBounds != null) copy = copy.clampedInside(pageBounds)
            }
            newAiCopies += copy
            viewModelScope.launch(Dispatchers.IO) { db.dao().upsertAiNoteCard(copy.toEntity(docId)) }
        }

        if (newStrokes.isNotEmpty()) {
            persistStrokesToDbAsync(docId, newStrokes)
        }
        undoStack.addLast(UndoableOp.DuplicateSelectionCommand(newStrokes, newLabelCopies, newAiCopies))
        redoStack.clear()

        val cacheMut = if (newStrokes.isNotEmpty()) nextIncrementalCommit(newStrokes) else _uiState.value.lastCacheMutation
        _uiState.update {
            it.copy(
                selectedStrokeIds = newStrokeIds,
                canvasTextLabels = it.canvasTextLabels + newLabelCopies,
                selectedMathLabelIds = newLabelCopies.map { c -> c.id }.toSet(),
                selectedMathLabelId = if (newStrokeIds.isEmpty() && newAiCopies.isEmpty() && newLabelCopies.size == 1) newLabelCopies.first().id else null,
                pinnedAiCards = it.pinnedAiCards + newAiCopies,
                selectedAiCardIds = newAiCopies.map { c -> c.cardId }.toSet(),
                selectedAiCardId = if (newStrokeIds.isEmpty() && newLabelCopies.isEmpty() && newAiCopies.size == 1) newAiCopies.first().cardId else null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                contentBounds = strokeRTree.contentBounds(),
                lastCacheMutation = cacheMut,
                renderRevision = it.renderRevision + 1,
            )
        }
        scheduleDebouncedAutoSave()
    }

    /**
     * Atomically bakes a Lasso Move / Scale / Rotate / Flip transform into strokes, labels, and AI cards,
     * persists to Room DB, invalidates old + new tile bounds, and pushes a single [UndoableOp.TransformSelectionCommand].
     */
    fun commitLassoTransform(
        strokeIds: Set<String>,
        labelIds: Set<String>,
        aiCardIds: Set<String>,
        transform: LassoTransform,
    ) {
        if (transform.isIdentity) return
        val st = _uiState.value
        val docId = st.documentId ?: return

        val beforeStrokes = mutableListOf<VectorStroke>()
        val afterStrokes = mutableListOf<VectorStroke>()
        val addedClonedMasks = mutableListOf<VectorStroke>()
        var dirtyBounds: BoundingBox? = null

        val selectedRegularStrokes = strokeIds.mapNotNull { loadedStrokes[it] }.filterNot { it.isEraserMask }
        val attachedLocalMasks = LassoSelectionController.findAttachedLocalMasks(selectedRegularStrokes, loadedStrokes.values)

        for (before in selectedRegularStrokes) {
            val id = before.strokeId
            val pageBounds = if (st.mode == DocumentMode.NOTEBOOK) {
                NotebookPageLayout.pageBounds(st.pages, before.pageIndex ?: st.activePageIndex)
            } else {
                null
            }
            val after = LassoSelectionController.bakeStroke(before, transform, pageBounds)
            beforeStrokes += before
            afterStrokes += after
            loadedStrokes[id] = after
            strokeRTree.insert(SpatialEntry(id, after.bbox, after))
            val padBefore = before.bbox.expandBy((before.baseWidth * 1.5f).coerceAtLeast(12f))
            val padAfter = after.bbox.expandBy((after.baseWidth * 1.5f).coerceAtLeast(12f))
            dirtyBounds = (dirtyBounds?.union(padBefore) ?: padBefore).union(padAfter)
        }

        // Carry attached EraserMasks with the transformed strokes so curved cutouts move/scale intact!
        for (mask in attachedLocalMasks) {
            val pageBounds = if (st.mode == DocumentMode.NOTEBOOK) {
                NotebookPageLayout.pageBounds(st.pages, mask.pageIndex ?: st.activePageIndex)
            } else {
                null
            }
            val maskBox = mask.bbox.expandBy((mask.baseWidth * 0.5f).coerceAtLeast(4f))
            val sharedWithUnselected = loadedStrokes.values.any { other ->
                !other.isEraserMask &&
                    other.strokeId !in strokeIds &&
                    other.layerId == mask.layerId &&
                    other.orderIndex < mask.orderIndex &&
                    other.bbox.expandBy((other.baseWidth * 0.5f).coerceAtLeast(4f)).intersects(maskBox)
            }
            val bakedMask = LassoSelectionController.bakeStroke(mask, transform, pageBounds)
            if (sharedWithUnselected) {
                // Keep original mask for untouched strokes, attach a transformed clone above moved strokes
                val cloned = bakedMask.copy(
                    strokeId = "emask_mv_${UUID.randomUUID().toString().replace("-", "").take(10)}",
                    orderIndex = nextStrokeOrderIndex(),
                )
                addedClonedMasks += cloned
                loadedStrokes[cloned.strokeId] = cloned
                strokeRTree.insert(SpatialEntry(cloned.strokeId, cloned.bbox, cloned))
                val padClone = cloned.bbox.expandBy((cloned.baseWidth * 1.5f).coerceAtLeast(12f))
                dirtyBounds = dirtyBounds?.union(padClone) ?: padClone
            } else {
                beforeStrokes += mask
                afterStrokes += bakedMask
                loadedStrokes[mask.strokeId] = bakedMask
                strokeRTree.insert(SpatialEntry(mask.strokeId, bakedMask.bbox, bakedMask))
                val padBefore = mask.bbox.expandBy((mask.baseWidth * 1.5f).coerceAtLeast(12f))
                val padAfter = bakedMask.bbox.expandBy((bakedMask.baseWidth * 1.5f).coerceAtLeast(12f))
                dirtyBounds = (dirtyBounds?.union(padBefore) ?: padBefore).union(padAfter)
            }
        }

        val beforeLabels = mutableListOf<CanvasTextLabelEntity>()
        val afterLabels = mutableListOf<CanvasTextLabelEntity>()
        val updatedLabelList = st.canvasTextLabels.map { lbl ->
            if (lbl.id !in labelIds) return@map lbl
            beforeLabels += lbl
            val box = lbl.worldBoundingBox()
            val (newCx, newCy) = transform.transformPoint(box.centerX, box.centerY)
            val newScale = (lbl.scale * transform.uniformWidthScale).coerceIn(0.4f, 4.5f)
            val newRot = lbl.rotationDeg + transform.rotationDeg
            val effW = (lbl.width * newScale).coerceAtLeast(40f)
            val effH = (lbl.height * newScale).coerceAtLeast(24f)
            var updated = lbl.copy(
                worldX = newCx - effW * 0.5f,
                worldY = newCy + effH * 0.375f,
                scale = newScale,
                rotationDeg = newRot,
            )
            if (st.mode == DocumentMode.NOTEBOOK) {
                val pageBounds = NotebookPageLayout.pageBounds(st.pages, updated.pageIndex)
                if (pageBounds != null) {
                    val curBox = updated.worldBoundingBox()
                    val safe = NotebookPageLayout.computeSafePlacementBounds(curBox, pageBounds, padding = 12f)
                    val baselineOffset = updated.worldY - curBox.minY
                    updated = updated.copy(worldX = safe.minX + 6f, worldY = safe.minY + baselineOffset)
                }
            }
            afterLabels += updated
            updated
        }

        val beforeAiCards = mutableListOf<PinnedAiNoteCard>()
        val afterAiCards = mutableListOf<PinnedAiNoteCard>()
        val updatedAiList = st.pinnedAiCards.map { card ->
            if (card.cardId !in aiCardIds) return@map card
            beforeAiCards += card
            val box = card.worldBoundingBox()
            val (newCx, newCy) = transform.transformPoint(box.centerX, box.centerY)
            val newW = (card.width * kotlin.math.abs(transform.scaleX)).coerceIn(PinnedAiNoteCard.MIN_WIDTH, PinnedAiNoteCard.MAX_WIDTH)
            val newH = (card.height * kotlin.math.abs(transform.scaleY)).coerceIn(PinnedAiNoteCard.MIN_HEIGHT, PinnedAiNoteCard.MAX_HEIGHT)
            var updated = card.copy(
                cardX = newCx - (newW * card.scale) * 0.5f,
                cardY = newCy - (newH * card.scale) * 0.5f,
                width = newW,
                height = newH,
            )
            if (st.mode == DocumentMode.NOTEBOOK) {
                val pageBounds = NotebookPageLayout.pageBounds(st.pages, updated.pageIndex)
                if (pageBounds != null) updated = updated.clampedInside(pageBounds)
            }
            afterAiCards += updated
            updated
        }

        if (beforeStrokes.isEmpty() && beforeLabels.isEmpty() && beforeAiCards.isEmpty()) return

        undoStack.addLast(
            UndoableOp.TransformSelectionCommand(
                beforeStrokes = beforeStrokes,
                afterStrokes = afterStrokes,
                addedClonedMasks = addedClonedMasks,
                beforeLabels = beforeLabels,
                afterLabels = afterLabels,
                beforeAiCards = beforeAiCards,
                afterAiCards = afterAiCards,
            ),
        )
        redoStack.clear()

        val allPersistedStrokes = afterStrokes + addedClonedMasks
        if (allPersistedStrokes.isNotEmpty()) persistStrokesToDbAsync(docId, allPersistedStrokes)
        if (afterLabels.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                afterLabels.forEach { db.dao().upsertCanvasTextLabel(it) }
            }
        }
        if (afterAiCards.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                db.dao().upsertAiNoteCards(afterAiCards.map { it.toEntity(docId) })
            }
        }

        val transformedStrokeIds = afterStrokes.map { it.strokeId }.toSet()
        _uiState.update { cur ->
            cur.copy(
                canvasTextLabels = updatedLabelList,
                pinnedAiCards = updatedAiList,
                contentBounds = strokeRTree.contentBounds(),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                lastCacheMutation = nextInvalidateRegion(dirtyBounds, invalidatedStrokeIds = transformedStrokeIds),
                renderRevision = cur.renderRevision + 1,
            )
        }
        scheduleDebouncedAutoSave()
    }

    fun flipSelectedHorizontal() = flipSelected(horizontal = true)

    fun flipSelectedVertical() = flipSelected(horizontal = false)

    private fun flipSelected(horizontal: Boolean) {
        val st = _uiState.value
        val bounds = computeSelectedUnionBounds(st) ?: return
        val transform = if (horizontal) LassoTransform.flipHorizontal(bounds) else LassoTransform.flipVertical(bounds)
        commitLassoTransform(st.selectedStrokeIds, st.selectedMathLabelIds, st.selectedAiCardIds, transform)
    }

    private fun computeSelectedUnionBounds(st: WorkspaceUiState): BoundingBox? {
        var acc: BoundingBox? = null
        for (id in st.selectedStrokeIds) {
            val b = loadedStrokes[id]?.bbox ?: continue
            acc = acc?.union(b) ?: b
        }
        for (lbl in st.canvasTextLabels) {
            if (lbl.id in st.selectedMathLabelIds) {
                val b = lbl.worldBoundingBox()
                acc = acc?.union(b) ?: b
            }
        }
        for (card in st.pinnedAiCards) {
            if (card.cardId in st.selectedAiCardIds) {
                val b = card.worldBoundingBox()
                acc = acc?.union(b) ?: b
            }
        }
        return acc
    }

    fun recolorSelectedStrokes() {
        val docId = _uiState.value.documentId ?: return
        val color = _uiState.value.activeColorHex
        val updatedStrokes = mutableListOf<VectorStroke>()
        for (id in _uiState.value.selectedStrokeIds) {
            val src = loadedStrokes[id] ?: continue
            val updated = src.copy(color = color)
            loadedStrokes[id] = updated
            strokeRTree.insert(SpatialEntry(id, updated.bbox, updated))
            updatedStrokes += updated
        }
        if (updatedStrokes.isNotEmpty()) {
            persistStrokesToDbAsync(docId, updatedStrokes)
        }
        val lblIds = _uiState.value.selectedMathLabelIds
        if (lblIds.isNotEmpty()) {
            _uiState.update { st ->
                st.copy(
                    canvasTextLabels = st.canvasTextLabels.map { lbl ->
                        if (lbl.id in lblIds) {
                            val u = lbl.copy(colorHex = color)
                            viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(u) }
                            u
                        } else lbl
                    },
                )
            }
        }
        bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(updatedStrokes)))
    }

    fun deleteSelectedStrokes() {
        val ids = _uiState.value.selectedStrokeIds
        val removedStrokes = mutableListOf<VectorStroke>()
        for (id in ids) {
            loadedStrokes[id]?.let { removedStrokes += it }
            strokeRTree.remove(id)
            loadedStrokes.remove(id)
            viewModelScope.launch(Dispatchers.IO) { db.dao().deleteStroke(id) }
        }
        val removedLabels = _uiState.value.canvasTextLabels.filter { it.id in _uiState.value.selectedMathLabelIds }
        for (lbl in removedLabels) {
            viewModelScope.launch(Dispatchers.IO) { db.dao().deleteCanvasTextLabel(lbl.id) }
        }
        val removedAi = _uiState.value.pinnedAiCards.filter { it.cardId in _uiState.value.selectedAiCardIds }
        for (card in removedAi) {
            viewModelScope.launch(Dispatchers.IO) { db.dao().deleteAiNoteCard(card.cardId) }
        }
        if (removedStrokes.isNotEmpty() || removedLabels.isNotEmpty() || removedAi.isNotEmpty()) {
            undoStack.addLast(
                UndoableOp.EraseCommand(
                    removedStrokes = removedStrokes,
                    addedSubStrokes = emptyList(),
                    removedLabels = removedLabels,
                    removedAiCards = removedAi,
                ),
            )
            redoStack.clear()
        }
        _uiState.update {
            it.copy(
                canvasTextLabels = it.canvasTextLabels.filterNot { l -> l.id in it.selectedMathLabelIds },
                pinnedAiCards = it.pinnedAiCards.filterNot { c -> c.cardId in it.selectedAiCardIds },
                selectedStrokeIds = emptySet(),
                selectedMathLabelIds = emptySet(),
                selectedMathLabelId = null,
                selectedAiCardIds = emptySet(),
                selectedAiCardId = null,
            )
        }
        bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(removedStrokes)))
        scheduleDebouncedAutoSave()
    }

    // --- Bug 1: Sketch Sub-Mode Switcher (Artsy | Engineering) & Shape Snap Toggle ---
    fun setSketchSubMode(subMode: SketchSubMode) {
        val st = _uiState.value
        if (st.mode != DocumentMode.SKETCH) return
        val nextProfile = WorkspaceToolProfile.forMode(DocumentMode.SKETCH, subMode)
        val coercedTool = nextProfile.coerceTool(st.activeBrush.tool)
        focusPenController.setActiveTool(coercedTool)
        val cfg = st.toolConfigs[coercedTool] ?: ProBrushEngine.defaultToolConfig(coercedTool)
        _uiState.update {
            it.copy(
                sketchSubMode = subMode,
                toolProfile = nextProfile,
                dockSlots = nextProfile.defaultDockSlots,
                activeBrush = ProBrushEngine.toLegacyBrushPreset(cfg),
                activeColorHex = cfg.colorHex,
                showBrushPopover = false,
            )
        }
    }

    fun setShapeSnapEnabled(enabled: Boolean) {
        _uiState.update { it.copy(shapeSnapEnabled = enabled) }
    }

    fun setScribbleToEraseEnabled(enabled: Boolean) {
        _uiState.update { it.copy(scribbleToEraseEnabled = enabled) }
    }

    fun setShowPerfHud(enabled: Boolean) {
        _uiState.update { it.copy(showPerfHud = enabled) }
    }

    fun updatePerfMetrics(metrics: CanvasPerfMetrics) {
        _uiState.update { it.copy(perfMetrics = metrics) }
    }

    fun showTransientHud(text: String) {
        hudClearJob?.cancel()
        _uiState.update { it.copy(hudToastText = text) }
        hudClearJob = viewModelScope.launch {
            delay(1100L)
            _uiState.update { it.copy(hudToastText = null) }
        }
    }

    fun executeFocusPenHardwareCommand(cmd: FocusPenHardwareCommand) {
        val st = _uiState.value
        when (cmd) {
            is FocusPenHardwareCommand.ExecuteMappedAction -> {
                when (cmd.action) {
                    FocusPenMappedAction.TOGGLE_ERASER -> {
                        val isEraser = st.activeBrush.tool == BrushTool.ERASER_STROKE ||
                            st.activeBrush.tool == BrushTool.ERASER_PARTIAL ||
                            st.activeBrush.tool == BrushTool.KNEADED_ERASER
                        val target = if (isEraser) st.toolProfile.defaultTool else BrushTool.ERASER_PARTIAL
                        selectBrush(target)
                        showTransientHud(if (isEraser) "Instrument: ${ProBrushEngine.definitionFor(target).nameRo}" else "Gumă Precizie activată")
                    }
                    FocusPenMappedAction.TOGGLE_LASSO -> {
                        val isLasso = st.activeBrush.tool == BrushTool.SEMANTIC_LASSO
                        val target = if (isLasso) st.toolProfile.defaultTool else BrushTool.SEMANTIC_LASSO
                        selectBrush(target)
                        showTransientHud(if (isLasso) "Instrument restaurat" else "Lasso activat")
                    }
                    FocusPenMappedAction.UNDO -> {
                        undo()
                        showTransientHud("Undo ↶")
                    }
                    FocusPenMappedAction.COLOR_PICKER -> {
                        toggleColorPicker()
                        showTransientHud("Color Picker")
                    }
                    FocusPenMappedAction.RADIAL_MENU -> {
                        if (st.penSettings.gentlePinchOpensRadialMenu) {
                            _uiState.update { it.copy(radialMenu = RadialMenuState(true, 640f, 380f)) }
                        }
                    }
                    FocusPenMappedAction.BRUSH_SIZE_UP -> applyBarrelSlide(SlideGestureTarget.BRUSH_WIDTH, +0.28f)
                    FocusPenMappedAction.BRUSH_SIZE_DOWN -> applyBarrelSlide(SlideGestureTarget.BRUSH_WIDTH, -0.28f)
                    FocusPenMappedAction.OPACITY_UP -> applyBarrelSlide(SlideGestureTarget.OPACITY, +0.25f)
                    FocusPenMappedAction.OPACITY_DOWN -> applyBarrelSlide(SlideGestureTarget.OPACITY, -0.25f)
                    FocusPenMappedAction.ZOOM_IN -> applyBarrelSlide(SlideGestureTarget.ZOOM, +0.25f)
                    FocusPenMappedAction.ZOOM_OUT -> applyBarrelSlide(SlideGestureTarget.ZOOM, -0.25f)
                    FocusPenMappedAction.EYEDROPPER -> {
                        toggleEyedropper()
                        showTransientHud(if (!st.eyedropperActive) "Eyedropper activ" else "Eyedropper oprit")
                    }
                }
            }
        }
    }

    // --- Bug 2: Smart Tape Strict Per-Document & Per-Page Persistence + Reveal/Hide/Delete ---
    fun createSmartTape(bbox: BoundingBox) {
        val st = _uiState.value
        val docId = st.documentId ?: return
        if (st.mode != DocumentMode.NOTEBOOK) return
        val tape = SmartTapeBlock(
            tapeId = "tap_${UUID.randomUUID().toString().take(8)}",
            documentId = docId,
            pageIndex = st.activePageIndex,
            layerId = st.activeLayerId,
            bbox = bbox,
            revealed = false,
        )
        undoStack.addLast(UndoableOp.SmartTapeAdded(tape))
        redoStack.clear()
        _uiState.update {
            it.copy(
                smartTapes = it.smartTapes + tape,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                renderRevision = it.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().upsertSmartTape(
                SmartTapeEntity(
                    tapeId = tape.tapeId,
                    documentId = docId,
                    pageIndex = tape.pageIndex,
                    layerId = tape.layerId,
                    minX = bbox.minX,
                    minY = bbox.minY,
                    maxX = bbox.maxX,
                    maxY = bbox.maxY,
                    isRevealed = false,
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun toggleSmartTape(tape: SmartTapeBlock) {
        val nextRevealed = !tape.revealed
        _uiState.update { st ->
            st.copy(
                smartTapes = st.smartTapes.map { if (it.tapeId == tape.tapeId) it.copy(revealed = nextRevealed) else it },
                renderRevision = st.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { db.dao().setSmartTapeRevealed(tape.tapeId, nextRevealed) }
    }

    fun showSmartTapeContextMenu(tape: SmartTapeBlock, screenX: Float, screenY: Float) {
        _uiState.update { it.copy(longPressedTape = Triple(tape, screenX, screenY)) }
    }

    fun dismissSmartTapeContextMenu() {
        _uiState.update { it.copy(longPressedTape = null) }
    }

    fun deleteSmartTape(tapeId: String) {
        val removed = _uiState.value.smartTapes.firstOrNull { it.tapeId == tapeId }
        if (removed != null) {
            undoStack.addLast(UndoableOp.SmartTapeDeleted(removed))
            redoStack.clear()
        }
        _uiState.update { st ->
            st.copy(
                smartTapes = st.smartTapes.filterNot { it.tapeId == tapeId },
                longPressedTape = if (st.longPressedTape?.first?.tapeId == tapeId) null else st.longPressedTape,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                renderRevision = st.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { db.dao().deleteSmartTape(tapeId) }
    }

    fun toggleRevealAllSmartTapesOnPage() {
        val st = _uiState.value
        val docId = st.documentId ?: return
        val pageIdx = st.activePageIndex
        val pageTapes = st.smartTapes.filter { it.pageIndex == pageIdx }
        val nextRevealed = pageTapes.any { !it.revealed }
        _uiState.update { cur ->
            cur.copy(
                smartTapes = cur.smartTapes.map {
                    if (it.pageIndex == pageIdx) it.copy(revealed = nextRevealed) else it
                },
                renderRevision = cur.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().setAllSmartTapesRevealed(docId, pageIdx, nextRevealed)
        }
    }

    fun deleteAllSmartTapesOnPage() {
        val st = _uiState.value
        val docId = st.documentId ?: return
        val pageIdx = st.activePageIndex
        _uiState.update { cur ->
            cur.copy(
                smartTapes = cur.smartTapes.filterNot { it.pageIndex == pageIdx },
                longPressedTape = null,
                renderRevision = cur.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { db.dao().deleteAllSmartTapesForPage(docId, pageIdx) }
    }

    // --- Bug 3: Hybrid Offline Math Notes (Auto '=' detect + ML Kit OCR + Insert Label) ---
    fun dismissFloatingMathSuggestion() {
        _uiState.update { it.copy(floatingMathSuggestion = null) }
    }

    fun openMathDialogWithExpression(expr: String = "") {
        _uiState.update {
            it.copy(
                mathDialogInitialText = expr,
                floatingMathSuggestion = null,
                showMathDialog = true,
            )
        }
    }

    fun insertMathResultOnCanvas(
        text: String,
        worldX: Float? = null,
        worldY: Float? = null,
        sourceEquation: String? = null,
        sourceAlreadyHasEquals: Boolean = false,
    ) {
        val st = _uiState.value
        val docId = st.documentId ?: return
        val formattedText = OfflineMathEvaluator.formatInsertionText(text, sourceEndsWithEquals = sourceAlreadyHasEquals)
        val editId = st.editingMathLabelId
        if (editId != null) {
            val existing = st.canvasTextLabels.firstOrNull { it.id == editId }
            if (existing != null) {
                val estW = (formattedText.length * existing.fontSizeSp * 0.62f).coerceIn(80f, 640f)
                val updated = existing.copy(
                    text = formattedText,
                    width = estW,
                    sourceEquationId = sourceEquation ?: existing.sourceEquationId,
                )
                _uiState.update { it.copy(editingMathLabelId = null) }
                updateMathLabel(updated)
                return
            }
        }

        val sug = st.floatingMathSuggestion
        val eqBounds = sug?.equationBounds ?: lastLassoMathBounds
        val (rawX, rawY) = when {
            worldX != null && worldY != null -> worldX to worldY
            sug != null -> sug.worldAnchorX to sug.worldAnchorY
            eqBounds != null -> (eqBounds.maxX + 12f) to eqBounds.centerY
            else -> st.viewport.screenToWorld(520f, 360f)
        }
        val fontSize = (st.activeBrush.baseWidth * 5.5f).coerceIn(22f, 44f)
        val estW = (formattedText.length * fontSize * 0.62f).coerceIn(90f, 600f)
        val estH = (fontSize * 1.45f).coerceAtLeast(32f)

        var tx = rawX
        var ty = rawY
        var finalW = estW
        var targetPageIdx = st.activePageIndex

        // Bug 1B: Strict NOTEBOOK page boundary placement (Right -> Below -> Above -> Absolute Clamp)
        if (st.mode == DocumentMode.NOTEBOOK && st.pages.isNotEmpty()) {
            val anchorPage = eqBounds?.let {
                NotebookPageLayout.findPageContaining(st.pages, it.centerX, it.centerY)
            } ?: NotebookPageLayout.findPageContaining(st.pages, rawX, rawY)
            val pageEntry = anchorPage ?: NotebookPageLayout.allPageBounds(st.pages).firstOrNull { it.first.pageIndex == st.activePageIndex }
                ?: NotebookPageLayout.allPageBounds(st.pages).firstOrNull()
            if (pageEntry != null) {
                targetPageIdx = pageEntry.first.pageIndex
                val pageBounds = pageEntry.second
                val preferred = BoundingBox(
                    minX = rawX - 6f,
                    minY = rawY - estH * 0.80f,
                    maxX = rawX - 6f + estW,
                    maxY = rawY + estH * 0.20f,
                )
                val safeRect = NotebookPageLayout.computeSafePlacementBounds(
                    preferredRect = preferred,
                    pageBounds = pageBounds,
                    padding = 16f,
                    equationBounds = eqBounds,
                    gap = 12f,
                )
                tx = safeRect.minX + 6f
                ty = safeRect.minY + safeRect.height * 0.80f
                finalW = safeRect.width
            }
        }

        val entity = CanvasTextLabelEntity(
            id = "lbl_${UUID.randomUUID().toString().take(8)}",
            documentId = docId,
            pageIndex = targetPageIdx,
            layerId = st.activeLayerId,
            text = formattedText,
            worldX = tx,
            worldY = ty,
            width = finalW,
            height = estH,
            fontSizeSp = fontSize,
            scale = 1.0f,
            rotationDeg = 0f,
            colorHex = st.activeColorHex,
            sourceEquationId = sourceEquation ?: sug?.recognizedExpression,
            createdAt = System.currentTimeMillis(),
        )
        lastLassoMathBounds = null
        undoStack.addLast(UndoableOp.LabelAdded(entity))
        redoStack.clear()
        _uiState.update {
            it.copy(
                canvasTextLabels = it.canvasTextLabels + entity,
                selectedMathLabelId = entity.id,
                selectedMathLabelIds = setOf(entity.id),
                editingMathLabelId = null,
                floatingMathSuggestion = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                renderRevision = it.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(entity) }
        scheduleDebouncedAutoSave()
    }

    fun calculateSelectedLassoStrokes() {
        val selected = _uiState.value.selectedStrokeIds.mapNotNull { loadedStrokes[it] }
        if (selected.isEmpty()) {
            lastLassoMathBounds = null
            openMathDialogWithExpression("")
            return
        }
        lastLassoMathBounds = selected.map { it.bbox }.reduce { acc, b -> acc.union(b) }
        viewModelScope.launch {
            val recognized = mathRecognizer.recognizeStrokes(selected)
            if (recognized.isNullOrBlank()) {
                showTransientHud("Nu am recunoscut ecuația — poți introduce expresia manual")
            }
            openMathDialogWithExpression(recognized ?: "")
        }
    }

    private fun scheduleEqualsAutoDetect() {
        val st = _uiState.value
        if (!st.toolProfile.hasCapability(WorkspaceCapability.MATH_FX)) return
        val recent = loadedStrokes.values.toList()
        if (recent.size < 2) return

        val geometricEquals = EqualsSignDetector.detectFromRecentStrokes(recent)
        val lastStroke = recent.last()

        equalsDetectJob?.cancel()
        equalsDetectJob = viewModelScope.launch {
            delay(if (geometricEquals != null) 580L else 820L)

            val knownPageVars = _uiState.value.canvasTextLabels
                .mapNotNull { it.sourceEquationId }
                .flatMap { src ->
                    OfflineMathEvaluator.evaluateScript(src).finalVariables.keys
                }
                .toSet()

            var expressionCandidate: String? = null
            var eqUnionBounds: BoundingBox? = null
            var anchorX = lastStroke.bbox.maxX + 12f
            var anchorY = lastStroke.bbox.centerY

            if (geometricEquals != null) {
                // Mode A: Geometric '=' detected (2 parallel bars)
                val eqStrokes = strokeRTree.query(geometricEquals.equationRegionBounds)
                    .map { it.payload }
                    .filter { it.strokeId !in geometricEquals.equalsStrokeIds && it.pageIndex == lastStroke.pageIndex }
                    .sortedBy { it.bbox.minX }
                if (eqStrokes.isEmpty()) return@launch

                val recognized = mathRecognizer.recognizeStrokes(eqStrokes)?.trim()
                if (recognized.isNullOrBlank()) return@launch
                expressionCandidate = recognized
                eqUnionBounds = eqStrokes.map { it.bbox }.reduce { acc, b -> acc.union(b) }.union(geometricEquals.equalsBounds)
                anchorX = geometricEquals.resultAnchorX
                anchorY = geometricEquals.resultAnchorY
            } else {
                // Mode B: OCR fallback — if the handwritten row ends with '=' recognized by ML Kit
                val rowStrokes = EqualsSignDetector.collectSameRowStrokes(loadedStrokes.values.toList(), lastStroke)
                if (rowStrokes.size < 2) return@launch
                val recognizedFull = mathRecognizer.recognizeStrokes(rowStrokes)?.trim() ?: return@launch
                val lhsFromOcr = OfflineMathEvaluator.extractOcrTrailingEqualsExpression(recognizedFull) ?: return@launch
                expressionCandidate = lhsFromOcr
                eqUnionBounds = rowStrokes.map { it.bbox }.reduce { acc, b -> acc.union(b) }
                anchorX = eqUnionBounds.maxX + 12f
                anchorY = eqUnionBounds.centerY
            }

            // Anti-false-positive guard: reject isolated letters ('e', 'f', 't') and ordinary words!
            if (!OfflineMathEvaluator.isValidAutoMathExpression(expressionCandidate, knownPageVars)) {
                return@launch
            }

            val summary = OfflineMathEvaluator.evaluateScript(expressionCandidate)
            val answer = summary.latestDisplayAnswer?.takeIf { it.isNotBlank() }
            if (answer == null && summary.latestPlot == null) {
                return@launch
            }

            _uiState.update {
                it.copy(
                    floatingMathSuggestion = FloatingMathSuggestion(
                        recognizedExpression = expressionCandidate,
                        computedAnswer = answer,
                        isPlotCandidate = summary.latestPlot != null,
                        worldAnchorX = anchorX,
                        worldAnchorY = anchorY,
                        equationBounds = eqUnionBounds,
                        errorHint = null,
                    ),
                )
            }
        }
    }

    fun toggleAudioRecording() {
        val docId = _uiState.value.documentId ?: return
        if (audioEngine.isRecording) {
            audioEngine.stopRecording()
            _uiState.update { it.copy(isAudioRecording = false) }
            showTransientHud("Înregistrare audio oprită")
        } else {
            val res = audioEngine.startRecording(docId)
            if (res.isSuccess) {
                _uiState.update { it.copy(isAudioRecording = true) }
                showTransientHud("🎙 Înregistrare audio pornită")
            } else {
                _uiState.update { it.copy(isAudioRecording = false) }
                showTransientHud("Eroare microfon: acordă permisiunea Audio în Setări")
            }
        }
    }

    fun playDocumentAudioFromStart() {
        val docId = _uiState.value.documentId ?: return
        val ok = runCatching { audioEngine.seekAndPlay(docId, 0L) }.isSuccess
        if (!ok) showTransientHud("Nu există o înregistrare audio pentru acest document")
    }

    fun pinAiExplainCard(mode: String, title: String, markdown: String, viewportWidthPx: Float, viewportHeightPx: Float) {
        val st = _uiState.value
        val docId = st.documentId ?: return
        val vp = st.viewport
        val (cx, cy) = vp.screenToWorld(viewportWidthPx * 0.5f, viewportHeightPx * 0.45f)
        val aiLayerId = st.layers.firstOrNull { it.kind == LayerKind.AI_NOTES }?.layerId ?: "lyr_ai_$docId"
        val estimatedLines = (markdown.length / 36 + markdown.count { it == '\n' } + 2).coerceIn(3, 14)
        val initHeight = (46f + estimatedLines * 17f).coerceIn(120f, 340f)
        var card = PinnedAiNoteCard(
            layerId = aiLayerId,
            pageIndex = st.activePageIndex,
            mode = mode,
            title = title,
            markdownBody = markdown,
            anchorX = cx - 40f,
            anchorY = cy,
            cardX = cx - 140f,
            cardY = cy - initHeight * 0.45f,
            width = 300f,
            height = initHeight,
            scale = 1.0f,
            isCollapsed = false,
            sourceRef = SpatialSourceRef.CanvasRegion("cls_pin", cx, cy, vp.zoom),
        )
        if (st.mode == DocumentMode.NOTEBOOK) {
            val pageBounds = NotebookPageLayout.pageBounds(st.pages, st.activePageIndex)
                ?: NotebookPageLayout.allPageBounds(st.pages).firstOrNull()?.second
            if (pageBounds != null) {
                val safe = NotebookPageLayout.computeSafePlacementBounds(card.worldBoundingBox(), pageBounds, padding = 16f)
                card = card.copy(
                    cardX = safe.minX,
                    cardY = safe.minY,
                    width = safe.width.coerceIn(PinnedAiNoteCard.MIN_WIDTH, PinnedAiNoteCard.MAX_WIDTH),
                    height = safe.height.coerceIn(PinnedAiNoteCard.MIN_HEIGHT, PinnedAiNoteCard.MAX_HEIGHT),
                ).clampedInside(pageBounds)
            }
        }
        undoStack.addLast(UndoableOp.AiCardAdded(card))
        redoStack.clear()
        _uiState.update {
            it.copy(
                pinnedAiCards = it.pinnedAiCards + card,
                selectedAiCardId = card.cardId,
                selectedAiCardIds = setOf(card.cardId),
                selectedMathLabelId = null,
                selectedMathLabelIds = emptySet(),
                renderRevision = it.renderRevision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().upsertAiNoteCard(card.toEntity(docId))
        }
    }

    private fun PinnedAiNoteCard.toEntity(documentId: String): CanvasAiNoteEntity {
        val now = System.currentTimeMillis()
        return CanvasAiNoteEntity(
            id = cardId,
            documentId = documentId,
            pageIndex = pageIndex,
            layerId = layerId,
            mode = mode,
            title = title,
            contentMarkdown = markdownBody,
            worldX = cardX,
            worldY = cardY,
            width = width,
            height = height,
            scale = scale,
            isCollapsed = isCollapsed,
            anchorWorldX = anchorX,
            anchorWorldY = anchorY,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun CanvasAiNoteEntity.toDomainCard(): PinnedAiNoteCard = PinnedAiNoteCard(
        cardId = id,
        layerId = layerId,
        pageIndex = pageIndex,
        mode = mode,
        title = title,
        markdownBody = contentMarkdown,
        anchorX = anchorWorldX,
        anchorY = anchorWorldY,
        cardX = worldX,
        cardY = worldY,
        width = width,
        height = height,
        scale = scale,
        isCollapsed = isCollapsed,
        sourceRef = SpatialSourceRef.CanvasRegion("cls_pin", anchorWorldX, anchorWorldY, 1.0f),
    )

    fun jumpToSpatialDeepLink(ref: SpatialSourceRef, viewportWidthPx: Float, viewportHeightPx: Float) {
        when (ref) {
            is SpatialSourceRef.CanvasRegion -> {
                val target = AiDeepLinkNavigator.computeCameraForCanvasDeepLink(ref, viewportWidthPx, viewportHeightPx)
                _uiState.update { it.copy(viewport = target) }
            }
            is SpatialSourceRef.NotebookPage -> selectNotebookPage(ref.pageIndex, viewportWidthPx)
        }
    }

    // Extra Layer CRUD (all with atomic Undo/Redo!)
    private inline fun mutateLayersWithUndo(block: () -> Boolean) {
        val before = layerManager.getLayers()
        val beforeActive = layerManager.getActiveLayer().layerId
        if (!block()) return
        val after = layerManager.getLayers()
        val afterActive = layerManager.getActiveLayer().layerId
        if (before != after) {
            undoStack.addLast(UndoableOp.LayersSnapshotChanged(before, after, beforeActive, afterActive))
            redoStack.clear()
        }
        syncLayersState()
    }

    fun renameLayer(layerId: String, name: String) = mutateLayersWithUndo { layerManager.renameLayer(layerId, name); true }
    fun duplicateLayer(layerId: String) = mutateLayersWithUndo { layerManager.duplicateLayer(layerId); true }
    fun deleteLayer(layerId: String) = mutateLayersWithUndo { layerManager.deleteLayer(layerId) }
    fun moveLayer(fromIndex: Int, toIndex: Int) = mutateLayersWithUndo { layerManager.reorderLayer(fromIndex, toIndex) }
    fun toggleLayerLock(layerId: String) = mutateLayersWithUndo {
        val l = layerManager.getLayers().firstOrNull { it.layerId == layerId } ?: return@mutateLayersWithUndo false
        layerManager.setLocked(layerId, !l.locked); true
    }

    override fun onCleared() {
        super.onCleared()
        audioEngine.release()
    }

    fun toggleSettingsDialog() {
        _uiState.update { it.copy(showSettingsDialog = !it.showSettingsDialog) }
    }

    fun toggleDiagnosticsDialog() {
        _uiState.update { it.copy(showDiagnosticsDialog = !it.showDiagnosticsDialog) }
    }

    fun setShowCreateInEditor(show: Boolean) {
        _uiState.update { it.copy(showCreateInEditorDialog = show) }
    }

    fun selectBrush(tool: BrushTool) {
        focusPenController.setActiveTool(tool)
        val st = _uiState.value
        val cfg = st.toolConfigs[tool] ?: ProBrushEngine.defaultToolConfig(tool)
        val preset = ProBrushEngine.toLegacyBrushPreset(cfg)
        _uiState.update {
            it.copy(
                activeBrush = preset,
                activeColorHex = cfg.colorHex,
                toolConfigs = it.toolConfigs + (tool to cfg),
                radialMenu = RadialMenuState(isOpen = false),
            )
        }
    }

    fun setBrushWidth(width: Float) {
        val cfg = _uiState.value.activeToolConfig
        val def = ProBrushEngine.definitionFor(cfg.tool)
        updateActiveToolConfig(cfg.copy(thickness = width.coerceIn(def.minThickness, def.maxThickness)))
    }

    fun selectColor(hexRgba: String) {
        val cfg = _uiState.value.activeToolConfig
        val updatedCfg = cfg.copy(colorHex = hexRgba)
        _uiState.update { st ->
            val updatedRecent = (listOf(hexRgba) + st.recentColors.filterNot { it == hexRgba }).take(8)
            st.copy(
                activeColorHex = hexRgba,
                toolConfigs = st.toolConfigs + (updatedCfg.tool to updatedCfg),
                recentColors = updatedRecent,
            )
        }
        persistToolConfigAsync(updatedCfg)
    }

    fun setLayerHsb(layerId: String, hueDeg: Float, sat: Float, bright: Float) {
        val updated = layerManager.getLayers().map { l ->
            if (l.layerId == layerId) {
                l.copy(
                    hueShiftDeg = hueDeg.coerceIn(-180f, 180f),
                    saturationScale = sat.coerceIn(0f, 2f),
                    brightnessShift = bright.coerceIn(-0.6f, 0.6f),
                )
            } else l
        }
        layerManager = LayerStackManager(updated)
        layerManager.selectLayer(layerId)
        syncLayersState()
    }

    fun insertVectorShape(shapeType: ShapeType, viewportWidthPx: Float, viewportHeightPx: Float) {
        val st = _uiState.value
        val (cx, cy) = st.viewport.screenToWorld(viewportWidthPx * 0.5f, viewportHeightPx * 0.48f)
        val r = (75f / st.viewport.zoom.coerceAtLeast(0.25f)).coerceIn(30f, 220f)
        val rawPts = when (shapeType) {
            ShapeType.SQUARE -> listOf(
                StrokePoint(cx - r, cy - r, 0.7f, 0f, 0f, 0L),
                StrokePoint(cx + r, cy - r, 0.7f, 0f, 0f, 10L),
                StrokePoint(cx + r, cy + r, 0.7f, 0f, 0f, 20L),
                StrokePoint(cx - r, cy + r, 0.7f, 0f, 0f, 30L),
            )
            ShapeType.RECTANGLE -> listOf(
                StrokePoint(cx - r * 1.4f, cy - r * 0.85f, 0.7f, 0f, 0f, 0L),
                StrokePoint(cx + r * 1.4f, cy - r * 0.85f, 0.7f, 0f, 0f, 10L),
                StrokePoint(cx + r * 1.4f, cy + r * 0.85f, 0.7f, 0f, 0f, 20L),
                StrokePoint(cx - r * 1.4f, cy + r * 0.85f, 0.7f, 0f, 0f, 30L),
            )
            ShapeType.TRIANGLE -> listOf(
                StrokePoint(cx, cy - r, 0.7f, 0f, 0f, 0L),
                StrokePoint(cx + r * 1.05f, cy + r * 0.85f, 0.7f, 0f, 0f, 10L),
                StrokePoint(cx - r * 1.05f, cy + r * 0.85f, 0.7f, 0f, 0f, 20L),
            )
            ShapeType.ARROW -> listOf(
                StrokePoint(cx - r * 1.2f, cy, 0.7f, 0f, 0f, 0L),
                StrokePoint(cx + r * 1.2f, cy, 0.7f, 0f, 0f, 10L),
                StrokePoint(cx + r * 0.75f, cy - r * 0.38f, 0.7f, 0f, 0f, 20L),
                StrokePoint(cx + r * 1.2f, cy, 0.7f, 0f, 0f, 30L),
                StrokePoint(cx + r * 0.75f, cy + r * 0.38f, 0.7f, 0f, 0f, 40L),
            )
            else -> (0..36).map { i ->
                val a = (2.0 * kotlin.math.PI * i / 36.0)
                StrokePoint(cx + kotlin.math.cos(a).toFloat() * r, cy + kotlin.math.sin(a).toFloat() * r, 0.7f, 0f, 0f, i * 4L)
            }
        }
        val pageBounds = if (st.mode == DocumentMode.NOTEBOOK) {
            NotebookPageLayout.pageBounds(st.pages, st.activePageIndex)
        } else null
        val pts = if (pageBounds != null) {
            rawPts.map { pt ->
                val (px, py) = NotebookPageLayout.clampPointToBounds(pt.x, pt.y, pageBounds)
                pt.copy(x = px, y = py)
            }
        } else rawPts
        val cfg = st.activeToolConfig
        onStrokeCommitted(
            VectorStroke(
                strokeId = "shp_${UUID.randomUUID().toString().take(10)}",
                layerId = st.activeLayerId,
                tool = BrushTool.TECHNICAL_PEN,
                color = cfg.colorHex,
                baseWidth = cfg.thickness.coerceIn(2f, 12f),
                blendMode = BlendModeType.NORMAL,
                createdAt = System.currentTimeMillis(),
                bbox = BoundingBox.fromPoints(pts),
                points = pts,
                pageIndex = if (st.mode == DocumentMode.NOTEBOOK) st.activePageIndex else null,
                shapeType = shapeType,
                brushParams = cfg.params,
            ),
        )
    }

    fun applyFloodFillAt(worldX: Float, worldY: Float) {
        val st = _uiState.value
        val refLayerId = layerManager.getReferenceLayer()?.layerId
        val candidates = loadedStrokes.values.filter { s ->
            (refLayerId == null || s.layerId == refLayerId) &&
                s.bbox.expandBy(20f).contains(worldX, worldY)
        }
        val target = candidates.minByOrNull { it.bbox.area }
        val box = target?.bbox ?: BoundingBox(worldX - 48f, worldY - 48f, worldX + 48f, worldY + 48f)
        // Generate filled wash/marker horizontal fill passes inside the enclosing contour
        val step = (box.height / 14f).coerceIn(6f, 24f)
        val fillPts = mutableListOf<StrokePoint>()
        var y = box.minY + step * 0.5f
        var dir = true
        var t = 0L
        while (y <= box.maxY) {
            val x0 = if (dir) box.minX + 3f else box.maxX - 3f
            val x1 = if (dir) box.maxX - 3f else box.minX + 3f
            fillPts += StrokePoint(x0, y, 0.85f, 0f, 0f, t)
            fillPts += StrokePoint(x1, y, 0.85f, 0f, 0f, t + 8L)
            y += step
            dir = !dir
            t += 16L
        }
        if (fillPts.size < 2) return
        val cfg = st.activeToolConfig
        onStrokeCommitted(
            VectorStroke(
                strokeId = "fill_${UUID.randomUUID().toString().take(10)}",
                layerId = st.activeLayerId,
                tool = BrushTool.POSCA_PAINT_MARKER,
                color = cfg.colorHex,
                baseWidth = (step * 1.35f).coerceIn(8f, 48f),
                blendMode = BlendModeType.NORMAL,
                createdAt = System.currentTimeMillis(),
                bbox = BoundingBox.fromPoints(fillPts),
                points = fillPts,
                pageIndex = if (st.mode == DocumentMode.NOTEBOOK) st.activePageIndex else null,
                shapeType = ShapeType.FREEHAND,
                brushParams = StrokeBrushParams(brushId = "color_drop", opacity = cfg.params.opacity, stabilizer = 0f),
            ),
        )
        showTransientHud("ColorDrop Fill aplicat")
    }

    fun applyLiquifyAt(worldX: Float, worldY: Float, dx: Float, dy: Float) {
        val st = _uiState.value
        val g = st.precisionGuides
        val hits = strokeRTree.query(BoundingBox(worldX - g.liquifyRadius, worldY - g.liquifyRadius, worldX + g.liquifyRadius, worldY + g.liquifyRadius))
        if (hits.isEmpty()) return
        for (hit in hits) {
            if (hit.payload.layerId != st.activeLayerId) continue
            val deformed = LiquifyEngine.deformPoints(
                points = hit.payload.points,
                brushX = worldX,
                brushY = worldY,
                dragDx = dx,
                dragDy = dy,
                radius = g.liquifyRadius,
                strength = g.liquifyStrength,
                mode = g.liquifyMode,
            )
            val updated = hit.payload.copy(points = deformed, bbox = BoundingBox.fromPoints(deformed))
            loadedStrokes[updated.strokeId] = updated
            strokeRTree.insert(SpatialEntry(updated.strokeId, updated.bbox, updated))
        }
        bumpRenderRevision(
            nextInvalidateRegion(
                BoundingBox(worldX - g.liquifyRadius * 1.5f, worldY - g.liquifyRadius * 1.5f, worldX + g.liquifyRadius * 1.5f, worldY + g.liquifyRadius * 1.5f),
                st.activeLayerId,
            ),
        )
    }

    fun toggleRuler() {
        _uiState.update { st -> st.copy(ruler = st.ruler.copy(visible = !st.ruler.visible)) }
    }

    fun setGridType(type: DynamicGridType) {
        _uiState.update { st -> st.copy(grid = st.grid.copy(type = type)) }
    }

    fun beginEraseSession() {
        activeEraseSession = ActiveEraseSession()
    }

    /**
     * Phase 2 (ACTION_UP) of Two-Phase 120Hz Eraser:
     * - PRECISION (`ERASER_PARTIAL` / `KNEADED_ERASER`): Non-destructive Ordered Layer Mask Stroke
     *   (`isEraserMask = true`, `PorterDuff.Mode.CLEAR` inside isolated per-layer tiles)!
     *   ZERO `StrokeSplitter` -> preserves exact curved edge bites, O(1) commit, crisp at any zoom,
     *   and 1-tap non-destructive Undo!
     * - WHOLE_STROKE (`ERASER_STROKE`): Pre-filtered R-Tree + `StrokeSplitter.intersectsEraserPath`
     *   for fast whole-stroke deletion in notes.
     */
    fun commitTwoPhaseErasePath(
        eraserPoints: List<StrokePoint>,
        radius: Float,
        tool: BrushTool,
    ) {
        if (eraserPoints.isEmpty()) return
        if (!layerManager.canDrawOnActiveLayer()) return
        val st = _uiState.value
        val docId = st.documentId ?: return
        val r = radius.coerceAtLeast(2f)
        val eraseHighlighterOnly = st.activeToolConfig.params.eraseHighlighterOnly
        val isPrecisionMode = tool == BrushTool.ERASER_PARTIAL || tool == BrushTool.KNEADED_ERASER
        val eraserBbox = BoundingBox.fromPoints(eraserPoints).expandBy(r + 18f)

        // =========================================================================
        // MODE 1: PRECISION / PARTIAL -> Non-Destructive Ordered Layer Mask Stroke
        // =========================================================================
        if (isPrecisionMode && !eraseHighlighterOnly) {
            val diameter = (r * 2f).coerceAtLeast(4f)
            val resampled = if (eraserPoints.size >= 2) {
                ContinuousArcResampler.resampleStroke(eraserPoints, baseWidth = diameter, spacingFactor = 0.20f)
            } else {
                eraserPoints
            }
            val maskPageIdx = if (st.mode == DocumentMode.NOTEBOOK) {
                NotebookPageLayout.findPageContaining(st.pages, resampled.first().x, resampled.first().y)?.first?.pageIndex
                    ?: st.activePageIndex
            } else {
                null
            }
            val softness = st.activeToolConfig.params.softness.coerceIn(0f, 1f)
            val now = System.currentTimeMillis()
            val maskStroke = VectorStroke(
                strokeId = "emask_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                layerId = st.activeLayerId,
                tool = tool,
                color = "#00000000",
                baseWidth = diameter,
                blendMode = BlendModeType.NORMAL,
                createdAt = now,
                bbox = BoundingBox.fromPoints(resampled).expandBy(r),
                points = resampled,
                pageIndex = maskPageIdx,
                shapeType = ShapeType.FREEHAND,
                brushParams = st.activeToolConfig.params,
                isEraserMask = true,
                eraserSoftness = softness,
                orderIndex = nextStrokeOrderIndex(),
            )

            // Also remove any Smart Tapes / Math Labels / AI Cards directly touched in the same atomic Undo
            val removedTapes = ArrayList<SmartTapeBlock>()
            val removedLabels = ArrayList<CanvasTextLabelEntity>()
            val removedAiCards = ArrayList<PinnedAiNoteCard>()
            var nextTapes = st.smartTapes
            var nextLabels = st.canvasTextLabels
            var nextCards = st.pinnedAiCards
            if (st.mode == DocumentMode.NOTEBOOK) {
                val hitTapes = st.smartTapes.filter { it.bbox.intersects(eraserBbox) }
                if (hitTapes.isNotEmpty()) {
                    removedTapes += hitTapes
                    val ids = hitTapes.map { it.tapeId }.toSet()
                    nextTapes = st.smartTapes.filterNot { it.tapeId in ids }
                }
            }
            val hitLabels = st.canvasTextLabels.filter { it.worldBoundingBox().intersects(eraserBbox) }
            if (hitLabels.isNotEmpty()) {
                removedLabels += hitLabels
                val ids = hitLabels.map { it.id }.toSet()
                nextLabels = st.canvasTextLabels.filterNot { it.id in ids }
            }
            val aiVisible = st.layers.firstOrNull { it.kind == LayerKind.AI_NOTES }?.visible ?: true
            if (aiVisible) {
                val hitCards = st.pinnedAiCards.filter { it.worldBoundingBox().intersects(eraserBbox) }
                if (hitCards.isNotEmpty()) {
                    removedAiCards += hitCards
                    val ids = hitCards.map { it.cardId }.toSet()
                    nextCards = st.pinnedAiCards.filterNot { it.cardId in ids }
                }
            }

            loadedStrokes[maskStroke.strokeId] = maskStroke
            strokeRTree.insert(SpatialEntry(maskStroke.strokeId, maskStroke.bbox, maskStroke))
            undoStack.addLast(
                UndoableOp.AddEraserMaskCommand(
                    maskStroke = maskStroke,
                    removedTapes = removedTapes,
                    removedLabels = removedLabels,
                    removedAiCards = removedAiCards,
                ),
            )
            redoStack.clear()

            // O(1) incremental commit on the active layer's tiles (pixel-identical to live Phase 1!)
            _uiState.update { cur ->
                cur.copy(
                    smartTapes = nextTapes,
                    canvasTextLabels = nextLabels,
                    pinnedAiCards = nextCards,
                    selectedMathLabelId = cur.selectedMathLabelId?.takeIf { id -> nextLabels.any { it.id == id } },
                    selectedAiCardId = cur.selectedAiCardId?.takeIf { id -> nextCards.any { it.cardId == id } },
                    contentBounds = strokeRTree.contentBounds(),
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty(),
                    lastCacheMutation = nextIncrementalCommit(listOf(maskStroke)),
                    renderRevision = cur.renderRevision + 1,
                )
            }

            persistStrokesToDbAsync(docId, listOf(maskStroke))
            if (removedTapes.isNotEmpty() || removedLabels.isNotEmpty() || removedAiCards.isNotEmpty()) {
                viewModelScope.launch(Dispatchers.IO) {
                    for (t in removedTapes) db.dao().deleteSmartTape(t.tapeId)
                    for (l in removedLabels) db.dao().deleteCanvasTextLabel(l.id)
                    for (c in removedAiCards) db.dao().deleteAiNoteCard(c.cardId)
                }
            }
            scheduleDebouncedAutoSave()
            return
        }

        // =========================================================================
        // MODE 2: WHOLE_STROKE (or Highlighter-Only Eraser) -> Fast R-Tree deletion
        // =========================================================================
        val candidateStrokes = strokeRTree.query(eraserBbox)
            .map { it.payload }
            .filter { !it.isEraserMask && (!eraseHighlighterOnly || it.tool == BrushTool.HIGHLIGHTER) }

        viewModelScope.launch(Dispatchers.Default) {
            val removedStrokes = ArrayList<VectorStroke>()
            var dirtyBounds: BoundingBox? = eraserBbox

            for (target in candidateStrokes) {
                if (!StrokeSplitter.intersectsEraserPath(target, eraserPoints, r)) continue
                removedStrokes += target
                val pad = (target.baseWidth * 1.5f).coerceAtLeast(12f)
                val tb = target.bbox.expandBy(pad)
                dirtyBounds = dirtyBounds?.union(tb) ?: tb
            }

            withContext(Dispatchers.Main) {
                val curSt = _uiState.value
                val removedTapes = ArrayList<SmartTapeBlock>()
                val removedLabels = ArrayList<CanvasTextLabelEntity>()
                val removedAiCards = ArrayList<PinnedAiNoteCard>()

                var nextTapes = curSt.smartTapes
                var nextLabels = curSt.canvasTextLabels
                var nextCards = curSt.pinnedAiCards

                if (!eraseHighlighterOnly) {
                    if (curSt.mode == DocumentMode.NOTEBOOK) {
                        val hitTapes = curSt.smartTapes.filter { it.bbox.intersects(eraserBbox) }
                        if (hitTapes.isNotEmpty()) {
                            removedTapes += hitTapes
                            val ids = hitTapes.map { it.tapeId }.toSet()
                            nextTapes = curSt.smartTapes.filterNot { it.tapeId in ids }
                        }
                    }
                    val hitLabels = curSt.canvasTextLabels.filter { it.worldBoundingBox().intersects(eraserBbox) }
                    if (hitLabels.isNotEmpty()) {
                        removedLabels += hitLabels
                        val ids = hitLabels.map { it.id }.toSet()
                        nextLabels = curSt.canvasTextLabels.filterNot { it.id in ids }
                    }
                    val aiVisible = curSt.layers.firstOrNull { it.kind == LayerKind.AI_NOTES }?.visible ?: true
                    if (aiVisible) {
                        val hitCards = curSt.pinnedAiCards.filter { it.worldBoundingBox().intersects(eraserBbox) }
                        if (hitCards.isNotEmpty()) {
                            removedAiCards += hitCards
                            val ids = hitCards.map { it.cardId }.toSet()
                            nextCards = curSt.pinnedAiCards.filterNot { it.cardId in ids }
                        }
                    }
                }

                val removedIds = removedStrokes.map { it.strokeId }.toSet()
                if (removedStrokes.isEmpty() && removedTapes.isEmpty() && removedLabels.isEmpty() && removedAiCards.isEmpty()) {
                    bumpRenderRevision(nextInvalidateRegion(eraserBbox))
                    return@withContext
                }

                for (s in removedStrokes) {
                    strokeRTree.remove(s.strokeId)
                    loadedStrokes.remove(s.strokeId)
                }

                undoStack.addLast(
                    UndoableOp.EraseCommand(
                        removedStrokes = removedStrokes,
                        addedSubStrokes = emptyList(),
                        removedTapes = removedTapes,
                        removedLabels = removedLabels,
                        removedAiCards = removedAiCards,
                    ),
                )
                redoStack.clear()

                _uiState.update { cur ->
                    cur.copy(
                        smartTapes = nextTapes,
                        canvasTextLabels = nextLabels,
                        pinnedAiCards = nextCards,
                        selectedMathLabelId = cur.selectedMathLabelId?.takeIf { id -> nextLabels.any { it.id == id } },
                        selectedAiCardId = cur.selectedAiCardId?.takeIf { id -> nextCards.any { it.cardId == id } },
                        contentBounds = strokeRTree.contentBounds(),
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                        lastCacheMutation = nextInvalidateRegion(dirtyBounds, invalidatedStrokeIds = removedIds),
                        renderRevision = cur.renderRevision + 1,
                    )
                }

                viewModelScope.launch(Dispatchers.IO) {
                    for (s in removedStrokes) db.dao().deleteStroke(s.strokeId)
                    for (t in removedTapes) db.dao().deleteSmartTape(t.tapeId)
                    for (l in removedLabels) db.dao().deleteCanvasTextLabel(l.id)
                    for (c in removedAiCards) db.dao().deleteAiNoteCard(c.cardId)
                }
                scheduleDebouncedAutoSave()
            }
        }
    }

    /**
     * Live 120Hz partial or whole-stroke eraser step during ACTION_DOWN / ACTION_MOVE.
     * Returns the affected world [BoundingBox] if any stroke/item was modified so [TiledCanvasCache]
     * can invalidate strictly the touched tiles in real time.
     */
    fun applyLiveEraseStep(
        worldX: Float,
        worldY: Float,
        radius: Float,
        tool: BrushTool,
    ): BoundingBox? {
        if (!layerManager.canDrawOnActiveLayer()) return null
        val session = activeEraseSession ?: ActiveEraseSession().also { activeEraseSession = it }
        val st = _uiState.value
        val eraseHighlighterOnly = st.activeToolConfig.params.eraseHighlighterOnly
        val isPrecisionMode = tool == BrushTool.ERASER_PARTIAL || tool == BrushTool.KNEADED_ERASER
        val r = radius.coerceAtLeast(2f)
        val circleBox = BoundingBox(worldX - r, worldY - r, worldX + r, worldY + r)

        val hits = strokeRTree.query(circleBox.expandBy(12f))
        var stepDirty: BoundingBox? = null

        for (hit in hits) {
            val targetStroke = hit.payload
            if (eraseHighlighterOnly && targetStroke.tool != BrushTool.HIGHLIGHTER) continue

            if (isPrecisionMode) {
                val split = StrokeSplitter.splitStrokeByCircle(targetStroke, worldX, worldY, r)
                if (!split.wasModified) continue

                if (targetStroke.strokeId !in session.currentAddedIds) {
                    session.originalRemovedById.putIfAbsent(targetStroke.strokeId, targetStroke)
                } else {
                    session.currentAddedIds.remove(targetStroke.strokeId)
                }

                strokeRTree.remove(targetStroke.strokeId)
                loadedStrokes.remove(targetStroke.strokeId)

                for (sub in split.subStrokes) {
                    strokeRTree.insert(SpatialEntry(sub.strokeId, sub.bbox, sub))
                    loadedStrokes[sub.strokeId] = sub
                    session.currentAddedIds.add(sub.strokeId)
                }

                val pad = (targetStroke.baseWidth * 1.5f).coerceAtLeast(10f)
                val b = targetStroke.bbox.expandBy(pad)
                stepDirty = stepDirty?.union(b) ?: b
                session.expandDirty(b)
            } else {
                // Whole-stroke eraser: verify actual circle-segment intersection before deleting
                val check = StrokeSplitter.splitStrokeByCircle(targetStroke, worldX, worldY, r + targetStroke.baseWidth * 0.4f)
                if (!check.wasModified) continue

                if (targetStroke.strokeId !in session.currentAddedIds) {
                    session.originalRemovedById.putIfAbsent(targetStroke.strokeId, targetStroke)
                } else {
                    session.currentAddedIds.remove(targetStroke.strokeId)
                }
                strokeRTree.remove(targetStroke.strokeId)
                loadedStrokes.remove(targetStroke.strokeId)

                val pad = (targetStroke.baseWidth * 1.5f).coerceAtLeast(10f)
                val b = targetStroke.bbox.expandBy(pad)
                stepDirty = stepDirty?.union(b) ?: b
                session.expandDirty(b)
            }
        }

        // Also erase touched Smart Tapes, Math/Text Labels, and AI Cards in the same atomic session
        if (!eraseHighlighterOnly) {
            var uiChanged = false
            var nextTapes = st.smartTapes
            if (st.mode == DocumentMode.NOTEBOOK) {
                val hitTapes = st.smartTapes.filter { it.bbox.intersects(circleBox) }
                if (hitTapes.isNotEmpty()) {
                    session.removedTapes.addAll(hitTapes)
                    val hitIds = hitTapes.map { it.tapeId }.toSet()
                    nextTapes = st.smartTapes.filterNot { it.tapeId in hitIds }
                    uiChanged = true
                }
            }
            val hitLabels = st.canvasTextLabels.filter { it.worldBoundingBox().intersects(circleBox) }
            var nextLabels = st.canvasTextLabels
            if (hitLabels.isNotEmpty()) {
                session.removedLabels.addAll(hitLabels)
                val hitIds = hitLabels.map { it.id }.toSet()
                nextLabels = st.canvasTextLabels.filterNot { it.id in hitIds }
                uiChanged = true
            }
            val aiLayerVisible = st.layers.firstOrNull { it.kind == LayerKind.AI_NOTES }?.visible ?: true
            var nextCards = st.pinnedAiCards
            if (aiLayerVisible) {
                val hitCards = st.pinnedAiCards.filter { it.worldBoundingBox().intersects(circleBox) }
                if (hitCards.isNotEmpty()) {
                    session.removedAiCards.addAll(hitCards)
                    val hitIds = hitCards.map { it.cardId }.toSet()
                    nextCards = st.pinnedAiCards.filterNot { it.cardId in hitIds }
                    uiChanged = true
                }
            }
            if (uiChanged) {
                _uiState.update { cur ->
                    cur.copy(
                        smartTapes = nextTapes,
                        canvasTextLabels = nextLabels,
                        pinnedAiCards = nextCards,
                        selectedMathLabelId = cur.selectedMathLabelId?.takeIf { id -> nextLabels.any { it.id == id } },
                        selectedAiCardId = cur.selectedAiCardId?.takeIf { id -> nextCards.any { it.cardId == id } },
                        renderRevision = cur.renderRevision + 1,
                    )
                }
            }
        }

        return stepDirty
    }

    /**
     * Commits the entire eraser drag (ACTION_DOWN -> ACTION_UP) as ONE atomic [UndoableOp.EraseCommand]
     * and persists all stroke deletions and newly split sub-strokes to Room DB.
     */
    fun commitEraseSession() {
        val session = activeEraseSession ?: return
        activeEraseSession = null
        if (!session.hasAnyChange) return
        val docId = _uiState.value.documentId ?: return

        val removedStrokes = session.originalRemovedById.values.toList()
        val addedSubStrokes = session.currentAddedIds.mapNotNull { loadedStrokes[it] }

        undoStack.addLast(
            UndoableOp.EraseCommand(
                removedStrokes = removedStrokes,
                addedSubStrokes = addedSubStrokes,
                removedTapes = session.removedTapes.toList(),
                removedLabels = session.removedLabels.toList(),
                removedAiCards = session.removedAiCards.toList(),
            ),
        )
        redoStack.clear()

        viewModelScope.launch(Dispatchers.IO) {
            for (s in removedStrokes) db.dao().deleteStroke(s.strokeId)
            for (t in session.removedTapes) db.dao().deleteSmartTape(t.tapeId)
            for (l in session.removedLabels) db.dao().deleteCanvasTextLabel(l.id)
            for (c in session.removedAiCards) db.dao().deleteAiNoteCard(c.cardId)
        }
        if (addedSubStrokes.isNotEmpty()) {
            persistStrokesToDbAsync(docId, addedSubStrokes)
        }

        bumpRenderRevision(nextInvalidateRegion(session.dirtyBounds))
        scheduleDebouncedAutoSave()
    }

    /**
     * Rolls back an in-progress erase session (e.g. when palm rejection / FLAG_CANCELED cancels the touch).
     */
    fun cancelEraseSession() {
        val session = activeEraseSession ?: return
        activeEraseSession = null
        if (!session.hasAnyChange) return

        for (addedId in session.currentAddedIds) {
            strokeRTree.remove(addedId)
            loadedStrokes.remove(addedId)
        }
        for (orig in session.originalRemovedById.values) {
            strokeRTree.insert(SpatialEntry(orig.strokeId, orig.bbox, orig))
            loadedStrokes[orig.strokeId] = orig
        }
        if (session.removedTapes.isNotEmpty() || session.removedLabels.isNotEmpty() || session.removedAiCards.isNotEmpty()) {
            _uiState.update { cur ->
                cur.copy(
                    smartTapes = cur.smartTapes + session.removedTapes,
                    canvasTextLabels = cur.canvasTextLabels + session.removedLabels,
                    pinnedAiCards = cur.pinnedAiCards + session.removedAiCards,
                )
            }
        }
        bumpRenderRevision(nextInvalidateRegion(session.dirtyBounds))
    }

    fun onStrokeCommitted(rawStroke: VectorStroke) {
        val docId = _uiState.value.documentId ?: return
        if (!layerManager.canDrawOnActiveLayer()) return
        val stroke = rawStroke.copy(
            audioOffsetMs = audioEngine.currentRecordingOffsetMs(),
            orderIndex = nextStrokeOrderIndex(),
        )

        val eraseHighlighterOnly = _uiState.value.activeToolConfig.params.eraseHighlighterOnly
        if (stroke.tool == BrushTool.ERASER_PARTIAL) {
            val radius = (stroke.baseWidth * 0.5f).coerceAtLeast(2f)
            val hits = strokeRTree.query(stroke.bbox.expandBy(radius + 12f))
            val removed = mutableListOf<VectorStroke>()
            val addedSubs = mutableListOf<VectorStroke>()
            var dirty: BoundingBox? = null
            for (hit in hits) {
                if (eraseHighlighterOnly && hit.payload.tool != BrushTool.HIGHLIGHTER) continue
                val split = StrokeSplitter.splitStrokeByEraserPath(hit.payload, stroke.points, radius)
                if (!split.wasModified) continue
                removed += hit.payload
                strokeRTree.remove(hit.id)
                loadedStrokes.remove(hit.id)
                for (sub in split.subStrokes) {
                    strokeRTree.insert(SpatialEntry(sub.strokeId, sub.bbox, sub))
                    loadedStrokes[sub.strokeId] = sub
                    addedSubs += sub
                }
                val b = hit.payload.bbox.expandBy((hit.payload.baseWidth * 1.5f).coerceAtLeast(10f))
                dirty = dirty?.union(b) ?: b
            }
            if (removed.isNotEmpty()) {
                undoStack.addLast(UndoableOp.EraseCommand(removedStrokes = removed, addedSubStrokes = addedSubs))
                redoStack.clear()
                viewModelScope.launch(Dispatchers.IO) {
                    removed.forEach { db.dao().deleteStroke(it.strokeId) }
                }
                if (addedSubs.isNotEmpty()) persistStrokesToDbAsync(docId, addedSubs)
            }
            bumpRenderRevision(nextInvalidateRegion(dirty))
            scheduleDebouncedAutoSave()
            return
        }

        if (stroke.tool == BrushTool.ERASER_STROKE || stroke.tool == BrushTool.KNEADED_ERASER) {
            val isScribble = stroke.strokeId.startsWith("scribble_")
            val hits = strokeRTree.query(stroke.bbox.expandBy(if (isScribble) 4f else stroke.baseWidth))
            val removed = mutableListOf<VectorStroke>()
            for (hit in hits) {
                if (!isScribble && eraseHighlighterOnly && hit.payload.tool != BrushTool.HIGHLIGHTER) continue
                // Preserved: Scribble-to-Erase deletes ONLY strokes overlapping > 50% with scribble bbox
                if (isScribble && !ShapeSnapRecognizer.overlapsMoreThanHalf(hit.bounds, stroke.bbox)) {
                    continue
                }
                removed += hit.payload
                strokeRTree.remove(hit.id)
                loadedStrokes.remove(hit.id)
                viewModelScope.launch(Dispatchers.IO) { db.dao().deleteStroke(hit.id) }
            }
            if (removed.isNotEmpty()) {
                undoStack.addLast(UndoableOp.EraseCommand(removedStrokes = removed, addedSubStrokes = emptyList()))
                redoStack.clear()
            }
            bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(removed)))
            scheduleDebouncedAutoSave()
            return
        }

        val stNow = _uiState.value
        val strokesToCommit = if (stNow.mode == DocumentMode.DRAWING && stNow.symmetry.mode != SymmetryMode.OFF) {
            SymmetryEngine.generateSymmetricStrokes(stroke, stNow.symmetry)
        } else {
            listOf(stroke)
        }

        for (s in strokesToCommit) {
            strokeRTree.insert(SpatialEntry(s.strokeId, s.bbox, s))
            loadedStrokes[s.strokeId] = s
        }
        undoStack.addLast(UndoableOp.StrokesBatchAdded(strokesToCommit))
        redoStack.clear()
        // O(1) incremental tile commit — draws ONLY this stroke on its 1–4 intersecting tiles!
        bumpRenderRevision(nextIncrementalCommit(strokesToCommit))
        scheduleEqualsAutoDetect()
        scheduleDebouncedAutoSave()

        viewModelScope.launch(Dispatchers.IO) {
            val entities = strokesToCommit.map { s ->
                StrokeEntity(
                    strokeId = s.strokeId,
                    documentId = docId,
                    layerId = s.layerId,
                    pageIndex = s.pageIndex,
                    tool = s.tool.name.lowercase(),
                    color = s.color,
                    baseWidth = s.baseWidth,
                    blendMode = s.blendMode.name.lowercase(),
                    createdAt = s.createdAt,
                    audioOffsetMs = s.audioOffsetMs,
                    minX = s.bbox.minX,
                    minY = s.bbox.minY,
                    maxX = s.bbox.maxX,
                    maxY = s.bbox.maxY,
                    pointsJson = json.encodeToString(s.points),
                    shapeType = s.shapeType.name.lowercase(),
                    brushParamsJson = s.brushParams?.let { json.encodeToString(it) },
                    isEraserMask = s.isEraserMask,
                    eraserSoftness = s.eraserSoftness,
                    orderIndex = s.orderIndex,
                )
            }
            db.dao().upsertStrokes(entities)
            // Thumbnail refresh is handled by scheduleDebouncedAutoSave() so Room Flow never churns per stroke!
        }
    }

    fun handlePenActions(actions: List<PenAction>) {
        for (action in actions) {
            when (action) {
                is PenAction.OpenRadialMenu -> _uiState.update {
                    it.copy(radialMenu = RadialMenuState(true, action.anchorX, action.anchorY))
                }
                is PenAction.CloseRadialMenu -> _uiState.update {
                    it.copy(radialMenu = RadialMenuState(false))
                }
                is PenAction.SwitchTool -> selectBrush(action.tool)
                is PenAction.UndoRequested -> undo()
                is PenAction.RedoRequested -> redo()
                is PenAction.AdjustSlideParameter -> applyBarrelSlide(action.target, action.deltaNormalized)
                is PenAction.DiagnosticsUpdated -> _uiState.update { it.copy(diagnostics = action.snapshot) }
                else -> Unit
            }
        }
    }

    private fun applyBarrelSlide(target: SlideGestureTarget, delta: Float) {
        when (target) {
            SlideGestureTarget.BRUSH_WIDTH -> {
                val nextW = (_uiState.value.activeBrush.baseWidth + delta * 6f).coerceIn(1f, 64f)
                setBrushWidth(nextW)
                showTransientHud("Grosime: ${"%.1f".format(nextW)} px")
            }
            SlideGestureTarget.OPACITY -> {
                val nextOp = (_uiState.value.activeBrush.opacity + delta * 0.15f).coerceIn(0.1f, 1f)
                _uiState.update { st -> st.copy(activeBrush = st.activeBrush.copy(opacity = nextOp)) }
                showTransientHud("Opacitate: ${(nextOp * 100).toInt()}%")
            }
            SlideGestureTarget.ZOOM -> {
                val nextZ = (_uiState.value.viewport.zoom * (1f + delta * 0.15f)).coerceIn(0.08f, 12f)
                _uiState.update { st -> st.copy(viewport = st.viewport.copy(zoom = nextZ)) }
                showTransientHud("Zoom: ${(nextZ * 100).toInt()}%")
            }
        }
    }

    private fun persistStrokesToDbAsync(docId: String, strokes: List<VectorStroke>) {
        if (strokes.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().upsertStrokes(
                strokes.map { s ->
                    StrokeEntity(
                        strokeId = s.strokeId,
                        documentId = docId,
                        layerId = s.layerId,
                        pageIndex = s.pageIndex,
                        tool = s.tool.name.lowercase(),
                        color = s.color,
                        baseWidth = s.baseWidth,
                        blendMode = s.blendMode.name.lowercase(),
                        createdAt = s.createdAt,
                        audioOffsetMs = s.audioOffsetMs,
                        minX = s.bbox.minX,
                        minY = s.bbox.minY,
                        maxX = s.bbox.maxX,
                        maxY = s.bbox.maxY,
                        pointsJson = json.encodeToString(s.points),
                        shapeType = s.shapeType.name.lowercase(),
                        brushParamsJson = s.brushParams?.let { json.encodeToString(it) },
                        isEraserMask = s.isEraserMask,
                        eraserSoftness = s.eraserSoftness,
                        orderIndex = s.orderIndex,
                    )
                },
            )
        }
    }

    fun undo() {
        val docId = _uiState.value.documentId
        when (val last = undoStack.removeLastOrNull() ?: return) {
            is UndoableOp.StrokesBatchAdded -> {
                for (s in last.strokes) {
                    strokeRTree.remove(s.strokeId)
                    loadedStrokes.remove(s.strokeId)
                    viewModelScope.launch(Dispatchers.IO) { db.dao().deleteStroke(s.strokeId) }
                }
                redoStack.addLast(last)
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(last.strokes)))
            }
            is UndoableOp.StrokesDeleted -> {
                for (s in last.strokes) {
                    strokeRTree.insert(SpatialEntry(s.strokeId, s.bbox, s))
                    loadedStrokes[s.strokeId] = s
                }
                if (docId != null) persistStrokesToDbAsync(docId, last.strokes)
                redoStack.addLast(last)
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(last.strokes)))
            }
            is UndoableOp.EraseCommand -> {
                for (sub in last.addedSubStrokes) {
                    strokeRTree.remove(sub.strokeId)
                    loadedStrokes.remove(sub.strokeId)
                    viewModelScope.launch(Dispatchers.IO) { db.dao().deleteStroke(sub.strokeId) }
                }
                for (orig in last.removedStrokes) {
                    strokeRTree.insert(SpatialEntry(orig.strokeId, orig.bbox, orig))
                    loadedStrokes[orig.strokeId] = orig
                }
                if (docId != null && last.removedStrokes.isNotEmpty()) {
                    persistStrokesToDbAsync(docId, last.removedStrokes)
                }
                if (last.removedTapes.isNotEmpty() || last.removedLabels.isNotEmpty() || last.removedAiCards.isNotEmpty()) {
                    _uiState.update { st ->
                        st.copy(
                            smartTapes = st.smartTapes + last.removedTapes,
                            canvasTextLabels = st.canvasTextLabels + last.removedLabels,
                            pinnedAiCards = st.pinnedAiCards + last.removedAiCards,
                        )
                    }
                    if (docId != null) {
                        viewModelScope.launch(Dispatchers.IO) {
                            last.removedTapes.forEach { t ->
                                db.dao().upsertSmartTape(
                                    SmartTapeEntity(
                                        t.tapeId, docId, t.pageIndex, t.layerId,
                                        t.bbox.minX, t.bbox.minY, t.bbox.maxX, t.bbox.maxY,
                                        t.revealed, System.currentTimeMillis(),
                                    ),
                                )
                            }
                            last.removedLabels.forEach { db.dao().upsertCanvasTextLabel(it) }
                            if (last.removedAiCards.isNotEmpty()) {
                                db.dao().upsertAiNoteCards(last.removedAiCards.map { it.toEntity(docId) })
                            }
                        }
                    }
                }
                redoStack.addLast(last)
                val affectedIds = (last.removedStrokes + last.addedSubStrokes).map { it.strokeId }.toSet()
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(last.removedStrokes + last.addedSubStrokes), invalidatedStrokeIds = affectedIds))
            }
            is UndoableOp.AddEraserMaskCommand -> {
                val mask = last.maskStroke
                strokeRTree.remove(mask.strokeId)
                loadedStrokes.remove(mask.strokeId)
                viewModelScope.launch(Dispatchers.IO) { db.dao().deleteStroke(mask.strokeId) }
                if (last.removedTapes.isNotEmpty() || last.removedLabels.isNotEmpty() || last.removedAiCards.isNotEmpty()) {
                    _uiState.update { st ->
                        st.copy(
                            smartTapes = st.smartTapes + last.removedTapes,
                            canvasTextLabels = st.canvasTextLabels + last.removedLabels,
                            pinnedAiCards = st.pinnedAiCards + last.removedAiCards,
                        )
                    }
                    if (docId != null) {
                        viewModelScope.launch(Dispatchers.IO) {
                            last.removedTapes.forEach { t ->
                                db.dao().upsertSmartTape(
                                    SmartTapeEntity(
                                        t.tapeId, docId, t.pageIndex, t.layerId,
                                        t.bbox.minX, t.bbox.minY, t.bbox.maxX, t.bbox.maxY,
                                        t.revealed, System.currentTimeMillis(),
                                    ),
                                )
                            }
                            last.removedLabels.forEach { db.dao().upsertCanvasTextLabel(it) }
                            if (last.removedAiCards.isNotEmpty()) {
                                db.dao().upsertAiNoteCards(last.removedAiCards.map { it.toEntity(docId) })
                            }
                        }
                    }
                }
                redoStack.addLast(last)
                val maskBounds = mask.bbox.expandBy((mask.baseWidth * 1.5f).coerceAtLeast(16f))
                bumpRenderRevision(nextInvalidateRegion(maskBounds, layerId = mask.layerId, invalidatedStrokeIds = setOf(mask.strokeId)))
            }
            is UndoableOp.TransformSelectionCommand -> {
                for (cloned in last.addedClonedMasks) {
                    strokeRTree.remove(cloned.strokeId)
                    loadedStrokes.remove(cloned.strokeId)
                    viewModelScope.launch(Dispatchers.IO) { db.dao().deleteStroke(cloned.strokeId) }
                }
                for (s in last.beforeStrokes) {
                    strokeRTree.insert(SpatialEntry(s.strokeId, s.bbox, s))
                    loadedStrokes[s.strokeId] = s
                }
                if (docId != null && last.beforeStrokes.isNotEmpty()) {
                    persistStrokesToDbAsync(docId, last.beforeStrokes)
                }
                val beforeLabelMap = last.beforeLabels.associateBy { it.id }
                val beforeAiMap = last.beforeAiCards.associateBy { it.cardId }
                if (beforeLabelMap.isNotEmpty() || beforeAiMap.isNotEmpty()) {
                    _uiState.update { st ->
                        st.copy(
                            canvasTextLabels = st.canvasTextLabels.map { beforeLabelMap[it.id] ?: it },
                            pinnedAiCards = st.pinnedAiCards.map { beforeAiMap[it.cardId] ?: it },
                        )
                    }
                    viewModelScope.launch(Dispatchers.IO) {
                        last.beforeLabels.forEach { db.dao().upsertCanvasTextLabel(it) }
                        if (docId != null && last.beforeAiCards.isNotEmpty()) {
                            db.dao().upsertAiNoteCards(last.beforeAiCards.map { it.toEntity(docId) })
                        }
                    }
                }
                redoStack.addLast(last)
                val transformedIds = (last.beforeStrokes + last.addedClonedMasks).map { it.strokeId }.toSet()
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(last.beforeStrokes + last.afterStrokes + last.addedClonedMasks), invalidatedStrokeIds = transformedIds))
            }
            is UndoableOp.DuplicateSelectionCommand -> {
                val removedStrokeIds = last.addedStrokes.map { it.strokeId }.toSet()
                val removedLabelIds = last.addedLabels.map { it.id }.toSet()
                val removedAiIds = last.addedAiCards.map { it.cardId }.toSet()
                for (s in last.addedStrokes) {
                    strokeRTree.remove(s.strokeId)
                    loadedStrokes.remove(s.strokeId)
                    viewModelScope.launch(Dispatchers.IO) { db.dao().deleteStroke(s.strokeId) }
                }
                viewModelScope.launch(Dispatchers.IO) {
                    last.addedLabels.forEach { db.dao().deleteCanvasTextLabel(it.id) }
                    last.addedAiCards.forEach { db.dao().deleteAiNoteCard(it.cardId) }
                }
                _uiState.update { st ->
                    st.copy(
                        canvasTextLabels = st.canvasTextLabels.filterNot { it.id in removedLabelIds },
                        pinnedAiCards = st.pinnedAiCards.filterNot { it.cardId in removedAiIds },
                        selectedStrokeIds = st.selectedStrokeIds - removedStrokeIds,
                        selectedMathLabelIds = st.selectedMathLabelIds - removedLabelIds,
                        selectedAiCardIds = st.selectedAiCardIds - removedAiIds,
                    )
                }
                redoStack.addLast(last)
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(last.addedStrokes)))
            }
            is UndoableOp.LabelAdded -> {
                redoStack.addLast(last)
                _uiState.update { st ->
                    st.copy(
                        canvasTextLabels = st.canvasTextLabels.filterNot { it.id == last.label.id },
                        selectedMathLabelId = if (st.selectedMathLabelId == last.label.id) null else st.selectedMathLabelId,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().deleteCanvasTextLabel(last.label.id) }
            }
            is UndoableOp.LabelDeleted -> {
                redoStack.addLast(last)
                _uiState.update { st ->
                    st.copy(
                        canvasTextLabels = st.canvasTextLabels + last.label,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(last.label) }
            }
            is UndoableOp.LabelUpdated -> {
                redoStack.addLast(last)
                _uiState.update { st ->
                    st.copy(
                        canvasTextLabels = st.canvasTextLabels.map { if (it.id == last.before.id) last.before else it },
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(last.before) }
            }
            is UndoableOp.SmartTapeAdded -> {
                redoStack.addLast(last)
                _uiState.update { st ->
                    st.copy(
                        smartTapes = st.smartTapes.filterNot { it.tapeId == last.tape.tapeId },
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().deleteSmartTape(last.tape.tapeId) }
            }
            is UndoableOp.SmartTapeDeleted -> {
                redoStack.addLast(last)
                _uiState.update { st ->
                    st.copy(
                        smartTapes = st.smartTapes + last.tape,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                if (docId != null) {
                    viewModelScope.launch(Dispatchers.IO) {
                        db.dao().upsertSmartTape(
                            SmartTapeEntity(
                                last.tape.tapeId, docId, last.tape.pageIndex, last.tape.layerId,
                                last.tape.bbox.minX, last.tape.bbox.minY, last.tape.bbox.maxX, last.tape.bbox.maxY,
                                last.tape.revealed, System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }
            is UndoableOp.AiCardAdded -> {
                redoStack.addLast(last)
                _uiState.update { st ->
                    st.copy(
                        pinnedAiCards = st.pinnedAiCards.filterNot { it.cardId == last.card.cardId },
                        selectedAiCardId = if (st.selectedAiCardId == last.card.cardId) null else st.selectedAiCardId,
                        selectedAiCardIds = st.selectedAiCardIds - last.card.cardId,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().deleteAiNoteCard(last.card.cardId) }
            }
            is UndoableOp.AiCardDeleted -> {
                redoStack.addLast(last)
                _uiState.update { st ->
                    st.copy(
                        pinnedAiCards = st.pinnedAiCards + last.card,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                if (docId != null) {
                    viewModelScope.launch(Dispatchers.IO) { db.dao().upsertAiNoteCard(last.card.toEntity(docId)) }
                }
            }
            is UndoableOp.AiCardUpdated -> {
                redoStack.addLast(last)
                _uiState.update { st ->
                    st.copy(
                        pinnedAiCards = st.pinnedAiCards.map { if (it.cardId == last.before.cardId) last.before else it },
                        renderRevision = st.renderRevision + 1,
                    )
                }
                if (docId != null) {
                    viewModelScope.launch(Dispatchers.IO) { db.dao().upsertAiNoteCard(last.before.toEntity(docId)) }
                }
            }
            is UndoableOp.LayersSnapshotChanged -> {
                redoStack.addLast(last)
                layerManager = LayerStackManager(last.before)
                layerManager.selectLayer(last.beforeActiveId)
                syncLayersState()
            }
        }
        _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
        scheduleDebouncedAutoSave()
    }

    fun redo() {
        val docId = _uiState.value.documentId
        when (val restoredOp = redoStack.removeLastOrNull() ?: return) {
            is UndoableOp.StrokesBatchAdded -> {
                for (s in restoredOp.strokes) {
                    strokeRTree.insert(SpatialEntry(s.strokeId, s.bbox, s))
                    loadedStrokes[s.strokeId] = s
                }
                undoStack.addLast(restoredOp)
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(restoredOp.strokes)))
                if (docId != null) persistStrokesToDbAsync(docId, restoredOp.strokes)
            }
            is UndoableOp.StrokesDeleted -> {
                for (s in restoredOp.strokes) {
                    strokeRTree.remove(s.strokeId)
                    loadedStrokes.remove(s.strokeId)
                    viewModelScope.launch(Dispatchers.IO) { db.dao().deleteStroke(s.strokeId) }
                }
                undoStack.addLast(restoredOp)
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(restoredOp.strokes)))
            }
            is UndoableOp.EraseCommand -> {
                for (orig in restoredOp.removedStrokes) {
                    strokeRTree.remove(orig.strokeId)
                    loadedStrokes.remove(orig.strokeId)
                    viewModelScope.launch(Dispatchers.IO) { db.dao().deleteStroke(orig.strokeId) }
                }
                for (sub in restoredOp.addedSubStrokes) {
                    strokeRTree.insert(SpatialEntry(sub.strokeId, sub.bbox, sub))
                    loadedStrokes[sub.strokeId] = sub
                }
                if (docId != null && restoredOp.addedSubStrokes.isNotEmpty()) {
                    persistStrokesToDbAsync(docId, restoredOp.addedSubStrokes)
                }
                val remTapeIds = restoredOp.removedTapes.map { it.tapeId }.toSet()
                val remLabelIds = restoredOp.removedLabels.map { it.id }.toSet()
                val remAiIds = restoredOp.removedAiCards.map { it.cardId }.toSet()
                if (remTapeIds.isNotEmpty() || remLabelIds.isNotEmpty() || remAiIds.isNotEmpty()) {
                    _uiState.update { st ->
                        st.copy(
                            smartTapes = st.smartTapes.filterNot { it.tapeId in remTapeIds },
                            canvasTextLabels = st.canvasTextLabels.filterNot { it.id in remLabelIds },
                            pinnedAiCards = st.pinnedAiCards.filterNot { it.cardId in remAiIds },
                        )
                    }
                    viewModelScope.launch(Dispatchers.IO) {
                        remTapeIds.forEach { db.dao().deleteSmartTape(it) }
                        remLabelIds.forEach { db.dao().deleteCanvasTextLabel(it) }
                        remAiIds.forEach { db.dao().deleteAiNoteCard(it) }
                    }
                }
                undoStack.addLast(restoredOp)
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(restoredOp.removedStrokes + restoredOp.addedSubStrokes)))
            }
            is UndoableOp.AddEraserMaskCommand -> {
                val mask = restoredOp.maskStroke
                strokeRTree.insert(SpatialEntry(mask.strokeId, mask.bbox, mask))
                loadedStrokes[mask.strokeId] = mask
                if (docId != null) persistStrokesToDbAsync(docId, listOf(mask))
                val remTapeIds = restoredOp.removedTapes.map { it.tapeId }.toSet()
                val remLabelIds = restoredOp.removedLabels.map { it.id }.toSet()
                val remAiIds = restoredOp.removedAiCards.map { it.cardId }.toSet()
                if (remTapeIds.isNotEmpty() || remLabelIds.isNotEmpty() || remAiIds.isNotEmpty()) {
                    _uiState.update { st ->
                        st.copy(
                            smartTapes = st.smartTapes.filterNot { it.tapeId in remTapeIds },
                            canvasTextLabels = st.canvasTextLabels.filterNot { it.id in remLabelIds },
                            pinnedAiCards = st.pinnedAiCards.filterNot { it.cardId in remAiIds },
                        )
                    }
                    viewModelScope.launch(Dispatchers.IO) {
                        remTapeIds.forEach { db.dao().deleteSmartTape(it) }
                        remLabelIds.forEach { db.dao().deleteCanvasTextLabel(it) }
                        remAiIds.forEach { db.dao().deleteAiNoteCard(it) }
                    }
                }
                undoStack.addLast(restoredOp)
                bumpRenderRevision(nextIncrementalCommit(listOf(mask)))
            }
            is UndoableOp.TransformSelectionCommand -> {
                for (s in restoredOp.afterStrokes) {
                    strokeRTree.insert(SpatialEntry(s.strokeId, s.bbox, s))
                    loadedStrokes[s.strokeId] = s
                }
                for (cloned in restoredOp.addedClonedMasks) {
                    strokeRTree.insert(SpatialEntry(cloned.strokeId, cloned.bbox, cloned))
                    loadedStrokes[cloned.strokeId] = cloned
                }
                val allAfter = restoredOp.afterStrokes + restoredOp.addedClonedMasks
                if (docId != null && allAfter.isNotEmpty()) {
                    persistStrokesToDbAsync(docId, allAfter)
                }
                val afterLabelMap = restoredOp.afterLabels.associateBy { it.id }
                val afterAiMap = restoredOp.afterAiCards.associateBy { it.cardId }
                if (afterLabelMap.isNotEmpty() || afterAiMap.isNotEmpty()) {
                    _uiState.update { st ->
                        st.copy(
                            canvasTextLabels = st.canvasTextLabels.map { afterLabelMap[it.id] ?: it },
                            pinnedAiCards = st.pinnedAiCards.map { afterAiMap[it.cardId] ?: it },
                        )
                    }
                    viewModelScope.launch(Dispatchers.IO) {
                        restoredOp.afterLabels.forEach { db.dao().upsertCanvasTextLabel(it) }
                        if (docId != null && restoredOp.afterAiCards.isNotEmpty()) {
                            db.dao().upsertAiNoteCards(restoredOp.afterAiCards.map { it.toEntity(docId) })
                        }
                    }
                }
                undoStack.addLast(restoredOp)
                val transformedIds = (restoredOp.afterStrokes + restoredOp.addedClonedMasks).map { it.strokeId }.toSet()
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(restoredOp.beforeStrokes + restoredOp.afterStrokes + restoredOp.addedClonedMasks), invalidatedStrokeIds = transformedIds))
            }
            is UndoableOp.DuplicateSelectionCommand -> {
                for (s in restoredOp.addedStrokes) {
                    strokeRTree.insert(SpatialEntry(s.strokeId, s.bbox, s))
                    loadedStrokes[s.strokeId] = s
                }
                if (docId != null && restoredOp.addedStrokes.isNotEmpty()) {
                    persistStrokesToDbAsync(docId, restoredOp.addedStrokes)
                }
                if (restoredOp.addedLabels.isNotEmpty() || restoredOp.addedAiCards.isNotEmpty()) {
                    _uiState.update { st ->
                        st.copy(
                            canvasTextLabels = st.canvasTextLabels + restoredOp.addedLabels,
                            pinnedAiCards = st.pinnedAiCards + restoredOp.addedAiCards,
                        )
                    }
                    viewModelScope.launch(Dispatchers.IO) {
                        restoredOp.addedLabels.forEach { db.dao().upsertCanvasTextLabel(it) }
                        if (docId != null && restoredOp.addedAiCards.isNotEmpty()) {
                            db.dao().upsertAiNoteCards(restoredOp.addedAiCards.map { it.toEntity(docId) })
                        }
                    }
                }
                undoStack.addLast(restoredOp)
                bumpRenderRevision(nextInvalidateRegion(unionStrokeBounds(restoredOp.addedStrokes)))
            }
            is UndoableOp.LabelAdded -> {
                undoStack.addLast(restoredOp)
                _uiState.update { st ->
                    st.copy(
                        canvasTextLabels = st.canvasTextLabels + restoredOp.label,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(restoredOp.label) }
            }
            is UndoableOp.LabelDeleted -> {
                undoStack.addLast(restoredOp)
                _uiState.update { st ->
                    st.copy(
                        canvasTextLabels = st.canvasTextLabels.filterNot { it.id == restoredOp.label.id },
                        selectedMathLabelId = if (st.selectedMathLabelId == restoredOp.label.id) null else st.selectedMathLabelId,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().deleteCanvasTextLabel(restoredOp.label.id) }
            }
            is UndoableOp.LabelUpdated -> {
                undoStack.addLast(restoredOp)
                _uiState.update { st ->
                    st.copy(
                        canvasTextLabels = st.canvasTextLabels.map { if (it.id == restoredOp.after.id) restoredOp.after else it },
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().upsertCanvasTextLabel(restoredOp.after) }
            }
            is UndoableOp.SmartTapeAdded -> {
                undoStack.addLast(restoredOp)
                _uiState.update { st ->
                    st.copy(
                        smartTapes = st.smartTapes + restoredOp.tape,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                if (docId != null) {
                    viewModelScope.launch(Dispatchers.IO) {
                        db.dao().upsertSmartTape(
                            SmartTapeEntity(
                                restoredOp.tape.tapeId, docId, restoredOp.tape.pageIndex, restoredOp.tape.layerId,
                                restoredOp.tape.bbox.minX, restoredOp.tape.bbox.minY, restoredOp.tape.bbox.maxX, restoredOp.tape.bbox.maxY,
                                restoredOp.tape.revealed, System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }
            is UndoableOp.SmartTapeDeleted -> {
                undoStack.addLast(restoredOp)
                _uiState.update { st ->
                    st.copy(
                        smartTapes = st.smartTapes.filterNot { it.tapeId == restoredOp.tape.tapeId },
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().deleteSmartTape(restoredOp.tape.tapeId) }
            }
            is UndoableOp.AiCardAdded -> {
                undoStack.addLast(restoredOp)
                _uiState.update { st ->
                    st.copy(
                        pinnedAiCards = st.pinnedAiCards + restoredOp.card,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                if (docId != null) {
                    viewModelScope.launch(Dispatchers.IO) { db.dao().upsertAiNoteCard(restoredOp.card.toEntity(docId)) }
                }
            }
            is UndoableOp.AiCardDeleted -> {
                undoStack.addLast(restoredOp)
                _uiState.update { st ->
                    st.copy(
                        pinnedAiCards = st.pinnedAiCards.filterNot { it.cardId == restoredOp.card.cardId },
                        selectedAiCardId = if (st.selectedAiCardId == restoredOp.card.cardId) null else st.selectedAiCardId,
                        selectedAiCardIds = st.selectedAiCardIds - restoredOp.card.cardId,
                        renderRevision = st.renderRevision + 1,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) { db.dao().deleteAiNoteCard(restoredOp.card.cardId) }
            }
            is UndoableOp.AiCardUpdated -> {
                undoStack.addLast(restoredOp)
                _uiState.update { st ->
                    st.copy(
                        pinnedAiCards = st.pinnedAiCards.map { if (it.cardId == restoredOp.after.cardId) restoredOp.after else it },
                        renderRevision = st.renderRevision + 1,
                    )
                }
                if (docId != null) {
                    viewModelScope.launch(Dispatchers.IO) { db.dao().upsertAiNoteCard(restoredOp.after.toEntity(docId)) }
                }
            }
            is UndoableOp.LayersSnapshotChanged -> {
                undoStack.addLast(restoredOp)
                layerManager = LayerStackManager(restoredOp.after)
                layerManager.selectLayer(restoredOp.afterActiveId)
                syncLayersState()
            }
        }
        _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
        scheduleDebouncedAutoSave()
    }

    // --- Layers (all mutations atomic with Undo/Redo) ---
    fun addLayer() = mutateLayersWithUndo { layerManager.addLayer("Layer ${layerManager.getLayers().size + 1}"); true }
    fun selectLayer(layerId: String) { layerManager.selectLayer(layerId); syncLayersState() }
    fun toggleLayerVisibility(layerId: String) = mutateLayersWithUndo {
        val l = layerManager.getLayers().firstOrNull { it.layerId == layerId } ?: return@mutateLayersWithUndo false
        layerManager.setVisibility(layerId, !l.visible); true
    }
    fun setLayerOpacity(layerId: String, opacity: Float) = mutateLayersWithUndo { layerManager.setOpacity(layerId, opacity); true }
    fun setLayerBlendMode(layerId: String, mode: BlendModeType) = mutateLayersWithUndo { layerManager.setBlendMode(layerId, mode); true }
    fun toggleAlphaLock(layerId: String) = mutateLayersWithUndo {
        val l = layerManager.getLayers().firstOrNull { it.layerId == layerId } ?: return@mutateLayersWithUndo false
        layerManager.setAlphaLock(layerId, !l.alphaLock); true
    }
    fun toggleClippingMask(layerId: String) = mutateLayersWithUndo {
        val l = layerManager.getLayers().firstOrNull { it.layerId == layerId } ?: return@mutateLayersWithUndo false
        layerManager.setClippingMask(layerId, !l.clippingMask); true
    }
    fun toggleReferenceLayer(layerId: String) = mutateLayersWithUndo {
        val currentRef = layerManager.getReferenceLayer()?.layerId
        layerManager.setReferenceLayer(if (currentRef == layerId) null else layerId); true
    }
    fun mergeLayerDown(layerId: String) = mutateLayersWithUndo {
        val docId = _uiState.value.documentId ?: return@mutateLayersWithUndo false
        val merged = layerManager.mergeDown(layerId) ?: return@mutateLayersWithUndo false
        val (srcId, dstId) = merged
        viewModelScope.launch(Dispatchers.IO) { db.dao().reassignLayerStrokes(docId, srcId, dstId) }
        true
    }

    // --- Notebook Pages & Margin Expansion ---
    fun appendNotebookPage(template: PageTemplate) {
        val page = pageManager.appendPage(template = template)
        persistPagesAndSync(page.pageIndex)
    }

    fun selectNotebookPage(pageIndex: Int, viewportWidthPx: Float) {
        val pages = pageManager.getPages()
        if (pageIndex !in pages.indices) return
        var yOffset = 40f
        for (i in 0 until pageIndex) {
            yOffset += pages[i].heightPt + 48f
        }
        val zoom = _uiState.value.viewport.zoom
        _uiState.update {
            it.copy(
                activePageIndex = pageIndex,
                viewport = CameraViewport(offsetX = viewportWidthPx * 0.5f, offsetY = 48f - yOffset * zoom, zoom = zoom),
            )
        }
    }

    fun setNotebookPageTemplate(pageIndex: Int, template: PageTemplate) {
        pageManager.setTemplate(pageIndex, template)
        persistPagesAndSync(pageIndex)
    }

    fun deleteNotebookPage(pageIndex: Int) {
        if (pageManager.removePage(pageIndex)) {
            persistPagesAndSync(0)
        }
    }

    fun setMarginExpansion(leftRatio: Float, rightRatio: Float) {
        val idx = _uiState.value.activePageIndex
        pageManager.setMarginExpansion(idx, leftRatio = leftRatio, rightRatio = rightRatio)
        persistPagesAndSync(idx)
    }

    private fun persistPagesAndSync(activeIdx: Int) {
        val pages = pageManager.getPages()
        _uiState.update { it.copy(pages = pages, activePageIndex = activeIdx.coerceIn(0, (pages.size - 1).coerceAtLeast(0)), renderRevision = it.renderRevision + 1) }
        val docId = _uiState.value.documentId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().clearPages(docId)
            db.dao().upsertPages(
                pages.map { p ->
                    PageEntity(
                        id = p.id,
                        documentId = docId,
                        pageIndex = p.pageIndex,
                        widthPt = p.widthPt,
                        heightPt = p.heightPt,
                        template = p.template.name.lowercase(),
                        marginLeftRatio = p.marginLeftRatio,
                        marginRightRatio = p.marginRightRatio,
                        sourceAssetId = p.sourceAssetId,
                        sourcePageNumber = p.sourcePageNumber,
                    )
                },
            )
        }
    }

    // --- Endless Canvas Scenes ---
    fun saveCurrentViewportAsScene(viewportWidthPx: Float, viewportHeightPx: Float) {
        val docId = _uiState.value.documentId ?: return
        val bounds = _uiState.value.viewport.visibleWorldBounds(viewportWidthPx, viewportHeightPx)
        val scene = sceneNavigator.addScene("Scena ${sceneNavigator.getScenes().size + 1}", bounds)
        _uiState.update { it.copy(scenes = sceneNavigator.getScenes()) }
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().upsertScene(
                SceneEntity(scene.id, docId, scene.name, scene.sortOrder, scene.x, scene.y, scene.width, scene.height),
            )
        }
    }

    fun nextPresentationScene(viewportWidthPx: Float, viewportHeightPx: Float) {
        val next = sceneNavigator.nextScene() ?: return
        val target = sceneNavigator.computeViewportForScene(next, viewportWidthPx, viewportHeightPx)
        _uiState.update { it.copy(viewport = target) }
    }

    private fun syncLayersState() {
        _uiState.update {
            it.copy(
                layers = layerManager.getLayers(),
                activeLayerId = layerManager.getActiveLayer().layerId,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                lastCacheMutation = nextInvalidateAll(),
                renderRevision = it.renderRevision + 1,
            )
        }
        val docId = _uiState.value.documentId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            db.dao().clearLayers(docId)
            db.dao().upsertLayers(
                layerManager.getLayers().map { l ->
                    LayerEntity(
                        l.layerId, docId, l.name, l.kind.name.lowercase(), l.order,
                        l.visible, l.locked, l.opacity, l.blendMode.name.lowercase(),
                        l.alphaLock, l.clippingMask, l.isReferenceLayer,
                    )
                },
            )
        }
        scheduleDebouncedAutoSave()
    }

    private fun saveActiveDocumentThumbnailAsync() {
        val docId = _uiState.value.documentId ?: return
        viewModelScope.launch(Dispatchers.IO) { refreshThumbnailNow(docId) }
    }

    private suspend fun refreshThumbnailNow(docId: String) {
        val st = _uiState.value
        val path = ThumbnailGenerator.generateAndSave(
            context = getApplication(),
            documentId = docId,
            mode = st.mode,
            coverColorHex = st.coverColorHex,
            strokes = loadedStrokes.values.toList(),
        )
        db.dao().updateThumbnail(docId, path, System.currentTimeMillis())
    }

    private fun bumpRenderRevision(cacheMutation: CanvasCacheMutation? = null) {
        _uiState.update {
            it.copy(
                contentBounds = strokeRTree.contentBounds(),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                lastCacheMutation = cacheMutation ?: it.lastCacheMutation,
                renderRevision = it.renderRevision + 1,
            )
        }
    }
}
