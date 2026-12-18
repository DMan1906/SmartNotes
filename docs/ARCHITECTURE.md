# Smart Notes & Endless Canvas Ecosystem — System Architecture

> **Target Primary Hardware:** Xiaomi Pad 8 Pro + Xiaomi Focus Pen Pro (HyperOS, 120Hz, 16,384 pressure levels, tilt, barrel roll, hover, pinch/slide/button gestures)
> **Multi-Device Ecosystem:** Android Tablet (Primary Native) + Companion Web/Mobile Dock + Desktop Live Mirror + Real-Time Offline-First Sync Backend + Multimodal AI & Document Worker
> **Languages:** All code, identifiers, API routes, and DB tables in **English**. UI fully localized (**Romanian `ro`** and **English `en`**).

---

## 1. High-Level System Architecture

```mermaid
flowchart TB
    subgraph Clients["Client Ecosystem"]
        TAB["Android Tablet App<br/>(Kotlin + Compose + Jetpack Ink API)<br/>Room SQLite + Yjs Bridge + PDFium"]
        COMP["Companion Mobile Web<br/>(Next.js + Tailwind)<br/>Dock + Instant Camera Drop"]
        MIRR["Desktop Live Mirror & Viewer<br/>(Next.js + Canvas/WebGL)<br/>Real-time Stream + Laser Pointer"]
    end

    subgraph SyncTier["Real-Time Sync & API Layer"]
        API["sync-backend<br/>(Node.js + TS + Fastify + ws + Yjs)<br/>JWT Auth, REST, CRDT WS, Pairing WS"]
    end

    subgraph AITier["Intelligence & Document Layer"]
        AI["ai-worker<br/>(Python 3.12+ + FastAPI)<br/>SymPy/Pint, DBSCAN, PyMuPDF/Docling, LLM/Vision"]
    end

    subgraph DataTier["Storage & Messaging Infrastructure"]
        PG[("PostgreSQL 16 + pgvector<br/>Users, Docs, CRDT Snapshots, Embeddings")]
        REDIS[("Redis 7<br/>Pub/Sub, Pairing Sessions, Job Queue")]
        S3[("S3-Compatible Object Storage (MinIO)<br/>SHA-256 Deduplicated Blobs (PDF/DOCX/Img/Audio)")]
    end

    TAB <-->|"WSS Yjs Delta + Pairing"| API
    TAB <-->|"HTTPS REST + Presigned Blobs"| API
    COMP <-->|"WSS Pairing + REST"| API
    MIRR <-->|"WSS Delta Stream + Laser"| API

    API <--> PG
    API <--> REDIS
    API <-->|"Presigned URLs / S3 SDK"| S3
    API <-->|"Internal HTTP + Queue"| AI
    AI <--> PG
    AI <--> REDIS
    AI <--> S3
```

---

## 2. Monorepo Structure

```text
.
├── apps/
│   ├── android-tablet/          # Native Kotlin + Jetpack Compose + androidx.ink + Room + PDFium
│   └── companion-web/           # Next.js (App Router) + TS + Tailwind (Dock, Mirror, Viewer, i18n)
├── services/
│   ├── sync-backend/            # Node.js + TypeScript + Fastify + ws + Yjs + PostgreSQL + S3
│   └── ai-worker/               # Python 3.12+ + FastAPI + SymPy/Pint + DBSCAN + OCR/LLM adapters
├── packages/
│   └── shared-schema/           # Canonical TypeScript types, Zod validators & JSON Schemas
├── infra/
│   ├── docker-compose.yml       # PostgreSQL (+pgvector), Redis, MinIO (S3), sync-backend, ai-worker
│   └── postgres/
│       └── init.sql             # Extension bootstrap (pgvector, pgcrypto)
├── docs/
│   └── ARCHITECTURE.md          # This architectural blueprint & API specification
├── package.json                 # pnpm workspace root scripts
├── pnpm-workspace.yaml
├── tsconfig.base.json
└── .env.example                 # Complete configurable environment template
```

---

## 3. Core Architectural Flows

### 3.1 Xiaomi Focus Pen Pro 120Hz Ultra-Low-Latency Pipeline (Android)

