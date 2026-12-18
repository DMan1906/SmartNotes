# Root-Cause Audit — 5 Field-Tested Issues on Xiaomi Pad 8 Pro + Focus Pen Pro

## Issue 1 — Freeze / ANR on Zoom-Out on Endless Canvas
- **Primary Root Cause (`DynamicGridEngine.kt:48-112` + `JetpackInkCanvasView.kt:1158-1165`):**
  - `DynamicGridEngine.generateGeometry(visibleWorld, gridConfig)` iterated over `visibleBounds` with a fixed `step = config.spacingWorld` (`48f`) and **ZERO LOD scaling**.
  - On Xiaomi Pad 8 Pro (`2880×1800`), zooming out to `0.15x` makes `visibleWorld = 19,200 × 12,000` world units → `400 × 250 = 100,000` `GridDot` object allocations in `ArrayList<GridDot>()` **AND** `100,000` individual `canvas.drawCircle(...)` calls inside `UnifiedCanvasRenderView.drawEndlessGrid()` (`JetpackInkCanvasView.kt:1165`) **every single frame at 120Hz**!
- **Secondary Root Causes in `JetpackInkCanvasView.kt`:**
  - `JetpackInkCanvasView.kt:958-1035`: Multiple `Paint(...)`, `DashPathEffect(...)`, `BlurMaskFilter(...)`, `RectF(...)`, and `Path()` objects were allocated **inside `onDraw()`** on every frame.
  - `JetpackInkCanvasView.kt:1196`: `DashPathEffect` used unscaled world dash intervals at low zoom (`< 0.3x`), forcing Skia to tesselate massive numbers of dash segments.
  - `JetpackInkCanvasView.kt:1232`: Every committed monoline stroke rebuilt a brand-new `Path()` object inside `onDraw()` on every zoom/pan frame instead of caching `Path` per `strokeId`.
  - `CanvasViewportController.kt:31`: Minimum zoom clamp was `0.15f` without `NaN`/non-finite guard and without O(1) `log2` LOD spacing calculation.
- **Fix:**
  - Strict `safeScale = scale.coerceIn(0.08f, 12.0f)` with `isFinite()` guard + analytic O(1) `log2` LOD step calculation in `DynamicGridEngine.computeLodStep(...)`.
  - GPU **AGSL `RuntimeShader`** (`EndlessGridShader.kt`, compiled ONCE and cached outside `onDraw`) drawing `DOTS`, `SQUARES`, `MILLIMETER`, `ISOMETRIC_30`, and `RULED` in a **single `canvas.drawRect(...)`** draw call (with LOD-capped Canvas fallback on Android < 13, also strictly O(1) bounded).
  - Pre-allocated `Paint`/`RectF` fields, cached `Path` per `strokeId` (LRU/Map), disabled/scaled `DashPathEffect` when `safeScale < 0.3f`, and a live **Performance HUD (FPS / Frame ms / Draw Calls)** toggle in Settings.

---

## Issue 2 — Inserted Math Notes Result Cannot Be Moved, Resized, or Deleted
- **Root Cause (`JetpackInkCanvasView.kt:958-965` & `Entities.kt:197-212`):**
  - `CanvasTextLabelEntity` was drawn passively via `canvas.drawText(lbl.text, lbl.worldX, lbl.worldY, labelPaint)` with no `scale`, `rotation`, `width/height` bounds, no `pageIndex`, no `sourceEquationId`, **no tap/drag hit-testing**, **no transform bounding box / corner resize handles**, **no Lasso inclusion**, and **no Eraser hit-testing**.
- **Fix:**
  - Upgrade `CanvasTextLabelEntity` (DB v4) to a first-class interactive `MathResultObject` (`id`, `documentId`, `pageIndex`, `layerId`, `text`, `worldX`, `worldY`, `width`, `height`, `fontSize`, `scale`, `rotation`, `colorHex`, `sourceEquationId`).
  - Add exact `viewport.screenToWorld(x, y)` hit-testing in `JetpackInkCanvasView`: tap selects it and draws a transform Bounding Box with drag-to-move, 4 corner resize handles (scaling `fontSize`/`scale` crisply), top rotation handle (snapping to `0°`), and a floating action bar `[A-] [A+] [Editează] [Culoare] [Duplică] [🗑]`.
  - Include `MathResultObject` in **Semantic Lasso** selection (move/recolor/delete together) and **Eraser** deletion (with full Undo/Redo).

---

## Issue 3 — Shape Snap Squares, Rectangles, and Triangles Have Rounded Corners
- **Root Cause (`SmartCanvasModels.kt:117-128` + `JetpackInkCanvasView.kt:901, 1236`):**
  - `VectorStroke` had **no `shapeType` field**, so once a snapped Rectangle/Square/Triangle was committed on `ACTION_UP`, `UnifiedCanvasRenderView.drawVariableStroke()` treated it as a normal freehand stroke!
  - `JetpackInkCanvasView.kt:901` hardcoded `strokePaint.strokeJoin = Paint.Join.ROUND` and `strokeCap = Paint.Cap.ROUND`, AND `JetpackInkCanvasView.kt:1236` passed the polygon vertices through quadratic Bézier `quadTo(...)` smoothing — literally rounding off every single corner!
  - `ShapeSnapClassifier.kt` also did not snap near-squares (`|w - h| / max(w, h) < 0.12`) to a perfect `SQUARE`.
