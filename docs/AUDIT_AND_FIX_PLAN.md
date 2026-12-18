# Smart Notes & Endless Canvas — Full Codebase Audit & Repair Plan

> **Audit Date:** 2026-12-17
> **Target Device:** Xiaomi Pad 8 Pro + Xiaomi Focus Pen Pro (HyperOS / Android 15+)
> **Scope:** Full audit of `apps/android-tablet`, `apps/companion-web`, `services/sync-backend`, `services/ai-worker`, and `packages/shared-schema`.

---

## 1. Root-Cause Diagnosis of Field-Reported Failures

1. **Why Library / Document Switching Did Not Exist:**
   - `MainActivity.kt` booted directly into a single hardcoded document (`doc_local_default`) with no home screen, no Navigation Rail, no folder hierarchy, no creation modal, no document import launcher, no multi-tab switcher, and no thumbnail generation/persistence.
2. **Why Zoom In / Zoom Out & Pan Did Not Work:**
   - `FocusPenInputController.kt` explicitly deferred multi-touch navigation (`// pan/zoom is handled by viewport gesture detector`), **but `JetpackInkCanvasView.kt` never attached a `ScaleGestureDetector` or multi-touch pan/fling handler!** As a result, `CameraViewport(offsetX=0, offsetY=0, zoom=1)` was permanently frozen.
   - `JetpackInkCanvasView.kt` also passed mismatched matrices (`motionEventToWorldTransform = inverse(worldToScreen)` with identity `strokeToWorldTransform`) to `InProgressStrokesView` without updating the view transform during pan/zoom, and provided no Hand/Pan tool and no `- / 100% / +` zoom controls.
3. **Why Touch Gestures & Palm Rejection Failed:**
   - `FocusPenAndroidBridge.kt` only read `event.actionIndex` on `ACTION_MOVE` and never processed multi-finger pointer centroids, pointer distances, or `MotionEvent.FLAG_CANCELED` palm-rejection signals.
   - Because 2-finger pan/zoom wasn't wired, 2-finger tap Undo and 3-finger tap Redo collided with raw pointer transitions, and users had no Settings option for *1-Finger Pan* vs *Strict Stylus-Only* vs *Finger Draw* testing.
4. **Why Brushes Looked Uniform / Incomplete:**
   - Although `BrushEngine.kt` computed pressure/tilt/barrel-roll stamps, `DryInkRenderView.onDraw()` only sampled **one** midpoint stamp per stroke and drew a flat constant-width `Canvas.drawPath()` — ignoring variable pressure width along the path, calligraphy nib orientation, graphite tilt shading/grain, dashed/dotted strokes, watercolor softness, and partial pixel-level eraser!
   - The toolbar exposed only 6 abbreviated chips with **no** Width/Opacity/Stabilizer/Pressure-Curve sliders, **no** Favorite Brush Presets bar, **no** real Eyedropper loupe, and **no** Dashed/Technical brush.
5. **Why Smart Tools, Document Import, AI UI & GitHub Updater Were Disconnected on Tablet:**
   - Many backend/engine modules (`DocumentOverlayEngine`, `ShapeSnapRecognizer`, `VectorReflowEngine`, `AudioSyncController`, `SemanticLassoClassifier`, `PortalAndSmartTapeManager`, `AiDeepLinkNavigator`, `CrdtSyncAndPairingClient`) existed in `:core-engine` or `services/ai-worker` with passing unit tests, **but were not wired to interactive Compose UI screens/buttons in `apps/android-tablet/app`**!

---

## 2. Feature-by-Feature Audit Matrix

