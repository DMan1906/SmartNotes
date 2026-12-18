-- Smart Notes & Endless Canvas Ecosystem - Initial PostgreSQL (+ pgvector) Schema
-- All identifiers in English; normalized coordinates [0.0, 1.0] for document overlays.

CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS schema_migrations (
    version TEXT PRIMARY KEY,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 1. Users & Authentication
CREATE TABLE IF NOT EXISTS users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    display_name TEXT NOT NULL,
    preferred_locale TEXT NOT NULL DEFAULT 'ro' CHECK (preferred_locale IN ('en', 'ro')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS refresh_tokens (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash CHAR(64) NOT NULL UNIQUE,
    device_name TEXT NOT NULL DEFAULT 'unknown',
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user_id ON refresh_tokens(user_id);

-- 2. SHA-256 Deduplicated Binary Storage (PDF, DOCX, ODT, Images, Audio)
CREATE TABLE IF NOT EXISTS binary_blobs (
    sha256 CHAR(64) PRIMARY KEY,
    storage_key TEXT NOT NULL UNIQUE,
    mime_type TEXT NOT NULL,
    byte_size BIGINT NOT NULL CHECK (byte_size >= 0),
    ref_count INTEGER NOT NULL DEFAULT 1 CHECK (ref_count >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS user_assets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    blob_sha256 CHAR(64) NOT NULL REFERENCES binary_blobs(sha256) ON DELETE RESTRICT,
    original_filename TEXT NOT NULL,
    asset_kind TEXT NOT NULL CHECK (asset_kind IN ('pdf', 'docx', 'odt', 'image', 'audio')),
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_user_assets_user_id ON user_assets(user_id);
CREATE INDEX IF NOT EXISTS idx_user_assets_sha256 ON user_assets(blob_sha256);

-- 3. Documents (Notebook, Sketch, Drawing)
CREATE TABLE IF NOT EXISTS documents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title TEXT NOT NULL,
    mode TEXT NOT NULL CHECK (mode IN ('notebook', 'sketch', 'drawing')),
    default_template TEXT NOT NULL DEFAULT 'dotted',
    settings JSONB NOT NULL DEFAULT '{}'::jsonb,
    is_archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_documents_owner_updated ON documents(owner_id, updated_at DESC);

CREATE TABLE IF NOT EXISTS document_pages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id UUID NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    page_index INTEGER NOT NULL CHECK (page_index >= 0),
    width_pt DOUBLE PRECISION NOT NULL DEFAULT 595.28,
    height_pt DOUBLE PRECISION NOT NULL DEFAULT 841.89,
    template TEXT NOT NULL DEFAULT 'dotted',
    margin_left_ratio DOUBLE PRECISION NOT NULL DEFAULT 0.0 CHECK (margin_left_ratio >= 0.0 AND margin_left_ratio <= 0.6),
    margin_right_ratio DOUBLE PRECISION NOT NULL DEFAULT 0.0 CHECK (margin_right_ratio >= 0.0 AND margin_right_ratio <= 0.6),
    source_asset_id UUID NULL REFERENCES user_assets(id) ON DELETE SET NULL,
    source_page_number INTEGER NULL CHECK (source_page_number IS NULL OR source_page_number >= 1),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (document_id, page_index)
);

CREATE TABLE IF NOT EXISTS document_scenes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id UUID NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    sort_order INTEGER NOT NULL DEFAULT 0,
    x DOUBLE PRECISION NOT NULL,
    y DOUBLE PRECISION NOT NULL,
    width DOUBLE PRECISION NOT NULL CHECK (width > 0),
    height DOUBLE PRECISION NOT NULL CHECK (height > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_document_scenes_doc_order ON document_scenes(document_id, sort_order);

-- 4. Offline-First CRDT (Yjs) Persistence
CREATE TABLE IF NOT EXISTS document_crdt_snapshots (
    document_id UUID PRIMARY KEY REFERENCES documents(id) ON DELETE CASCADE,
    state_blob BYTEA NOT NULL,
    state_vector BYTEA NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS document_crdt_updates (
    id BIGSERIAL PRIMARY KEY,
    document_id UUID NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    update_blob BYTEA NOT NULL,
    client_id TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_crdt_updates_doc_id ON document_crdt_updates(document_id, id);

-- 5. Multi-Device Live Pairing Sessions (Companion Dock & Desktop Mirror)
CREATE TABLE IF NOT EXISTS pairing_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    host_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    document_id UUID NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    pairing_code CHAR(6) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    active_devices JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_pairing_sessions_expires ON pairing_sessions(expires_at);

-- 6. AI Incremental Indexing, DBSCAN Spatial Clusters & Cross-Note RAG (pgvector)
CREATE TABLE IF NOT EXISTS semantic_blocks (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id UUID NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    block_type TEXT NOT NULL CHECK (block_type IN ('notebook_page', 'canvas_cluster', 'doc_page')),
    cluster_id TEXT NULL,
    page_index INTEGER NULL,
    bbox JSONB NOT NULL DEFAULT '{}'::jsonb,
    content_hash CHAR(64) NOT NULL,
    ocr_text TEXT NOT NULL DEFAULT '',
    summary_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    embedding vector(1536) NULL,
    indexed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_semantic_blocks_doc ON semantic_blocks(document_id);
CREATE INDEX IF NOT EXISTS idx_semantic_blocks_hash ON semantic_blocks(document_id, content_hash);

-- 7. Pinned AI Notes & Summaries
CREATE TABLE IF NOT EXISTS ai_annotations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id UUID NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    layer_id TEXT NOT NULL DEFAULT 'lyr_ai_notes',
    kind TEXT NOT NULL CHECK (kind IN ('explain', 'summarize', 'diff_summary')),
    mode TEXT NULL,
    source_ref JSONB NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_ai_annotations_doc ON ai_annotations(document_id, created_at DESC);
