# Audit Cauze Rădăcină — 5 Probleme Testate pe Xiaomi Pad 8 Pro + Xiaomi Focus Pen Pro

**Data:** 2026-12-18  
**Țintă:** `apps/android-tablet` (`core-engine` + `app`)

---

## 1. Math Notes — Detecție Auto `=` & Plasare în Afara Paginii (Auto & Lasso)

### Cauze exacte identificate în cod:
1. **`EqualsSignDetector` prea rigid (`core-engine/.../math/OfflineMathEvaluator.kt`, liniile 557–638):**
   - Impunea `|angleDeg| < 18°`, `lenRatio in 0.55..1.80`, `xOverlap > 0.60`, `straightness >= 0.85` și `yGap <= avgW * 0.95`. În scrisul de mână rapid cu Focus Pen Pro, semnul `=` depășește frecvent `18°` sau raportul `0.55..1.80`.
   - În plus, **nu exista niciun fallback OCR** în `WorkspaceViewModel.scheduleEqualsAutoDetect()` (linia 1903): dacă `EqualsSignDetector.detectFromRecentStrokes()` returna `null` (ex. `=` scris rapid sau dintr-o singură trăsătură), ML Kit Digital Ink nu era apelat deloc pentru a verifica dacă rândul se termină cu `=`.
   - `bandHalfH` era calculat doar din înălțimea semnului `=`, nu adaptiv la înălțimea medie a trăsăturilor de pe rând, rupând uneori fracțiile/cifrele înalte de pe același rând.
   - Lipsea un indicator vizual discret pe canvas/UI când `mathRecognizer.modelState == InkModelDownloadState.DOWNLOADING`.
2. **Lipsa clamping-ului în pagină la inserare (`WorkspaceViewModel.kt`, liniile 1826–1889 și `openDocument`, linia 716):**
   - `insertMathResultOnCanvas()` plasa `CanvasTextLabelEntity` direct la `(worldX, worldY)` (sau `sug.worldAnchorX`), fără nicio verificare față de `NotebookPageLayout.pageBounds(...)`. Dacă ecuația era scrisă lângă marginea dreaptă a paginii A4 (Auto sau Lasso), rezultatul ajungea în afara paginii și devenea tăiat/invizibil din cauza `canvas.clipRect(pageBounds)`.
   - `calculateSelectedLassoStrokes()` nu memora bounding box-ul ecuației selectate cu Lasso, deci nu putea plasa inteligent rezultatul la dreapta / dedesubt / deasupra ecuației.
   - `openDocument()` încărca direct `storedLabels` și `storedAiCards` fără un pass de recuperare (*auto-rescue*) pentru obiectele deja salvate în afara `pageBounds`.

---

## 2. Brush-uri Translucide pe Bază de Apă (Prea Întunecate pe Dark Mode `#0D0E12`)

### Cauze exacte identificate în cod:
1. **`BlendMode.MULTIPLY` forțat pe fundal dark (`app/.../ink/ProStrokeRenderer.kt`, liniile 192–234 și 382–419):**
   - `drawWetPigment()` seta necondiționat `stampPaint.xfermode = multiplyXfer` când `layerBlendMode == NORMAL`.
   - `drawVectorRibbon()` seta necondiționat `ribbonFillPaint.xfermode = multiplyXfer` pentru `HIGHLIGHTER`, `ALCOHOL_MARKER` și `ALCOHOL_BRUSH_MARKER`.
   - Pe fundalul dark `#0D0E12` (`RGB = 13, 14, 18`), `dst * src` prăbușește orice culoare vibrantă (turcoaz `#2DD4BF`, galben `#FBBF24`, albastru `#38BDF8`) la valori aproape negre (`< 15/255`)!
   - `isDarkCanvas` nici măcar nu era transmis ca parametru către `ProStrokeRenderer.renderStroke(...)` sau `LiveBrushPreviewView`.
2. **Lipsa izolării per trăsătură (`saveLayer`):**
   - `drawWetPigment()` desena zeci de stamp-uri suprapuse direct pe `canvas` fără un strat izolat per trăsătură (`canvas.saveLayer(bounds, layerAlphaPaint)`). Suprapunerea stamp-urilor din *aceeași* trăsătură acumula opacitatea la `1.0` și transforma interiorul trăsăturii într-un bloc uniform, anulând transparența și granulația marmorată.
3. **Textura `wetPigmentStamp` (`BrushTextureAtlas.kt`, liniile 133–163):**
   - Deși RGB era `0x00FFFFFF`, valorile alpha aveau `centerFill = 0.42..0.72` + `edgeRing` care, fără `saveLayer` și cu `MULTIPLY`, produceau margini negricioase pe dark mode în loc de margine saturată/pigmentată în culoarea activă.

---

## 3. Brush-uri Întrerupte la Mișcare Rapidă (Lipsă Historical Samples & Catmull-Rom Arc-Length Resampling)

### Cauze exacte identificate în cod:
1. **Citire incompletă a `MotionEvent.historySize` (`FocusPenAndroidBridge.kt:48` & `JetpackInkCanvasView.kt:683`):**
   - `FocusPenAndroidBridge.onTouchEvent()` citea `event.historySize` doar pentru `kind == PointerKind.STYLUS` (ignorând `TOOL_TYPE_ERASER` sau `FINGER`), și nu citea `getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, idx, h)` explicit.
   - În `JetpackInkCanvasView.kt:683` (desen cu degetul), istoricul nu extrăgea presiunea/tilt-ul istoric.
