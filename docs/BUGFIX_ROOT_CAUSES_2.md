# Root-Cause Audit 2 — 5 UI, Input & Logic Issues (Xiaomi Pad 8 Pro)

Acest document identifică exact cauzele rădăcină din cod pentru cele 5 bug-uri descoperite la testarea pe Xiaomi Pad 8 Pro (HyperOS / Android 15+) și planul chirurgical de remediere.

---

## 1. Bara de căutare: Backspace / ștergerea textului nu funcționează

### Cauze rădăcină identificate
1. **Interceptare globală `KeyEvent` fără filtru de focus / taste standard (`MainActivity.kt:78-93` + `FocusPenGestureManager.kt:76-101`):**
   - `MainActivity.dispatchKeyEvent(event)` apelează `viewModel.focusPenGestureManager.handleActivityKeyEvent(event)` pentru **toate** evenimentele de tastatură, chiar și pe ecranul `LIBRARY` sau când un câmp text (`OutlinedTextField` / `EditText`) are focus.
   - `handleActivityKeyEvent` modifică sincron `_state` (`appendLog(...)`) la **fiecare** `KeyEvent.ACTION_DOWN` (inclusiv `KEYCODE_DEL`, `KEYCODE_FORWARD_DEL`, litere, cifre), declanșând recompuneri în timpul procesării IME, și nu exclude tastele standard de tastatură.
2. **Consumare necondiționată în `FocusPenInputController.onHardwareKeyEvent` (`FocusPenInputController.kt:422-463`) + `JetpackInkCanvasView.onKeyDown` (`JetpackInkCanvasView.kt:953-957`):**
   - Ramura `else` din `onHardwareKeyEvent` emite întotdeauna `PenAction.DiagnosticsUpdated(diagnostics)`, făcând `actions.isNotEmpty() == true` pentru **orice** keycode (inclusiv `KEYCODE_DEL`). Astfel `JetpackInkCanvasView.onKeyDown` returnează `true` și consumă evenimentul în loc să-l lase să urce.
3. **Desincronizare IME / `StateFlow` în `LibraryScreen.kt:278-285`:**
   - `OutlinedTextField(value = searchQuery, onValueChange = onSearchChange)` leagă direct un `String` din `WorkspaceUiState` (`StateFlow` global colectat asincron). În Compose + HyperOS IME, trimiterea rapidă de `deleteSurroundingText` / `KEYCODE_DEL` poate fi suprascrisă de snapshot-ul anterior al `StateFlow`-ului înainte ca emiterea nouă să ajungă în compoziție.
   - Lipsește butonul explicit `✕` (`trailingIcon`) pentru golirea instantă a căutării.

### Plan de remediere
- Excludem strict toate tastele standard de editare/navigare (`KEYCODE_DEL`, `KEYCODE_FORWARD_DEL`, `KEYCODE_ENTER`, `KEYCODE_DPAD_*`, litere, cifre, modificatori, `KEYCODE_BACK`, etc.) în `FocusPenGestureManager` și `FocusPenInputController`.
- Nu interceptăm deloc `KeyEvent` în `MainActivity.dispatchKeyEvent` cât timp un câmp text are focus (`isTextInputFocused` sau `currentFocus != null` în afara canvas-ului) sau când utilizatorul este pe `LIBRARY` (fără înregistrare activă de gest).
- În `LibraryScreen.kt`, gestionăm sincronizarea câmpului de căutare cu `TextFieldValue` local (fără `trim()` sau blocare a șirului gol `""`), urmărim focus-ul cu `onFocusChanged` și adăugăm în `trailingIcon` un buton clar `✕` vizibil când `searchQuery.isNotEmpty()`.

---

## 2. Suprapunere UI cu bara de sistem / notificări (Edge-to-Edge WindowInsets)

### Cauze rădăcină identificate
1. **`targetSdk = 35` fără configurare Edge-to-Edge & WindowInsets (`app/build.gradle.kts:16`, `MainActivity.kt:104-183`):**
   - Android 15 (HyperOS pe Xiaomi Pad 8 Pro) impune Edge-to-Edge automat pentru aplicațiile cu `targetSdk = 35`.
   - `MainActivity.onCreate()` nu apelează `enableEdgeToEdge()` și nu actualizează `WindowInsetsControllerCompat.isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars` în funcție de tema Dark/Light.