| Feature | Current Status | Exact Files to Fix or Create |
|---|---|---|
| **Library / Workspace Dashboard & Navigation Rail** (All, Recent, Favorites, Notebooks, Sketches, Drawings, Imported Docs, Folders, Trash, Settings) | **Missing** | Create `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ui/library/LibraryScreen.kt`, `CreateDocumentDialog.kt`, `LibraryViewModel.kt`; update `Entities.kt`, `SmartNotesDatabase.kt`, `MainActivity.kt` |
| **Document Organization** (Folders/subfolders, tags, favorites, rename, duplicate, Trash/Restore, instant search, sort, Grid+Thumbnails / List) | **Missing** | Update `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/data/local/Entities.kt`, `SmartNotesDatabase.kt`; create `ThumbnailGenerator.kt`, `LibraryScreen.kt` |
| **Multi-Tab Quick Switcher** (Open Notebooks, Sketches, Drawings & PDFs simultaneously) | **Missing** | Create `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ui/components/DocumentTabBar.kt`; wire into `MainActivity.kt` & `WorkspaceViewModel.kt` |
| **Unified Viewport Engine (Pan, Focal Pinch-Zoom 0.15x–12x, Fling Inertia, Rotation lock, Zoom `- / 100% / +`, Hand Tool)** | **Broken** | Create `apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/spatial/CanvasViewportController.kt`; overhaul `JetpackInkCanvasView.kt`, `WorkspaceViewModel.kt`, `MainActivity.kt` |
| **Strict Touch vs Stylus Separation & Palm Rejection** (1-finger pan/ignore, 2-finger pinch/pan, 2-finger tap Undo, 3-finger tap Redo, `FLAG_CANCELED`) | **Broken** | Fix `FocusPenAndroidBridge.kt`, `JetpackInkCanvasView.kt`, `FocusPenInputController.kt`; add gesture & palm settings in `SettingsSheet.kt` |
| **Notebook Mode Multi-Page UI** (A4/A5/Letter/Custom pages, templates Blank/Lined/Grid/Dotted/Cornell/Music, `+ Add Page`, Thumbnails Sidebar, Margin Expansion `+20%..+60%`) | **Stub** | Fix `JetpackInkCanvasView.kt` (render real pages + templates + margin expansion); create `NotebookSidebar.kt`; wire `NotebookPageManager.kt` in `WorkspaceViewModel.kt` |
| **Endless Canvas Interactive Minimap & Scenes Presentation** | **Stub** | Create `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ui/components/MinimapOverlay.kt`; wire draggable viewport & Scenes CRUD/presentation in `MainActivity.kt` & `WorkspaceViewModel.kt` |
| **7 Distinct Brushes with Real Variable-Width Rendering** (Technical, Calligraphy, Graphite Tilt, Highlighter Multiply, Watercolor, Dashed/Dotted, Whole/Partial Eraser) | **Broken** | Update `SmartCanvasModels.kt`, `BrushEngine.kt`; overhaul stroke renderer in `JetpackInkCanvasView.kt` (per-segment pressure/tilt/barrel-roll/grain/dashed/partial-eraser rendering) |
| **Brush Sliders, Pressure Curves & Favorite Brush Presets Bar** | **Missing** | Add `BrushPresetEntity` in `Entities.kt`; create `BrushSettingsPopover.kt` & `FavoritePresetsBar.kt` |
| **Complete Color Picker + Live Canvas Eyedropper Loupe + Custom Palettes** | **Stub** | Upgrade `ColorPickerPanel` in `WorkspaceOverlays.kt` (Color Wheel, HSB/RGB/HEX input, saved custom palettes) & implement pixel sampling Eyedropper in `JetpackInkCanvasView.kt` |
| **Advanced Layers UI** (Add/Delete/Rename/Duplicate/Reorder/Merge/Lock/Opacity/Blend Modes/Alpha Lock/Clipping Mask/Reference Layer + Bucket Fill) | **Stub** | Upgrade `LayerStackManager.kt`, `LayersPanel` in `WorkspaceOverlays.kt`, and real offscreen bitmap Alpha Lock / Clipping Mask / Reference Bucket Fill in `JetpackInkCanvasView.kt` |
| **Xiaomi Focus Pen Pro Full Hardware Integration** (16,384 pressure, tilt, barrel roll, hover cursor, Gentle Pinch Radial Menu, Barrel Slide, Primary Button toggle, Haptics, HyperOS Game Turbo Diagnostics) | **Partial / Working in Core** | Verify & wire live `MotionEvent` + `KeyEvent` + `AXIS_VSCROLL` + full Settings gesture mapper in `FocusPenAndroidBridge.kt` & `HyperOsDiagnosticPanel` |
| **Ruler & Protractor (2-finger rotate/move, magnetic snap, live mm/px readout)** | **Stub** | Wire interactive 2-finger ruler manipulation & HUD readout in `JetpackInkCanvasView.kt` & `RulerAndProtractor.kt` |
| **Dynamic Non-Exportable Grids** (Dots, Squares, Isometric 30°, 1/2/3-pt Perspective with density & opacity sliders) | **Partial** | Wire Grid Config Popover (type, spacing, opacity, movable vanishing points) in `WorkspaceOverlays.kt` |
| **Shape Snap (Hold-at-end + Haptics) & Scribble-to-Erase** | **Stub (not wired to canvas)** | Wire `ShapeSnapRecognizer.kt` hold timer & scribble check directly inside `JetpackInkCanvasView.kt` + `WorkspaceViewModel.kt` |
| **Semantic Lasso (Circle selection, Move/Scale/Rotate/Recolor/Duplicate/Delete + Contextual AI/Math/Diagram Menu)** | **Stub (not wired to UI)** | Create `LassoSelectionController.kt` & `SemanticLassoOverlay.kt`; wire into `JetpackInkCanvasView.kt` & `MainActivity.kt` |
| **Math Notes Live Evaluator + Interactive 2D Plot Widget** | **Working in Backend / Missing in Tablet UI** | Connect `WorkspaceViewModel.kt` -> `sync-backend`/`ai-worker` `/api/v1/math/evaluate` + local fallback evaluator + Compose `MathPlotCard.kt` |
| **Diagram-to-Clean (Magnetic Vector Nodes + SVG/Mermaid Export)** | **Working in Backend / Missing in Tablet UI** | Wire Semantic Lasso `diagram_to_clean` action -> `DiagramCanvasOverlay.kt` + SVG/Mermaid share/export |
| **Vector Reflow, Smart Script & Handwriting Search** | **Working in Core / Missing in Tablet UI** | Wire `VectorReflowEngine.kt` to Lasso/Search bar in `MainActivity.kt` & `LibraryScreen.kt` |
| **Audio Sync (Record per doc, stroke timestamp jump, playback bar & chapters)** | **Stub (not wired to UI)** | Create `AudioRecorderPlayer.kt` (`MediaRecorder`/`MediaPlayer`) & `AudioSyncBar.kt` wired to `AudioSyncController.kt` |
| **Portals & Smart Tape (Study Mode)** | **Working in Core / Missing in Tablet UI** | Wire `PortalAndSmartTapeManager.kt` rendering & tap-to-reveal in `JetpackInkCanvasView.kt` |
| **Document Import (PDF, DOCX, ODT, Scans), Page Explode, Live Excerpts, Dual PDF Export** | **Working in Backend / Missing in Tablet UI** | Wire Android SAF document picker, `AndroidPdfiumRenderer`, normalized overlay, Page Explode, Live Excerpts, and Dual PDF Export in `WorkspaceViewModel.kt` |
| **AI Explain (`intuitive`/`step_by_step`/`audit_fix`) + Pin to `AI Notes` Layer & AI Summarize + Spatial Deep-Links + Diff-Summary** | **Working in Backend / Missing in Tablet UI** | Create `AiAssistantSheet.kt` & `PinnedAiNotesOverlay.kt` wired to `/api/v1/ai/explain`, `/api/v1/ai/summarize`, and `AiDeepLinkNavigator.kt` |
| **Cloud Sync CRDT (Yjs), Companion Dock, Instant Camera Drop & Live Mirror** | **Working in Backend & Web / Partial in Android** | Wire `CrdtSyncAndPairingClient.kt` to live Pairing QR/Code dialog, Sync Status indicator, and auto-chrome-hide in `MainActivity.kt` |
| **GitHub Releases Auto-Updater (`github` vs `play` productFlavors) & Release Workflow** | **Missing** | Create `GitHubUpdater.kt`, `file_paths.xml`, `.github/workflows/release-apk.yml`; add `github`/`play` flavors in `app/build.gradle.kts` |
| **UI Polish & i18n (Dark `#0D0E12` + Light toggle, Magnetic Dockable Toolbars, Focus Mode, RO default + EN)** | **Partial** | Upgrade `MainActivity.kt`, `strings.xml`, `values-ro/strings.xml`, `SettingsSheet.kt` |

