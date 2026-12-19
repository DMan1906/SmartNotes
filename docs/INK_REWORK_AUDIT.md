# CORE INK ENGINE REWORK — DIAGNOSTIC AUDIT (`docs/INK_REWORK_AUDIT.md`)

**Target Device:** Xiaomi Pad 8 Pro (120Hz, Focus Pen Pro)  
**Reference Architecture:** Procreate, GoodNotes, Concepts, Apple PencilKit  
**Preserved Invariants:** GPU AGSL zoom-out endless grid, Backspace/keyboard isolation, WindowInsets edge-to-edge, Notebook page clipping, Math/AI clamping & anti-false-positive, Shape Snap sharp miter corners.

---

## 1. Radieră Parțială (`PRECISION`) + Whole-Stroke Eraser

### Diagnostic & Root Cause
- **Wrong default mode:** `WorkspaceToolProfile.kt` configures `BrushTool.ERASER_STROKE` (whole-stroke) in `defaultDockSlots` and `radialSlots` across `NOTEBOOK`, `SKETCH (Engineering)`, and `DRAWING` instead of `BrushTool.ERASER_PARTIAL`.
- **Broken point-filtering instead of geometric splitting:** In `WorkspaceViewModel.kt` (`onStrokeCommitted`, lines 2718–2745), `ERASER_PARTIAL` filters out points inside the radius and keeps both disconnected halves inside a single `VectorStroke` (creating an unwanted straight bridge across the erased gap), never computes circle-segment intersections, never splits into independent sub-strokes, never densifies closed geometric shapes (`RECTANGLE`, `SQUARE`, `TRIANGLE`, `CIRCLE`, `ELLIPSE`, `POLYGON`), never persists trimmed strokes to Room DB, and cannot Undo partial trims.
- **No raster tile erase / no eraser ring cursor:** `JetpackInkCanvasView.kt` renders active eraser strokes using `VECTOR_RIBBON` (visible pink stroke) instead of an adaptive outline circle cursor, and `DRAWING` mode has no `DstOut`/`CLEAR` tile erase support.