2. **Lipsă completă de `WindowInsets` pe toate ecranele și barele flotante:**
   - `LibraryScreen.kt:142-277`: `Row`-ul principal, rail-ul stâng („Smart Notes”) și bara de căutare de sus nu au `statusBarsPadding()` / `WindowInsets.safeDrawing` — se suprapun direct peste bara de status.
   - `DocumentTabBar.kt:44-51` și `MainActivity.kt:198-208`: `DocumentTabBar` nu aplică `statusBarsPadding()` / `displayCutoutPadding()`.
   - `MainActivity.kt:261-583`: În Focus Mode butonul „Ieși din Focus”, iar în modul normal bara de jos, controalele Zoom, Minimap, HUD-urile și popovers-urile nu respectă `safeDrawing` / `navigationBarsPadding()`.
   - `SmartToolsPanels.kt:123, 167, 252`: Barele flotante (`MathLabelTransformBar`, `FloatingMathResultChip`, `SmartTapeContextMenu`) limitează `y` la `12px`/`16px`, fără a ține cont de `statusBarsHeight + 8.dp`.
   - Dialogurile (`WorkspaceSettingsDialog`, `CreateDocumentDialog`, `MathNotesPlotDialog`, `AiAssistantDialog`) nu aplică `safeDrawing` padding.

### Plan de remediere
- Activăm explicit `enableEdgeToEdge()` în `MainActivity` și sincronizăm dinamic `WindowInsetsControllerCompat.isAppearanceLightStatusBars` și `isAppearanceLightNavigationBars` cu `state.isDarkMode`.
- Aplicăm `Scaffold(contentWindowInsets = WindowInsets.safeDrawing)` în `LibraryScreen` (cu fundal edge-to-edge și conținut strict în zona sigură).
- În `SmartNotesEditorScreen`: păstrăm canvas-ul nativ complet pe fundal, aplicăm `statusBarsPadding()` + `displayCutoutPadding()` pe `DocumentTabBar` și pe controalele de sus (inclusiv în Focus Mode), `navigationBarsPadding()` + `displayCutoutPadding()` pe controalele de jos/laterale și limităm coordonatele `minY` ale tuturor barelor flotante/ancorate la `topSafeInsetPx + 8.dp`.

---

## 3. Mod Notebook (Caiet): scrisul este permis în afara paginii

### Cauze rădăcină identificate
1. **Lipsă validare coordonate la Input (`JetpackInkCanvasView.kt:502-550, 762-774`):**
   - `onDrawStart` nu verifică dacă punctul `screenToWorld(x, y)` se află în interiorul unei pagini active (`NotebookPage` + `marginLeftRatio`/`marginRightRatio`). Utilizatorul poate începe și trasa cerneală liber pe fundalul gol din jurul paginilor.
   - `onDrawMove`, `appendWorldSample`, `predictedWorldPoint` și `activeSnappedShape` nu restricționează/clamp-uiesc punctele în limitele paginii active.
   - `VectorStroke.pageIndex` nu este populat la `commitActiveVectorStroke()` (`JetpackInkCanvasView.kt:897-908`), rămânând `null`.
2. **Lipsă clipping la randare (`JetpackInkCanvasView.kt:1106-1161`):**
   - `UnifiedCanvasRenderView.onDraw` randează paginile, apoi desenează trăsăturile dry ink, wet ink, etichetele Math, benzile Smart Tape și cardurile AI **fără `canvas.clipRect(pageRect)`**, permițând ca grosimea brush-ului sau obiectele să depășească vizual marginile paginii.

### Plan de remediere
- Extragem calculul exact al dreptunghiurilor de pagină într-un helper determinist în `:core-engine` (`NotebookPageLayout`: include dimensiunea paginii A4/A5/Letter/Custom + `marginLeftRatio`/`marginRightRatio` active).
- **Input strict doar în `DocumentMode.NOTEBOOK`** (`SKETCH` și `DRAWING` rămân 100% Endless Canvas):
  - Pe `ACTION_DOWN`: convertim în coordonate world; dacă punctul este în afara tuturor paginilor (`findPageContaining == null`), respingem complet începerea trăsăturii (zero wet ink, zero stroke).
  - Pe `ACTION_MOVE` (și pentru `predictedWorldPoint` / `ShapeSnap`): clamp-uim strict coordonatele `(x, y)` în `activeStrokePageBounds` (`coerceIn(minX..maxX, minY..maxY)`).
  - Salvăm `pageIndex` pe `VectorStroke` la commit.
- **Randare cu `clipRect` garantat în `NOTEBOOK`:** randăm conținutul fiecărei pagini (dry ink, wet ink, etichete Math, Smart Tape, carduri AI) în interiorul `canvas.save() ... canvas.clipRect(pageRect) ... canvas.restore()`.

---

## 4. Math Notes: fals pozitiv pe litere (`e`, `f`, `t`, cuvinte) și `=` duplicat la inserare

### Cauze rădăcină identificate
1. **Detecție geometrică permisivă pentru `=` (`OfflineMathEvaluator.kt:468-501`):**
   - `EqualsSignDetector.isHorizontalBar` verifică doar raportul `w / h >= 2.1f` pe bounding box, fără a verifica unghiul real al trăsăturii (`|angle| < 18°`), liniaritatea (respingerea arcelor precum bucla lui `e`), paralelismul dintre cele două bare, similaritatea lungimilor (`0.55..1.8`), suprapunerea pe X (`> 60%`), neintersectarea celor 2 bare sau prezența unei bare verticale / curbe intersectante (cum apare la `E`, `F`, `f`, `t`).
