# Smart Notes & Endless Canvas — Status & Next Steps

**Ultima actualizare:** 18 decembrie 2026

---

## 1. Unde am rămas (Gata & Verificat)

- **Monorepo complet funcțional:**
  - `packages/shared-schema` — 4/4 Vitest trecute.
  - `services/sync-backend` — Node.js + Fastify + Yjs CRDT + WebSocket + S3/Postgres (5/5 Vitest trecute).
  - `services/ai-worker` — Python FastAPI + SymPy/Pint + PyMuPDF + DOCX + DBSCAN + RAG (7/7 Pytest trecute).
  - `apps/companion-web` — Next.js Companion Dock, Camera Drop & Live Mirror (`next build` verde).
- **Aplicația Android (`apps/android-tablet`, v0.5.1 / Room DB v6) — 42/42 `:core-engine:test` + `:app:testGithubDebugUnitTest` + `:app:testPlayDebugUnitTest` trecute & APK compilat:**
  - **Pro Studio UI (Xiaomi Canvas 2-Level) + 36 Brush-uri pe 6 motoare reale de randare** (`VectorRibbon`, `GrainTexture`, `WetPigmentStamp`, `GaussianSoftStamp`, `BristleSmudge`, `PatternStamp`) cu Live S-Curve Preview, stare independentă `Map<BrushTool, ToolConfig>`, și separare strictă per mod (`Caiet` / `Schiță Artsy & Engineering` / `Desen`).
  - **5 Fix-uri Chirurgicale & Studio Polish v0.5.1 (Audit în `docs/BUGFIX_5_V2_AUDIT.md`):**
    1. **Math Notes fiabil + Clamping strict în pagină:** Detecție duală `=` (geometric relaxat `|angle| < 28°`, `lenRatio 0.35..2.8`, `xOverlap >= 40%` + fallback OCR ML Kit la trailing `=` + grupare adaptivă pe rând + badge descărcare model OCR) păstrând blocarea fals-pozitivelor (`e`, `f`, cuvinte); `NotebookPageLayout.computeSafePlacementBounds()` (dreapta → dedesubt → deasupra → clamp absolut) aplicat pe Auto, `fx`, Lasso, TextBox, AI Cards + auto-rescue la deschidere.
    2. **Acuarelă & Markere translucide luminoase pe Dark Mode (`#0D0E12`):** Blending adaptiv la luminozitatea fundalului (`SRC_OVER` calibrat pe Dark Mode, `MULTIPLY` doar pe fundal deschis), mască alpha-only în `BrushTextureAtlas` și izolare per trăsătură (`canvas.saveLayer`) pentru stratificare naturală.
    3. **Trăsături 100% continue la mișcare rapidă:** Citire completă `MotionEvent.historySize` (stylo + gumă + deget, incluzând `AXIS_TILT` & `AXIS_ORIENTATION`) + `StrokeArcLengthResampler` (Catmull-Rom + arc-length uniform `1.2..6.0px`, cache-uit per trăsătură finalizată).
    4. **Polish Pro:** Zero dead controls (Export PNG + Share Sheet real, Insert Text Box dialog, French Curve guide, Gradient tool, touch targets ergonomice), Undo/Redo atomic complet (stroke-uri, gumă, Lasso delete, Math/Text, AI Cards, Smart Tape, Layere), excludere mutuală popovere, auto-save debounced `1.5s` + flush garantat în `onPause`/`onStop`.
    5. **Xiaomi Focus Pen Pro `HardwareStylusBus`:** Interceptare completă în `MainActivity` (`dispatchKeyEvent`, `dispatchGenericMotionEvent`, `dispatchTouchEvent` + scanner `AXIS_GENERIC_1..16` + `InputManager.InputDeviceListener`), 4 secțiuni live în Settings (Dispozitive Detectate, Raw Event Stream 15 evenimente, Gesture Recorder `Listening 5s` cu acțiuni per gest, ghid HyperOS) și mapări Android 14/15 implicite (`KEYCODE_STYLUS_BUTTON_PRIMARY=308`, `SECONDARY=309`, `AXIS_VSCROLL`).
  - **GitHub Auto-Updater** conectat la `DMan1906/SmartNotes` cu verificare automată la pornire, dialog de actualizare + progres descărcare și workflow CI/CD `.github/workflows/release-apk.yml` (la fiecare tag `v*` compilează și publică automat APK-ul în GitHub Releases).
- **APK gata de instalare:**
  - Debug: `apps/android-tablet/app/build/outputs/apk/github/debug/app-github-debug.apk`
  - Release (semnat): `apps/android-tablet/app/build/outputs/apk/github/release/app-github-release.apk`

---

## 2. Ce mai este de făcut

### A. Testare pe dispozitiv (prioritate imediată)
1. **Instalează ultimul APK pe Xiaomi Pad 8 Pro:**
   ```bash
   adb install -r apps/android-tablet/app/build/outputs/apk/github/debug/app-github-debug.apk
   ```
2. **Verifică pe tabletă cele 5 fix-uri recente:**
   - Activează **Performance HUD** din Settings și testează zoom-out maxim (`8%`) pe Endless Canvas.
   - Calibrează gesturile Focus Pen Pro din **Settings → Detectează gest** (Double-Tap, Swipe Sus/Jos, Pinch) și verifică log-ul brut HyperOS.
   - Testează inserarea/mutarea/redimensionarea/ștergerea rezultatelor Math Notes, colțurile pătratului/triunghiului la Shape Snap și coloratul rapid (fără ștergere accidentală).

### B. Integrare End-to-End & Backend Live
3. **Rulează stack-ul Docker/Podman** (`infra/docker-compose.yml`) instalând `podman-compose` (sau `docker-compose`) pentru a porni PostgreSQL+pgvector, Redis, MinIO(S3), `sync-backend` și `ai-worker`.
4. **Configurează `.env`** (opțional chei LLM — Gemini / OpenAI sau Ollama local) și setează URL-ul serverului în **Settings → Sync & AI Server URL** pe tabletă.
5. **Conectare reală Android ↔ `sync-backend` / `ai-worker`:**
   - Conectare live WebSocket Yjs CRDT din aplicația Android (în prezent outbox-ul local Room este pregătit, mai trebuie legat clientul WS live + Pairing QR cu `apps/companion-web`).
   - Apel HTTP live din `AiAssistantDialog` către `ai-worker` (`/ai/explain`, `/ai/summarize`) în locul modului `local_fallback`.

### C. Finisări & Release
6. **PDF/DOCX avansat pe Android:** randare multi-pagină completă PDFium (în prezent se încarcă pagina 1) + export dual PDF din UI.
7. **Unelte Drawing/Engineering extra:** implementare efectivă în canvas pentru *Flood Fill (ColorDrop)*, *Simetrie (V/H/Radial)*, *Compas/Arc* și *Cote Live*.
8. **Signing & GitHub Release:** setează repository-ul în `GitHubUpdater`, configurează keystore-ul de release în GitHub Secrets și publică primul tag `v1.0.0` pentru auto-update.