```mermaid
sequenceDiagram
    participant Pen as Focus Pen Pro Hardware
    participant Ctrl as FocusPenInputController
    participant Pred as MotionEventPredictor
    participant Wet as InProgressStrokesView (Front Buffer)
    participant Dry as Vector Layer + R-Tree (Dry Ink)
    participant Room as Room SQLite + Yjs Outbox

    Pen->>Ctrl: MotionEvent (AXIS_PRESSURE 16384, AXIS_TILT, AXIS_ORIENTATION, HOVER)
    Ctrl->>Ctrl: Palm Rejection & Game Turbo Anomaly Check
    Ctrl->>Ctrl: Pressure Curve Mapping (Linear / Log / Exp)
    Ctrl->>Pred: Record & Predict next 8-16ms coordinates
    Pred-->>Wet: Render wet ink directly on front-buffer (120Hz)
    Note over Wet: Zero frame lag while stylus is down
    Pen->>Ctrl: ACTION_UP (or Shape Snap hold trigger)
    Ctrl->>Dry: Commit normalized Stroke (0..1 or world coords) & insert in R-Tree
    Dry->>Room: Persist atomic stroke record + Yjs CRDT update vector
```

### 3.2 Offline-First CRDT Sync & 2-Device Live Pairing

```mermaid
sequenceDiagram
    participant Tablet as Android Tablet
    participant Sync as sync-backend (Yjs + Redis)
    participant Phone as Companion Dock (Phone)
    participant Desk as Live Mirror (Desktop)

    Note over Tablet: Works 100% offline via Room + local Yjs state
    Tablet->>Sync: WS Connect /ws/sync/:docId (JWT + stateVector)
    Sync-->>Tablet: Missing Yjs binary updates (delta merge)
    Tablet->>Sync: Local offline Yjs delta updates
    Sync->>Sync: Persist update log & periodic compacted snapshot in PostgreSQL

    Tablet->>Sync: POST /api/v1/sessions/pair -> {pairing_code, qr_token}
    Phone->>Sync: WS Connect /ws/pair/:sessionId (role=companion)
    Desk->>Sync: WS Connect /ws/pair/:sessionId (role=mirror)
    Phone->>Sync: ToolStateCommand {color: "#8B5CF6", brush: "calligraphy_pen", width: 0.004}
    Sync-->>Tablet: Broadcast ToolStateCommand (<150ms)
    Tablet->>Sync: StrokeDelta + LaserPointer {x, y, ttl_ms: 2000}
    Sync-->>Desk: Broadcast Live Canvas Delta + Laser Pointer
```

### 3.3 Hybrid AI Pipeline (Direct Multimodal Selection + Incremental Map-Reduce + Cross-Note RAG)

```mermaid
flowchart LR
    subgraph Route1["Route 1: Single Selection (Low Latency)"]
        SEL["Lasso Crop (<=1024px) + OCR/LaTeX<br/>+ Neighboring Blocks + Doc Summary"] --> RAG1["pgvector Cross-Note Lookup"]
        RAG1 --> LLM1["Multimodal LLM Adapter<br/>(intuitive / step_by_step / audit_fix)"]
        LLM1 --> PIN["Pin to 'AI Notes' Layer<br/>(Structured Card + Anchor Line)"]
    end

    subgraph Route2["Route 2: Full Document / Endless Canvas (Low Cost)"]
        DIRTY["Dirty Page / DBSCAN Cluster<br/>(15-20s idle debounce + content_hash)"] --> IDX["Background Indexer<br/>(OCR + Semantic Summary + Embedding)"]
        IDX --> VDB[("pgvector block_embeddings")]
        SUMREQ["AI Summarize All / Diff-Summary"] --> MR["Hierarchical Map-Reduce<br/>over Pre-Indexed Text Blocks"]
        VDB --> MR
        MR --> JSONOUT["Strict JSON Output +<br/>Spatial Deep-Links (page/cluster x,y,zoom)"]
    end
```

### 3.4 Non-Destructive Document Import & Normalized Coordinate Overlay