- **Fix:**
  - Add `ShapeType` (`FREEHAND`, `LINE`, `ARROW`, `CIRCLE`, `ELLIPSE`, `TRIANGLE`, `RECTANGLE`, `SQUARE`, `POLYGON`, `ARC`) directly to `VectorStroke` and Room `StrokeEntity`.
  - Add perfect `SQUARE` snap (`< 12%` aspect diff) and exact `90°` orthogonal corners for `RECTANGLE`/`SQUARE` + exact 3 extreme vertices for `TRIANGLE`.
  - Bypass all freehand smoothing (`stabilizeStroke` / `quadTo`) for polygons and render `TRIANGLE`/`RECTANGLE`/`SQUARE`/`POLYGON` strictly via `moveTo(v0) -> lineTo(v1) -> ... -> close()` with dedicated `polygonPaint` (`strokeJoin = Paint.Join.MITER`, `strokeMiter = 10f`, `strokeCap = Paint.Cap.SQUARE`, `pathEffect = null`).

---

## Issue 4 — Accidental Deletion When Shading / Coloring (Scribble-to-Erase False Positive)
- **Root Cause (`JetpackInkCanvasView.kt:778-796`):**
  - `ShapeSnapRecognizer.isScribbleToErase(finalPoints)` ran **unconditionally** on every mode (`NOTEBOOK`, `SKETCH`, `DRAWING`) and every brush (`GRAPHITE_PENCIL`, `CHARCOAL`, `WATERCOLOR`, `HIGHLIGHTER`, `AIRBRUSH`, etc.), with **no duration cap**, **no height cap**, and **no Settings toggle**. Any back-and-forth shading or coloring triggered instant deletion!
- **Fix:**
  - Completely disable `Scribble-to-Erase` in `SKETCH` and `DRAWING` modes (never executes there!).
  - Restrict strictly to `NOTEBOOK` mode AND only on writing pens (`FOUNTAIN_PEN`, `BALLPOINT_PEN`, `TECHNICAL_PEN`) — never on Highlighter/Pencil/Marker/Watercolor/Airbrush.
  - Add Settings switch **„Ștergere prin mâzgălire (Scribble-to-Erase)”** set to **`OFF` (`false`) by default**.
  - Tighten heuristic: requires `>= 4` horizontal direction reversals within `< 600ms`, total scribble height `< 45dp`, and deletes ONLY strokes overlapping `> 50%` of the scribble's bounding box.

---

## Issue 5 — Brush Physics (Pressure + Tilt + Barrel Roll), Tools & Xiaomi Focus Pen Pro Gestures
- **Root Cause (`JetpackInkCanvasView.kt:1200-1255` + `MainActivity.kt`):**
  - `drawVariableStroke()` treated `BALLPOINT_PEN`, `FINELINER`, `ALCOHOL_MARKER`, `HIGHLIGHTER` as flat monoline paths ignoring `AXIS_ORIENTATION` chisel angle; `GRAPHITE_PENCIL` / `CHARCOAL` did not render paper grain or `3.5x–5x` tilt-shading spread when `tilt > 0.30 rad`; `INKING_GPEN` lacked velocity/pressure taper; `SMUDGE_BLEND` and `FLOOD_FILL` had no dedicated visual behavior.
  - `MainActivity` did NOT intercept `dispatchKeyEvent` or `onGenericMotionEvent` at the Activity level, so Xiaomi Pad 8 Pro HyperOS vendor keycodes and barrel swipes were dropped whenever Compose UI held focus — and there was no **Gesture Recorder („Detectează gest”)** to learn vendor-specific HyperOS keycodes/axes dynamically!
- **Fix:**
  - Upgrade `BrushEngine.kt` & `JetpackInkCanvasView.kt` with real per-brush physics: Fountain Pen (pressure + barrel-roll oriented nib), Technical Pen (monoline), Graphite (`2H/HB/2B/6B`) & Charcoal (real grain stipple + `3.5x–5x` tilt shading for `tilt > 0.30 rad`), Highlighter/Alcohol Marker (chisel orientation + `Multiply` blend), Watercolor & Airbrush (pressure-modulated soft radial blur), Inking G-Pen (elastic pressure+speed taper), Smudge/Blend (samples & smears underlying stroke pigment), and Whole/Partial Eraser + per-brush Pressure/Tilt sensitivity slider.
  - Build `FocusPenGestureManager.kt` hooked into `MainActivity.dispatchKeyEvent` + `onGenericMotionEvent` + `JetpackInkCanvasView.onTouchEvent`, with transient 1s **HUD Pill** (`Grosime: 6.5 px`), configurable gesture actions, and interactive **„Învață Gestul (Gesture Recorder)”** in Settings persisted to `SharedPreferences`!