---

## 3. Phased Execution Plan

- **Repair Phase 1 (Library, Dashboard, Persistence & Multi-Tab):** Upgrade Room DB (v2 with folders, tags, favorites, trash, cover colors, thumbnails, presets), build full Library Dashboard + Navigation Rail + Create/Import Modal + Auto-Thumbnail generator + Multi-Tab editor bar.
- **Repair Phase 2 (Critical Canvas Fix: Viewport Pan/Zoom, Gestures, Palm Rejection, Notebook Pages & Interactive Minimap):** Implement `CanvasViewportController`, fix 2-finger focal pinch-zoom + pan + fling inertia + 1-finger pan/palm-rejection + 2-finger Undo / 3-finger Redo + Hand tool + Zoom `- / 100% / +`, sync 100% screen↔world wet & dry ink transforms, render Notebook pages/templates/Margin Expansion, and build interactive Endless Canvas Minimap & Scenes. *(Build APK + Verify before Phase 3!)*
- **Repair Phase 3 (Complete 7-Brush Engine, Color Picker/Eyedropper, Advanced Layers & Focus Pen Pro Settings/Diagnostics)**
- **Repair Phase 4 (Smart Canvas Tools: Ruler/Protractor, Dynamic Grids, Shape Snap, Scribble-to-Erase, Semantic Lasso, Math Notes + 2D Plot, Diagram-to-Clean, Audio Sync, Portals, Smart Tape)**
- **Repair Phase 5 (PDF/DOCX/Scan Import, Native Rendering, Page Explode, Live Excerpts & Dual Export)**
- **Repair Phase 6 (AI Explain + Pin to `AI Notes` Layer & AI Summarize + Spatial Deep-Links UI)**
- **Repair Phase 7 (Live Cloud Sync/Pairing UI, GitHub Releases Auto-Updater + `github`/`play` Flavors + `.github/workflows/release-apk.yml` + Final Polish)**
