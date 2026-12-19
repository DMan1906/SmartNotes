# MASTER UPGRADE & FIX PLAN (`docs/MASTER_UPGRADE_PLAN.md`)

Execuție secvențială în 5 etape, cu păstrarea integrală a tuturor fix-urilor existente (GPU AGSL zoom-out, Pan/Zoom 120Hz, Focus Pen Pro, Tiled Stroke Cache, Shape Snap ascuțit, Notebook clipping, WindowInsets, Backspace).

---

## Etapa 1 — Android GitHub Auto-Updater (HyperOS / Android 14+)
- Audit detaliat în [docs/UPDATER_AUDIT.md](UPDATER_AUDIT.md).
- `ApkValidator.kt`: validare magic bytes ZIP (`PK\x03\x04`), mărime `> 1 MB`, `getPackageArchiveInfo`, `packageName`, `longVersionCode > installedVersionCode`, comparare certificate SHA-256 (`GET_SIGNING_CERTIFICATES`).
- `InstallResultReceiver.kt` + `PackageInstaller.Session` (`MODE_FULL_INSTALL`, `USER_ACTION_REQUIRED`, `fsync`, `PendingIntent` explicit `FLAG_MUTABLE`) + fallback `FileProvider`.
- Auto-resume `REQUEST_INSTALL_PACKAGES` prin `ActivityResultLauncher` în `MainActivity.kt` + dialog erori detaliat în `AppUpdateDialog`.
- Aliniere `apps/android-tablet/app/build.gradle.kts`, `src/github/AndroidManifest.xml`, `res/xml/file_paths.xml`, `.github/workflows/release-apk.yml`.
- Teste unitare: `ApkValidatorTest.kt` + `GitHubUpdaterTest.kt`.

## Etapa 2 — Deploy Production prin Dokploy (Web, Sync Backend & AI Worker)
- `apps/companion-web/next.config.ts` (`output: 'standalone'`) + `/api/health` route + `apps/companion-web/Dockerfile` multi-stage non-root (port `3000`).
- `services/sync-backend/Dockerfile` multi-stage non-root (port `4000`), `trustProxy: true` în Fastify (`app.ts`) pentru Traefik (`X-Forwarded-Proto`/`For`), suport `https://` & `wss://` + `CORS_ORIGINS` multi-origin.
- `services/ai-worker/Dockerfile` Python 3.12-slim non-root cu `libgl1`, `poppler-utils`, `pandoc`, `uvicorn` workers configurabili (port `8000`).
- `infra/docker-compose.dokploy.yml`: ZERO porturi host hardcodate (`expose:` + rețea internă + `dokploy-network`), `postgres` (`pgvector/pgvector:pg16`), `redis`, `minio` opțional sub `profiles: ["local-s3"]`, S3 extern configurabil via `.env`, `healthcheck`, `depends_on: service_healthy`, `restart: unless-stopped`, limite de memorie.
- `infra/.env.dokploy.example` + `docs/DEPLOY_DOKPLOY.md`.
- Android `Settings → Cloud & Sync`: suport `https://`/`wss://` + buton **`Testează conexiunea`** (`/health` + status autentificare).

## Etapa 3 — Detecție Automată Telefon vs. Tabletă + Mod Dedicat Telefon & Cont Unic
- `DeviceFormFactor.kt`: detecție automată `PHONE` vs `TABLET` (`smallestScreenWidthDp < 600` / width `< 600dp`) + override manual (`AUTO`, `PHONE`, `TABLET`) în Settings.
- `PhoneWorkspaceScreen.kt`: Bottom Navigation Bar cu 4 tab-uri (`Notițe`, `Căutare`, `Companion`, `Cont / Setări`) + FAB `+ Notiță nouă` (Text/Markdown, Listă TODO, Notiță vocală, Scanare/Poză).
- Editor Rich Text / Markdown dedicat telefonului (cu Checklists interactive, Audio Sync, Cameră/Poză, AI Explain/Summarize, Math Calculator rapid) + **Viewer Pan & Zoom read-only by default** pentru caiete/schițe/desene create pe tabletă (cu adnotări text rapide + Companion Dock one-tap).
- **Cont Unic & Sync (`AccountSyncClient.kt` + `AccountScreen.kt`):** Login, Register, sesiune JWT/Refresh persistentă, dispozitive conectate, status sync & buton „Forțează Sync acum”.

## Etapa 4 — Bibliotecă Reală Open-Source de Brush-uri pentru Artă + Importer Standard
- Alegere tehnică stabilă pentru build Android multi-ABI fără dependențe fragile C++: **Motor Stamp/Grain compatibil `.myb`/`.gbr`/`.abr`/`.zip` + Pachet CC0 Open-Source integrat (`assets/brush_packs/`)** — 40+ brush-uri artistice calibrate din pack-uri open-source MyPaint/Krita CC0 (Classic, Dieterle, Ramon, Kaerhon, David Revoy) cu dual-brush texture (tip × paper grain), color mixing/smudge, tilt & barrel-roll rotation și scattering.
- Parser & Importer în `core-engine` (`ArtBrushPackParser.kt`): suport `.myb` (MyPaint JSON), `.gbr` (GIMP/Krita binar v1/v2), `.abr` (Photoshop ABR v1/v2/v6 tip extractor) și `.zip` (PNG tip + JSON metadata).
- Integrare în `BrushLibraryStudioDrawer` (`+ Importă Brush / Pack`, categoria `Importate`, Live S-Curve Preview, Brush Studio, Dock) + randare GPU/cached prin `TiledCanvasCache` (`512×512`).

## Etapa 5 — Brand Logo Master & Aplicare Completă (Android + Web)
- Design simbol geometric minimalist (stilou/nib + infinit/canvas stratificat, `#0D0E12` + `#8B5CF6` → `#38BDF8`), generat ca `branding/logo_master.svg`, `branding/logo_monochrome.svg`, `branding/logo_1024.png` via `scripts/generate_brand_assets.py`.
- Android: Adaptive Icon (`ic_launcher_background.xml`, `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`, `mipmap-anydpi-v26/ic_launcher.xml` & `ic_launcher_round.xml`), mipmap PNG fallback (`mdpi`..`xxxhdpi`), Android 12+ Splash Screen (`androidx.core:core-splashscreen` + `themes.xml`), și logo în Library header, Login, Settings și Auto-Update dialog.
- Web (`apps/companion-web`): `public/favicon.ico`, `public/icon.svg`, `public/apple-touch-icon.png`, `public/icon-192.png`, `public/icon-512.png`, `public/icon-512-maskable.png`, `public/manifest.json`, `app/layout.tsx`, plus logo în Navbar, Login și Pairing QR.
