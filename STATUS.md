# Smart Notes & Endless Canvas — Status & Next Steps

**Ultima actualizare:** 18 decembrie 2026

---

## 1. Unde am rămas (Gata & Verificat)

- **Monorepo complet funcțional:**
  - `packages/shared-schema` — 4/4 Vitest trecute.
  - `services/sync-backend` — Node.js + Fastify + Yjs CRDT + WebSocket + S3/Postgres (5/5 Vitest trecute).
  - `services/ai-worker` — Python FastAPI + SymPy/Pint + PyMuPDF + DOCX + DBSCAN + RAG (7/7 Pytest trecute).
  - `apps/companion-web` — Next.js Companion Dock, Camera Drop & Live Mirror (`next build` verde).
- **Aplicația Android (`apps/android-tablet`) — 35/35 `:core-engine:test` + `:app:testGithubDebugUnitTest` trecute & APK debug/release semnat compilat:**
  - **Library & Dashboard** cu Room DB (v5, migrare non-distructivă 4→5), foldere, tag-uri, Trash, thumbnail-uri persistente, Multi-Tab bar, căutare cu Backspace funcțional & buton `✕` Clear, și Edge-to-Edge `WindowInsets.safeDrawing` pe toate ecranele.
  - **Navigare & Viewport 120Hz:** Pan/Zoom fluide (`0.08x..12x`), Palm Rejection, 2-finger Undo / 3-finger Redo, Minimap, Scenes, Pagini Caiet + Margin Expansion (cu blocare strictă a scrisului în afara paginii și `clipRect` în modul `NOTEBOOK`).
  - **Fix-urile critice testate pe Xiaomi Pad 8 Pro + Focus Pen Pro:**
    1. Zoom-out fără blocaj/ANR: grid GPU prin AGSL `RuntimeShader` (1 draw call), LOD analitic O(1), `Path` cache-uit per stroke, Performance HUD (FPS/ms/Draws) în Settings.
    2. Profile de unelte strict separate per mod (`Caiet` / `Schiță Artsy & Engineering` / `Desen`).
    3. Smart Tape izolat per document & pagină în Room (tap reveal/hide, long-press menu, ștergere cu Guma sau buton).
    4. Math Notes 100% offline (Shunting-Yard AST + unități + Plot 2D + ML Kit OCR) fără fals pozitive pe litere (`e`, `f`, `t`, cuvinte) și fără `=` duplicat la inserare + rezultate inserate interactive.
    5. Carduri AI Explain („Inserează”) persistente în Room DB (`canvas_ai_notes`), complet interactive: selecție, drag-move, redimensionare cu reflow text, editare, collapse/expand, copiere, ștergere cu Undo/Redo, Gumă & Lasso.
    6. Shape Snap cu hold 450ms și **colțuri ascuțite Miter** (`moveTo`/`lineTo`/`close`) pentru pătrat, dreptunghi, triunghi.
    7. `Scribble-to-Erase` oprit complet în `Schiță`/`Desen` și **`OFF` implicit** în Settings.
    8. Brush Engine cu presiune 16.384 niveluri, tilt shading (`3.5x–5x`), barrel roll + `FocusPenGestureManager` cu panou **„Detectează gest”** (HyperOS Gesture Recorder) și HUD pill de 1s.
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
