# Surgical Performance & Lasso Audit (`docs/PERF_AND_LASSO_AUDIT.md`)

Audit tehnic pe codul existent pentru cele 3 blocaje confirmate pe Xiaomi Pad 8 Pro.

---

## 1. Lag la desenare (O(N²) pe trăsătura activă + churn Room Flow)

### Fișiere & linii exacte identificate
1. **`apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/JetpackInkCanvasView.kt:1695-1706` (`updateLiveWetInkOverlay`) & `2693-2709` (`drawLiveWetInk`):**
   - La **fiecare** `ACTION_MOVE` (120–240Hz), `updateLiveWetInkOverlay()` copiază întreaga listă `wetResampler.getPointsWithLiveTail()` (crește liniar la mii de puncte!) în `renderView.activeWetPoints`.
   - În `onDraw()` (`L2284`, `L2345`, `L2693-2709`), `drawLiveWetInk()` apelează `proRenderer.renderStroke(strokeId = null, points = activeWetPoints, ...)`, care **re-desenează de la index `0` până la `activeWetPoints.lastIndex` toate stamp-urile / capsulele** și deschide un `saveLayer` nou pe fiecare frame! O trăsătură de 5–10 secunde cu Acuarelă/Creion/Highlighter ajunge la cost **O(N²)** total și depășește bugetul de 8ms/frame.
2. **`apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/TiledCanvasCache.kt:135` (`commitStrokeIncremental`):**
   - Pentru tile-urile anterior goale (`emptyTileKeys.remove(key)`), `commitStrokeIncremental()` ieșea cu `continue` fără să aloce și să deseneze tile-ul incremental, forțând o re-rasterizare completă a tile-ului în următorul `onDraw`.
3. **`apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ui/WorkspaceViewModel.kt:3817` (`onStrokeCommitted`):**
   - După fiecare `ACTION_UP`, `refreshThumbnailNow(docId)` randa din nou TOATE trăsăturile documentului pentru thumbnail și scria în tabela `documents`, declanșând emisia `observeActiveDocuments().collect` (`L717`) → recompoziție completă Compose + `AndroidView.update` (`MainActivity.kt:484-515`) pe fiecare linie desenată! (`scheduleDebouncedAutoSave()` deja actualizează thumbnail-ul debounced.)

### Soluție chirurgicală (O(1) Wet Bitmap + Dry Commit)
- Adaugă un buffer persistent `activeStrokeBitmap` + `activeStrokeCanvas` în `UnifiedCanvasRenderView` (alocat strict în `onSizeChanged`, șters cu `PorterDuff.Mode.CLEAR` la `ACTION_DOWN`/`ACTION_UP`) + index incremental `lastDrawnDabIndex: Int = 0`.
- Pe `ACTION_MOVE`, `ContinuousArcResampler` emite doar punctele noi (`onMove`), iar `ProStrokeRenderer.renderIncrementalWetDabs(...)` desenează în `activeStrokeCanvas` **EXCLUSIV segmentele noi** (`lastDrawnDabIndex until totalDabs`) cu **`alpha = 1.0f`** (`SRC_OVER`, păstrând 100% uniformitatea anti-găuri/anti-pete la Highlighter și Acuarelă).
- În `onDraw`: 1 `drawBitmap` per tile vizibil din `TiledCanvasCache` + 1 singur `drawBitmap(activeStrokeBitmap, 0f, 0f, wetCompositePaint)` cu `alpha = (effectiveOpacity * 255)` și blend mode-ul adaptiv al brush-ului!
- Pe `ACTION_UP`: `TiledCanvasCache.commitStrokeIncremental` alocă/desenează **DOAR trăsătura nouă** pe cele 1–4 tile-uri intersectate, elimină apelul redundant `refreshThumbnailNow(docId)` din `onStrokeCommitted`, și păstrează salvarea DB exclusiv asincronă pe `Dispatchers.IO`.

---

## 2. Lag extrem la Radiera de Precizie (Precision Eraser)

### Fișiere & linii exacte identificate
1. **`apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/JetpackInkCanvasView.kt:1294-1375` (`onDrawMove` → `performLiveEraseStep`):**
   - Pe fiecare `ACTION_MOVE`, drag-ul era subdivizat în până la 32 de sub-pași, fiecare apelând sincron pe Main Thread `onEraseStep()` → `WorkspaceViewModel.applyLiveEraseStep()` (`WorkspaceViewModel.kt:3533-3644`).
2. **`apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ui/WorkspaceViewModel.kt:3554-3595` & `JetpackInkCanvasView.kt:1370-1373`:**
   - În timpul drag-ului, `StrokeSplitter.splitStrokeByCircle()` rula de zeci de ori per frame pe Main Thread, mutând `strokeRTree`/`loadedStrokes`, iar linia `1372` apela **`renderView.invalidateTileBounds(dirtyBounds)` LA FIECARE `ACTION_MOVE`**!
   - Asta forța `TiledCanvasCache` să re-rasterizeze complet toate tile-urile 512×512 (re-desenând 20+ trăsături suprapuse) la 120Hz → freeze imediat.
3. **`apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/brush/StrokeSplitter.kt:235-256` (`splitPolylineByCircle`):**
   - Itera prin toate segmentele trăsăturii fără culling rapid pe bounding box per segment față de cerc.