- Every binary file (`PDF`, `DOCX`, `ODT`, `PNG/JPEG`, `M4A/WAV`) is hashed client/server-side via **SHA-256** and stored once in S3-compatible storage (`blobs/<sha256[0:2]>/<sha256>`).
- All strokes, highlights, text patches, AcroForm fills, and AI cards over a document page use **normalized coordinates `[0.0, 1.0]`** relative to page width and height (`origin = top-left`), ensuring identical sub-pixel alignment across Android Tablet, Phone Companion, Desktop Mirror, and PDF Export.
- **PDF Dual Export:**
  1. `standard_xfdf`: Emits ISO 32000 PDF annotation objects (`/Ink`, `/Highlight`, `/FreeText`) so annotations remain editable in Adobe Acrobat / Preview.
  2. `flattened`: Renders vector ink paths and text replacements directly into the PDF page content stream.

---

## 4. Database Schema (PostgreSQL 16 + pgvector)

All tables use UUID primary keys (`gen_random_uuid()`), UTC timestamps (`TIMESTAMPTZ`), and English naming.

### Core Tables (Migrated in Phase 1)

| Table | Purpose | Key Columns |
|---|---|---|
| `users` | Account & auth credentials | `id (UUID PK)`, `email (UNIQUE)`, `password_hash`, `display_name`, `preferred_locale ('en'\|'ro')`, `created_at`, `updated_at` |
| `refresh_tokens` | Rotatable JWT refresh tokens | `id`, `user_id (FK)`, `token_hash`, `device_name`, `expires_at`, `revoked_at` |
| `binary_blobs` | SHA-256 deduplicated S3 objects | `sha256 (CHAR(64) PK)`, `storage_key`, `mime_type`, `byte_size`, `ref_count`, `created_at` |
| `user_assets` | User ownership & metadata over blobs | `id (UUID PK)`, `user_id (FK)`, `blob_sha256 (FK)`, `original_filename`, `asset_kind ('pdf'\|'docx'\|'odt'\|'image'\|'audio')`, `metadata (JSONB)`, `created_at` |
| `documents` | Notebook / Sketch / Drawing roots | `id (UUID PK)`, `owner_id (FK)`, `title`, `mode ('notebook'\|'sketch'\|'drawing')`, `default_template`, `settings (JSONB)`, `is_archived`, `created_at`, `updated_at` |
| `document_crdt_snapshots` | Compacted Yjs state snapshots | `document_id (UUID PK FK)`, `state_blob (BYTEA)`, `state_vector (BYTEA)`, `version (BIGINT)`, `updated_at` |
| `document_crdt_updates` | Incremental Yjs binary update log | `id (BIGSERIAL PK)`, `document_id (FK)`, `update_blob (BYTEA)`, `client_id`, `created_at` |
| `document_pages` | Notebook pages & imported doc links | `id (UUID PK)`, `document_id (FK)`, `page_index`, `width_pt`, `height_pt`, `template`, `margin_left_ratio`, `margin_right_ratio`, `source_asset_id (FK NULL)`, `source_page_number (INT NULL)` |
| `document_scenes` | Endless canvas named camera bookmarks | `id (UUID PK)`, `document_id (FK)`, `name`, `sort_order`, `x`, `y`, `width`, `height`, `created_at` |
| `pairing_sessions` | Multi-device live Companion/Mirror sessions | `id (UUID PK)`, `host_user_id (FK)`, `document_id (FK)`, `pairing_code (CHAR(6))`, `expires_at`, `active_devices (JSONB)`, `created_at` |
| `semantic_blocks` | Pre-indexed pages / DBSCAN clusters + `pgvector` | `id (UUID PK)`, `document_id (FK)`, `block_type ('notebook_page'\|'canvas_cluster'\|'doc_page')`, `cluster_id`, `page_index`, `bbox (JSONB)`, `content_hash (CHAR(64))`, `ocr_text`, `summary_json (JSONB)`, `embedding (vector(1536))`, `indexed_at`, `updated_at` |
| `ai_annotations` | Pinned `AI Notes` cards & summaries | `id (UUID PK)`, `document_id (FK)`, `layer_id`, `kind ('explain'\|'summarize'\|'diff_summary')`, `mode`, `source_ref (JSONB)`, `payload (JSONB)`, `created_at` |
| `schema_migrations` | Deterministic SQL migration ledger | `version (TEXT PK)`, `applied_at` |