2. **Interpolare strict liniară și fără resampling Catmull-Rom (`ProStrokeRenderer.kt:678–738`):**
   - `stampAlongStroke()` interpola liniar între punctele brute și impunea `minStep = totalLen / maxStamps` (cu `maxStamps = 210–220`), ceea ce pe o trasare rapidă peste tot ecranul (`1600px+`) creștea distanța dintre stamp-uri la `8–12px` și lăsa goluri vizibile (puncte întrerupte) + segmente poligonale frânte.
   - `drawGrainTexture()` desena segmente `drawLine(p0, p1)` direct pe punctele brute fără resampling Catmull-Rom, iar `buildRibbonPath()` folosea direct punctele brute fără sub-eșantionare uniformă la salturi mari.
   - Resampling-ul nu era rulat incremental/cache-uit la `ACTION_UP`, fiind recalculat la fiecare `onDraw`.

---

## 4. Finisaje Majore de Calitate & Stabilitate (Audit Controale, Undo/Redo, Popovere, Auto-Save)

### Cauze exacte identificate în cod:
1. **Controale incomplete / stub-uri:**
   - `MainActivity.kt:275` — butonul de Export/Share din Top Bar în modul `NOTEBOOK` afișa doar un toast `"Export pregătit"`, fără a genera un fișier PNG real + share sheet Android (`Intent.ACTION_SEND`).
   - `MainActivity.kt:434 & 638` — `Inserează Text` selecta doar `BrushTool.TEXT_TOOL`, dar atingerea canvas-ului cu `TEXT_TOOL` nu deschidea un dialog de inserare/editare text nou dacă utilizatorul făcea tap pe spațiu gol.
   - `JetpackInkCanvasView.kt:1761` — `precisionGuides.frenchCurveVisible` nu era randat în `drawProStudioGuidesWorld()`.
   - `ProStudioDrawers.kt:449–450` — `BEZIER_PEN` și `GRADIENT_TOOL` nu aveau comportament dedicat la desenare/commit.
   - `ProStrokeRenderer.kt:50` — `applyLiquifyAt()` modifica punctele trăsăturilor în memorie dar nu invalida cache-ul de path-uri și nu persista modificarea în DB.
   - `ProSideQuickSliders` și `CircularDockIconButton` aveau dimensiuni tactile sub `48.dp` (`30.dp` / `32.dp`).
2. **Undo / Redo incomplet (`WorkspaceViewModel.kt:237–243`):**
   - `UndoableOp` acoperea doar `StrokeAdded`, `LabelDeleted`, `AiCardAdded/Deleted/Updated`.
   - Lipseau operații atomice de Undo/Redo pentru: `StrokesBatchAdded` (simetrie), `StrokesDeleted` (gumă / Lasso delete / Scribble-to-Erase), `LabelAdded`, `LabelUpdated` (mutare/resize/editare/recolorare), `SmartTapeAdded`, `SmartTapeDeleted`, `LayersChanged` (add/delete/merge/opacity/visibility/blend).
   - În plus, `onMathLabelTransformed` salva direct în DB la fiecare `ACTION_MOVE` fără să înregistreze `before -> after` la `ACTION_UP` pentru Undo/Redo!
3. **Auto-Save & Lifecycle (`MainActivity.kt` & `WorkspaceViewModel.kt`):**
   - `MainActivity` nu suprascria `onPause()` / `onStop()` pentru a forța salvarea stării curente (viewport, thumbnail, tool configs, layers, document).
   - Lipsea un auto-save debounced (`1.5s`) pentru schimbări de viewport/stare și raportarea clară în Română a erorilor la import/export/audio/OCR.

---

## 5. Xiaomi Focus Pen Pro — Detectare Hardware Completă & Calibrare Reală (HyperOS)

### Cauze exacte identificate în cod:
1. **Constante KeyCode greșite (`FocusPenGestureManager.kt:27`):**
   - `doubleTapKeyCode` era setat la `311` cu comentariul greșit `KEYCODE_STYLUS_BUTTON_PRIMARY` — în Android API 34+, `KEYCODE_STYLUS_BUTTON_PRIMARY = 308`, `SECONDARY = 309`, `TERTIARY = 310`, `TAIL = 311`!
2. **Evenimentele Motion/Touch/Button pierdute de Compose (`MainActivity.kt:97–132`):**
   - `MainActivity` suprascria doar `onGenericMotionEvent` (care este apelat doar *după* ce Compose/View hierarchy refuză evenimentul), **NU** `dispatchGenericMotionEvent` și **NU** `dispatchTouchEvent`.
   - `FocusPenGestureManager.handleGenericMotionEvent()` asculta doar `ACTION_SCROLL`, ignorând complet `ACTION_BUTTON_PRESS`, `ACTION_BUTTON_RELEASE`, `ACTION_HOVER_MOVE`, tranzițiile de `buttonState` (`BUTTON_STYLUS_PRIMARY/SECONDARY/TERTIARY/BACK/FORWARD`), `TOOL_TYPE_ERASER` și axele custom `AXIS_GENERIC_1..AXIS_GENERIC_16`.
   - Nu exista un `HardwareStylusBus` (`MutableSharedFlow<RawStylusEvent>(extraBufferCapacity = 64)`) la nivel de `MainActivity`, nici `InputManager.InputDeviceListener` care să listeze live dispozitivele `SOURCE_STYLUS` / `SOURCE_BLUETOOTH_STYLUS` / HID conectate.
3. **Ecranul de calibrare din Settings (`SettingsDialog.kt:144–220`):**
   - Afișa doar `KeyCode` (nu `ScanCode`, `ActionButton`, `ButtonState` sau `AxisScroll`), nu avea timeout automat `5s` pentru înregistrare, nu lista dispozitivele `InputDevice` detectate, nu avea mapare de acțiuni per gest (doar pentru Double-Tap) și nu includea ghidul de dezactivare a scurtăturilor globale HyperOS (*Setări Tabletă → Stylus și tastatură*).