### Exact Files Affected
- **New:** `apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/brush/StrokeSplitter.kt`
- **Modified:** `apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/profile/WorkspaceToolProfile.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ui/WorkspaceViewModel.kt` (live erase session + atomic `UndoableOp.EraseCommand` + Room persistence)
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/JetpackInkCanvasView.kt` (adaptive eraser ring cursor + live erase callbacks)
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ui/components/XiaomiCanvasPopovers.kt` (`Precizie` / `Stroke` / `Kneaded` mode selector)
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/MainActivity.kt`

---

## 2. Eliminare Totală Interferențe Touchscreen & Puncte Fantomă (4-Layer Filter)

### Diagnostic & Root Cause
- **No Stylus Proximity Lockout:** Neither `JetpackInkCanvasView.kt` nor `FocusPenInputController.kt` tracks `lastStylusActivityMs` from `ACTION_HOVER_ENTER`/`ACTION_HOVER_MOVE` or `TOOL_TYPE_STYLUS` touches, allowing palm/finger touches to initiate stray dots immediately after lifting or hovering the pen.
- **No Speculative Touch Buffer:** `onDrawStart` in `JetpackInkCanvasView.kt` immediately appends a sample and shows wet ink at `ACTION_DOWN` before verifying `totalDistance >= 3.dp` or `45ms` without a 2nd finger / large palm contact (`touchMajor > 35.dp`).
- **No Micro-Tap Digitizer Noise Filter:** 1-point ghost contacts (`duration < 12ms`, `pressure <= 0.005f`) are committed as isolated stray white dots on the canvas.
- **Incomplete `FLAG_CANCELED` propagation:** `ACTION_UP` / `ACTION_POINTER_UP` / `ACTION_CANCEL` with `MotionEvent.FLAG_CANCELED` must always cancel & discard active or buffered strokes across both stylus and finger paths.

### Exact Files Affected
- **New:** `apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/stylus/InputRejectionFilter.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/JetpackInkCanvasView.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/FocusPenAndroidBridge.kt`

---

## 3. Auto-Intersecție & Tăiere Highlighter / Ribbon Brushes

### Diagnostic & Root Cause
- **Naive single-contour left+right polygon:** `ProStrokeRenderer.kt` (`buildRibbonPathInto`, lines 848–874) builds one closed contour by tracing `edges[i].left` forward and `edges[i].right` backward. On tight curves, hairpin reversals, or self-overlapping loops, left/right edges cross ("bowtie" inversion) and contour self-intersection carves transparent holes.
- **Missing per-stroke alpha isolation:** `drawVectorRibbon` draws semi-transparent strokes (`HIGHLIGHTER`, `ALCOHOL_MARKER`, `ALCOHOL_BRUSH_MARKER`, and any brush with `opacity < 1.0`) directly onto the canvas without `canvas.saveLayerAlpha` / `saveLayer`, causing dark seam buildup at overlapping segments or holes on self-crossing.

### Exact Files Affected
- **New:** `apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/brush/ConvexStrokeGeometry.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/ProStrokeRenderer.kt` (eliminate `buildRibbonPathInto` & any `EvenOdd`; render strictly convex capsules / chisel convex hulls inside `saveLayerAlpha` / `saveLayer` with inner `alpha = 1.0f`, `BlendMode.SRC_OVER`, `Path.FillType.WINDING`)

---

## 4. Rework Arhitectural Brush Engine: Zero Linii Întrerupte & Zero Lag

### Diagnostic & Root Cause
- **Broken lines on fast sweeps:** `ProStrokeRenderer.kt` (`stampAlongStroke`, lines 764–824) enforces an artificial `maxStamps = 900` cap (`minStep = totalLen / 900`), causing wide gaps on long fast strokes; `drawGrainTexture` skips points (`step = 2`) when `size > 380`; wet ink resamples from scratch every `ACTION_MOVE` instead of maintaining a continuous `residualDistance` accumulator.
- **O(N) lag on dense drawings:** `UnifiedCanvasRenderView.onDraw` re-renders every stroke returned by `SpatialRTree.query(visibleWorld)` from scratch on every 120Hz frame, and allocates intermediate collections (`filter`, `groupBy`, `sortedBy`, `RectF`, `arrayOf`) inside `onDraw`.

### Exact Files Affected
- **New:** `apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/brush/ContinuousArcResampler.kt`
- **New:** `apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/spatial/TileGridMath.kt`
- **New:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/TiledCanvasCache.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/ProStrokeRenderer.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/JetpackInkCanvasView.kt`

---

## 5. Fix Lasso Tool: Mutare (Drag), Redimensionare (8 Mânere) & Rotire

### Diagnostic & Root Cause
- **No selection state machine or transform handles:** In `JetpackInkCanvasView.kt` (line 1180), Lasso only checks `BoundingBox.intersects` (not polygon >40% containment) and immediately resets to drawing a new Lasso loop on the next touch — making drag-move, corner/edge resize, and rotation impossible.
- **No live 120Hz preview or atomic transform commit:** `WorkspaceViewModel.kt` lacks `TransformSelectionCommand`, `commitLassoTransform`, and `Flip H/V`; `duplicateSelectedStrokes` lacks Notebook page clamping and atomic batch Undo.

### Exact Files Affected
- **New:** `apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/smart/LassoSelectionController.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/JetpackInkCanvasView.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ui/WorkspaceViewModel.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ui/components/SmartToolsPanels.kt`
- **Modified:** `apps/android-tablet/app/src/main/java/com/smartnotes/tablet/MainActivity.kt`

---

## Verification Plan
- Unit tests in `apps/android-tablet/core-engine/src/test/kotlin/com/smartnotes/engine/InkEngineReworkTest.kt` covering all 5 acceptance criteria (geometric stroke splitting on lines & closed shapes, 4-layer touch rejection + proximity lockout + speculative anti-dot buffer + micro-tap filter, convex capsule & chisel hull geometry with zero self-intersection, continuous arc resampler with persistent `residualDistance` + tile grid math, and full Lasso state machine + hit-testing priority + move/scale/rotate/flip baking).
- Build & test verification: `gradle -p apps/android-tablet :core-engine:test :app:testDebugUnitTest :app:assembleDebug` (and `./gradlew` wrapper check).