---

## 5. API & WebSocket Contracts

### 5.1 `sync-backend` REST API (`/api/v1`)

| Method | Endpoint | Description |
|---|---|---|
| `GET` | `/health` | Liveness & readiness check (PostgreSQL, Redis, S3 storage connectivity) |
| `POST` | `/api/v1/auth/register` | Create user account, returns `{access_token, refresh_token, user}` |
| `POST` | `/api/v1/auth/login` | Authenticate email/password, returns tokens |
| `POST` | `/api/v1/auth/refresh` | Rotate refresh token |
| `GET` | `/api/v1/auth/me` | Return authenticated user profile & locale preference |
| `GET` | `/api/v1/documents` | List user's documents (filter by `mode`, `archived`, search `q`) |
| `POST` | `/api/v1/documents` | Create a new document (`notebook` \| `sketch` \| `drawing`) |
| `GET` | `/api/v1/documents/:id` | Fetch document metadata, pages, scenes, and latest CRDT version |
| `PATCH` | `/api/v1/documents/:id` | Update title, settings, archive state |
| `DELETE` | `/api/v1/documents/:id` | Soft/hard delete document |
| `POST` | `/api/v1/assets/upload` | Multipart upload with SHA-256 deduplication; returns `asset_id`, `sha256`, `deduplicated` |
| `POST` | `/api/v1/assets/presign-upload` | Check SHA-256 existence first; return either existing `asset_id` or presigned PUT URL |
| `GET` | `/api/v1/assets/:id/download` | Stream binary asset or redirect to presigned GET URL |
| `POST` | `/api/v1/sessions/pair` | Create a 6-digit + QR pairing session for Companion Dock / Live Mirror |
| `POST` | `/api/v1/sessions/pair/join` | Join an active pairing session by code |

### 5.2 `sync-backend` WebSocket Endpoints

- `WS /ws/sync/:documentId?token=<jwt>`: Binary Yjs sync protocol (`syncStep1`, `syncStep2`, `update`, `awareness`). Persists updates to `document_crdt_updates`, broadcasts via Redis Pub/Sub across instances, and schedules background AI dirty-block re-indexing after 15–20s idle debounce.
- `WS /ws/pair/:sessionId?token=<jwt>&role=<tablet|companion|mirror>`: JSON control channel for:
  - `tool_state_update` (brush, color, width, opacity, active layer, undo/redo)
  - `camera_drop` (asset_id, perspective-cropped image placed at active viewport coords)
  - `laser_pointer` (ephemeral `{x, y, color, ttl_ms: 2000}` for desktop presentation)
  - `viewport_sync` (live mirror camera bounds)

### 5.3 `ai-worker` Internal & Gateway REST API (`/api/v1`)

| Method | Endpoint | Phase | Description |
|---|---|---|---|
| `GET` | `/health` | 1 | Health check + active adapter status (LLM, Vision, OCR, Storage) |
| `POST` | `/api/v1/math/evaluate` | 5 | SymPy + Pint evaluation with persistent variables & 2D plot sampling |
| `POST` | `/api/v1/documents/extract` | 4 | Native PDF/DOCX text & layout extraction + OCR fallback |
| `POST` | `/api/v1/documents/export-pdf` | 4 | Dual PDF export (`standard_xfdf` or `flattened`) |
| `POST` | `/api/v1/canvas/cluster` | 6 | DBSCAN spatial clustering on Endless Canvas strokes |
| `POST` | `/api/v1/index/block` | 6 | Incremental OCR + semantic summary + `pgvector` embedding update |
| `POST` | `/api/v1/ai/explain` | 6 | Multimodal `intuitive` / `step_by_step` / `audit_fix` + Cross-Note RAG |
| `POST` | `/api/v1/ai/summarize` | 6 | Structured JSON summary with Spatial Deep-Links & optional `since` Diff-Summary |
| `POST` | `/api/v1/diagram/clean` | 5 | Convert sketched flowchart strokes into editable vector nodes/edges + SVG + Mermaid |

---

## 6. Adapter Isolation & Zero Silent Stubs Policy