2. **Evaluare nefiltrată a literelor simple & afișare necondiționată a chip-ului de eroare (`OfflineMathEvaluator.kt:75, 395` + `WorkspaceViewModel.kt:1279-1320`):**
   - `OfflineMathEvaluator` evaluează o singură literă `e` la constanta lui Euler (`2.7183`) și `f` ca unitate `°F`.
   - `scheduleEqualsAutoDetect()` afișează `FloatingMathSuggestion` chiar și atunci când OCR returnează `null`/text non-matematic (`errorHint = "Nu am recunoscut ecuația..."`), poluând canvas-ul la scrisul normal.
3. **Hardcodare `"= $ans"` la inserare (`MainActivity.kt:538` + `SmartToolsPanels.kt:485`):**
   - Când utilizatorul a scris deja `15 + 27 =` pe canvas și apasă `Inserează`, `MainActivity.kt:538` trimite `"= $ans"`, inserând un al doilea `=` (`15 + 27 = = 42`).

### Plan de remediere
- Întărim `EqualsSignDetector`: necesită exact 2 trăsături separate, aproape drepte și orizontale (`|angle| < 18°`), paralele (`|Δangle| < 16°`), lungimi similare (`0.55 <= len1/len2 <= 1.8`), suprapunere X `> 60%`, spațiu vertical clar fără intersecție, și respingere dacă o trăsătură verticală/arc anterioară intersectează barele (`E`, `F`, `f`, `t`).
- Adăugăm `OfflineMathEvaluator.isValidAutoMathExpression(lhs, knownVariables)` care respinge 100% litere singure (`e`, `f`, `t`, `E`, `F`) și cuvinte obișnuite (`el`, `for`, etc.) fără operatori matematici, acceptând doar expresii cu cifră + operator, funcții valide (`y = ...` / `f(x) = ...` cu `x` și operator/cifră) sau variabile definite anterior + operator.
- În `scheduleEqualsAutoDetect()`: nu afișăm deloc chip-ul dacă expresia nu trece validarea sau nu produce un rezultat/plot valid.
- Eliminăm `=` duplicat prin `OfflineMathEvaluator.formatInsertionText(answer, sourceEndsWithEquals)`: inserăm doar `42` când expresia sursă/canvas-ul are deja `=`, și `= 42` doar când a fost calculată manual o expresie selectată fără `=`.

---

## 5. AI Explain („Inserează”): cardul inserat rămâne blocat pe canvas

### Cauze rădăcină identificate
1. **Lipsă persistență Room DB (`Entities.kt`, `SmartNotesDatabase.kt`, `WorkspaceViewModel.kt:1338-1352`):**
   - `pinAiExplainCard` adaugă `PinnedAiNoteCard` doar în memoria `WorkspaceUiState.pinnedAiCards`, fără tabel/entitate Room, pierzându-se la închidere sau schimbare de document.
2. **Randare statică fără selecție/redimensionare/reflow (`JetpackInkCanvasView.kt:1147-1161`):**
   - Cardul este desenat cu dimensiune fixă `260×96`, trunchiat la 42 de caractere, fără suport `width`/`height`/`scale`/`isCollapsed`, fără reflow text, fără chenar de selecție și fără mânere de redimensionare.
3. **Lipsă completă de Hit-Testing, Transform, Bară de acțiuni, Undo/Redo, Gumă și Lasso (`JetpackInkCanvasView.kt`):**
   - Niciun handler de touch (`onTouchEvent`, `handleSinglePointerPanOrObjectTap`, `handleDrawingTouchEvent`, `SEMANTIC_LASSO`, `Eraser`) nu face hit-testing pe `pinnedAiCards`.

### Plan de remediere
- Extindem `PinnedAiNoteCard` în `:core-engine` cu `pageIndex`, `width`, `height`, `scale`, `isCollapsed` și `worldBoundingBox()`, și creăm entitatea Room `CanvasAiNoteEntity` (tabel `canvas_ai_notes`, DB v5 cu `MIGRATION_4_5` non-distructivă).
- Implementăm în `JetpackInkCanvasView`:
  - Hit-testing exact în coordonate world (`screenToWorld`) pe tap cu degetul, Hand, Lasso, Text sau tap scurt pe card.
  - Drag fluid pentru mutare (cu clamp în limitele paginii în modul `NOTEBOOK`), mânere de colț/margini pentru redimensionare cu reflow curat al textului în interiorul cardului, și mod `isCollapsed` (badge compact AI).
  - Compatibilitate completă cu **Guma** (ștergere la atingere) și **Semantic Lasso** (selecție, duplicare, ștergere).
- Adăugăm bara flotantă `AiCardTransformBar` chiar deasupra cardului selectat cu acțiunile: **`Editează`** (dialog editor titlu + text salvat în DB), **`Micșorează / Extinde`**, **`Copiază`** (clipboard + confirmare HUD) și **`Șterge`** (cu suport complet **Undo / Redo** și persistență în Room DB).