### Soluție chirurgicală (Two-Phase Erasing — 120Hz garantat)
- **Faza 1 (`ACTION_MOVE`, < 0.3ms):** Zero `StrokeSplitter`, zero alocări de liste de stroke-uri, zero mutații `strokeRTree`, zero `invalidateTileBounds`, zero DB! Colectează traseul în `activeEraserPoints` (coordonate world) și șterge live direct pe tile-urile atinse din `TiledCanvasCache` printr-un singur segment `PorterDuff.Mode.CLEAR` (`eraseRasterSegment(prev -> curr, radius)`). Utilizatorul vede instant la 120 FPS exact ce dispare.
- **Faza 2 (`ACTION_UP`, commit exact asincron):** Calculează `eraserBbox`, pre-filtrează strict din `strokeRTree` doar trăsăturile care intersectează `eraserBbox`, rulează `StrokeSplitter.splitStrokeByEraserPath` (optimizat cu culling bbox per segment) pe `Dispatchers.Default`, apoi aplică o singură actualizare atomică (`strokeRTree` + `loadedStrokes` + `UndoableOp.EraseCommand` + `Dispatchers.IO` Room DB) și invalidează **EXCLUSIV** tile-urile care intersectează `eraserBbox`.
- Același pipeline rapid + pre-filtrare `bbox` se aplică și pentru `ERASER_STROKE` (`WHOLE_STROKE`).

---

## 3. Lasso Tool: Mutarea și Scalarea nu se aplică / sar înapoi la `ACTION_UP`

### Fișiere & linii exacte identificate
1. **`apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/ProStrokeRenderer.kt:57-60` & `WorkspaceViewModel.kt:2510-2632` (`commitLassoTransform`) & `WorkspaceViewModel.kt:3952-3990` (`undo`/`redo`):**
   - **Cauza principală a revenirii la poziția veche:** `LassoSelectionController.bakeStroke()` păstrează același `strokeId`, iar `WorkspaceViewModel.commitLassoTransform()` actualiza `loadedStrokes` + `strokeRTree` și trimitea `CanvasCacheMutation.InvalidateRegion(dirtyBounds)` — **DAR NU APELA NICIODATĂ `proRenderer.invalidateStroke(strokeId)`**!
   - Când `TiledCanvasCache.rasterizeTile()` re-randa tile-urile invalidate, `ProStrokeRenderer` găsea în `cachedStrokePaths`, `cachedResampledStrokes`, `cachedCapsules` și `cachedChisels` **geometria VECHE (pre-transformare)** pentru acel `strokeId` și desena trăsătura la vechile coordonate și vechea grosime!
2. **`apps/android-tablet/app/src/main/java/com/smartnotes/tablet/ink/JetpackInkCanvasView.kt:628-649` (`handleLassoTransformEvent` `ACTION_UP`):**
   - `onCanvasDrawTouchEnd()` (`L641`) era apelat ÎNAINTE de `onLassoTransformCommitted()` (`L644`) și înainte de invalidarea cache-ului local din `renderView`, creând o fereastră în care Compose putea re-emite `syncLassoSelectionFromState()` cu vechile date sau produce flash înapoi de 1 frame.
3. **`apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/smart/LassoSelectionController.kt:130` & `JetpackInkCanvasView.kt:523-544`:**
   - Raza de hit-test pe mânere era `24.dp` (mărim la `28.dp` conform cerinței, atât pentru deget cât și pentru stylus, cu blocare strictă a pan-ului și a unei noi bucle Lasso când drag-ul pornește pe un mâner sau în interiorul selecției).
4. **`apps/android-tablet/core-engine/src/main/kotlin/com/smartnotes/engine/smart/LassoSelectionController.kt:60-61, 495`:**
   - Formula de scalare grosime să folosească media aritmetică `((abs(scaleX) + abs(scaleY)) * 0.5f).coerceIn(0.15f, 10f)` și limita `(0.5f..300f)` conform specificației exacte.

### Soluție chirurgicală
- Adaugă `invalidatedStrokeIds: Set<String> = emptySet()` în `CanvasCacheMutation.InvalidateRegion` și apelează obligatoriu `proRenderer.invalidateStroke(id)` pentru fiecare `id` transformat (atât la `commitLassoTransform`, cât și la `undo`/`redo`, `Liquify` și `Erase`)!
- În `JetpackInkCanvasView.handleLassoTransformEvent(ACTION_UP)`: apelează `renderView.invalidateStrokeGeometry(sIds)` + `onLassoTransformCommitted(...)` + invalidare sincronă `oldBounds ∪ newBounds` **ÎNAINTE** de a reseta `lassoLiveTransform` / `lassoExcludedStrokeIds` și de a apela `onCanvasDrawTouchEnd()`, eliminând orice flash vizual sau race cu Compose `AndroidView.update`!
- Crește `handleHitRadiusDp = 28f` și garantează prioritizarea strictă `Mânere > Rotire > Interior > Exterior` atât cu degetul, cât și cu Focus Pen Pro.
- Adaugă suita dedicată de teste unitare `LassoTransformTest` (Move + Scale + bbox + thickness + persistență + Undo exact) + teste pentru Two-Phase Eraser și Incremental Resampler.