Every external dependency is isolated behind an explicit interface configured via `.env`:

| Capability | Interface | Production Adapters | Local / Test Fallback |
|---|---|---|---|
| Object Storage | `BinaryStorageAdapter` | `S3StorageAdapter` (MinIO / AWS S3 / R2 via AWS SDK v3) | `LocalFsStorageAdapter` (deterministic SHA-256 directory store for unit/integration tests without MinIO) |
| LLM & Vision | `LLMProviderAdapter` | `OpenAICompatibleAdapter`, `GeminiAdapter`, `OllamaAdapter` | `DeterministicLocalLLMAdapter` (explicitly marked `provider: "local_fallback"`, returns schema-valid structured responses for offline CI testing) |
| Embeddings | `EmbeddingAdapter` | OpenAI / Gemini / Ollama embeddings | `DeterministicHashEmbeddingAdapter` (1536-dim normalized vector for pgvector testability without API keys) |
| OCR & Layout | `DocumentOcrAdapter` | `PyMuPDF` native extractor + `Docling` / `PaddleOCR` | Native PDF/DOCX text parser + documented fallback notice when OCR binary models are absent |

---

## 7. 6-Phase Implementation Roadmap & Milestones

### Phase 1 — Monorepo Foundation, Infrastructure & Shared Schema *(Active)*
- **Scope:**
  - Monorepo workspace setup (`pnpm-workspace.yaml`, `tsconfig.base.json`, `.env.example`, root scripts).
  - `packages/shared-schema`: TypeScript types, Zod schemas, and exported JSON schemas for `Document`, `Page`, `Layer`, `Stroke` (normalized parametric points with `x, y, p, tilt, rot, dt`), `Scene`, `Portal`, `SmartTape`, `PairingMessage`, `AIExplainRequest/Response`, `AISummarizeResponse` with Spatial Deep-Links.
  - `services/sync-backend`: Fastify server, PostgreSQL connection pool + deterministic SQL migration runner (`001_initial_schema.sql`), JWT auth (`register`, `login`, `refresh`, `me`), Document CRUD, SHA-256 deduplicated binary upload/download with `S3StorageAdapter` + `LocalFsStorageAdapter`, `/health` check, and automated Vitest suite.
  - `services/ai-worker`: FastAPI service, Pydantic v2 settings/models aligned with `shared-schema`, `LLMProviderAdapter` + `EmbeddingAdapter` interfaces (OpenAI/Gemini/Ollama + explicit `local_fallback`), `/health` endpoint, and Pytest suite.
  - `infra/docker-compose.yml`: PostgreSQL 16 (`pgvector/pgvector:pg16`), Redis 7, MinIO (+ bucket init), `sync-backend`, `ai-worker` with healthchecks.
  - Initial project scaffolding for `apps/companion-web` (Next.js App Router + Tailwind + i18n `en`/`ro` foundation) and `apps/android-tablet` (Gradle Kotlin DSL + Compose + `androidx.ink` dependencies manifest).
- **Phase 1 File Manifest:**
  - `package.json`, `pnpm-workspace.yaml`, `tsconfig.base.json`, `.env.example`, `.gitignore`
  - `packages/shared-schema/{package.json,tsconfig.json,src/index.ts,src/stroke.ts,src/document.ts,src/ai.ts,src/pairing.ts,src/schemas.test.ts}`
  - `services/sync-backend/{package.json,tsconfig.json,Dockerfile,src/config.ts,src/db/pool.ts,src/db/migrate.ts,src/db/migrations/001_initial_schema.sql,src/storage/adapter.ts,src/auth/jwt.ts,src/routes/health.ts,src/routes/auth.ts,src/routes/documents.ts,src/routes/assets.ts,src/app.ts,src/server.ts,tests/api.test.ts}`
  - `services/ai-worker/{pyproject.toml,Dockerfile,app/main.py,app/config.py,app/schemas.py,app/adapters/llm.py,app/adapters/embeddings.py,tests/test_health.py}`
  - `infra/{docker-compose.yml,postgres/init.sql}`
  - `apps/companion-web/{package.json,tsconfig.json,next.config.ts,src/i18n/messages.ts,src/app/layout.tsx,src/app/page.tsx}`
  - `apps/android-tablet/{settings.gradle.kts,build.gradle.kts,gradle.properties,app/build.gradle.kts,app/src/main/AndroidManifest.xml,app/src/main/res/values/strings.xml,app/src/main/res/values-ro/strings.xml}`
- **DoD:** TypeScript builds cleanly across all workspaces, shared-schema & sync-backend tests pass, `ai-worker` Pytest passes, Docker Compose config validates cleanly (`docker compose config` / `podman compose`), healthchecks respond `200 OK`, and DB migrations execute cleanly.

### Phase 2 — Native Android Engine (Xiaomi Pad 8 Pro + Focus Pen Pro) & 3 Workspace Modes
- `FocusPenInputController` (`MotionEventPredictor`, 16,384 pressure curves, tilt, barrel roll, hover cursor, radial menu on pinch, slide gesture, stylus button toggle, haptics, palm rejection, HyperOS Game Turbo sensor diagnostic panel).
- Jetpack Ink (`androidx.ink`) `InProgressStrokesView` wet ink -> vector dry ink layer commit.
- Room offline-first DB + R-Tree spatial index with viewport culling.
- Notebook mode (multi-page, templates, margin expansion, page insertion) + Sketch & Drawing Endless Canvas (layers, blend modes, alpha lock, clipping mask, reference layer, minimap, scenes, ruler/protractor, isometric/perspective grids, parametric brush engine, HSB/HEX/eyedropper color picker).
- **DoD:** Gradle compiles cleanly, unit tests for `FocusPenInputController` and R-Tree pass, offline rendering and layers work smoothly.

### Phase 3 — CRDT Cloud Sync (Yjs) & 2-Device Live Pairing (Companion Dock + Desktop Mirror)
- Yjs WebSocket Delta Sync across `sync-backend`, `apps/android-tablet`, and `apps/companion-web`.
- QR / 6-digit pairing sessions, Companion Dock (auto-hides tablet chrome), Instant Camera Drop (perspective crop + optional background removal), Live Mirror + 2s fade-out Laser Pointer.
- **DoD:** Offline edits merge conflict-free on reconnect; Companion color/tool changes reflect on tablet in `<150ms`.

### Phase 4 — Document Import & Direct Editing (PDF, DOCX, ODT, Scans)
- Native PDFium rendering + `[0.0, 1.0]` normalized overlay, Margin Expansion, Page Explode, Live Excerpts.
- Direct PDF AcroForms + text box replacement; DOCX ProseMirror/TipTap round-trip editor; OCR overlay for scans; Dual PDF Export (`standard_xfdf` & `flattened`).
- **DoD:** End-to-end PDF/DOCX/Scan import, identical coordinate alignment on Android & Web, both PDF export modes validated.

### Phase 5 — Smart Canvas Features (Math Notes, Reflow, Diagram-to-Clean, Audio Sync, Portals, Smart Tape)
- SymPy + Pint Math Notes engine (persistent variables, mixed units, 2D interactive plotting).
- Handwriting OCR search, Smart Script smoothing + Vector Reflow, Scribble-to-Erase.
- Shape Snap with haptics + Diagram-to-Clean (magnetic arrows + SVG/Mermaid export).
- Stroke-timestamp Audio Sync, Semantic Lasso, live Portals, Smart Tape study mode.
- **DoD:** Live math variable recalculation + unit conversions verified, stroke tap jumps to exact audio offset, SVG & Mermaid exports valid.

### Phase 6 — AI Explain, AI Summarize, Spatial Clustering & Cross-Note RAG
- `AI Explain` (`intuitive`, `step_by_step`, `audit_fix`) + `Pin to Canvas` on global `AI Notes` layer.
- Background DBSCAN spatial clustering + `content_hash` incremental indexer + `pgvector` embeddings.
- `AI Summarize` (single selection, full document, Diff-Summary, Visual Cleanup Summary) with Spatial Deep-Links + Cross-Note RAG.
- **DoD:** Lasso crop + neighbor context pins card to `AI Notes`; Summarize All executes via Map-Reduce over pre-indexed blocks and deep-links zoom accurately to source coordinates.
