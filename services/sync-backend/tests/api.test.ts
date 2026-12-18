import crypto from 'node:crypto';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import type { AssetKind, DocumentMode, Locale, PageTemplate } from '@smart-notes/shared-schema';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import type {
  BinaryBlobRecord,
  DataRepository,
  DocumentPageRecord,
  DocumentRecord,
  RefreshTokenRecord,
  UserAssetRecord,
  UserRecord,
} from '../src/db/repository.js';
import { LocalFsStorageAdapter } from '../src/storage/adapter.js';

/**
 * Explicit in-memory repository used ONLY in unit/contract tests so Fastify routes,
 * JWT rotation, and SHA-256 binary deduplication can be verified without an external DB.
 * Production always binds PostgresRepository in src/server.ts.
 */
class InMemoryTestRepository implements DataRepository {
  private users = new Map<string, UserRecord>();
  private tokens = new Map<string, RefreshTokenRecord>();
  private docs = new Map<string, DocumentRecord>();
  private pages = new Map<string, DocumentPageRecord[]>();
  private blobs = new Map<string, BinaryBlobRecord>();
  private assets = new Map<string, UserAssetRecord>();

  async ping(): Promise<boolean> {
    return true;
  }

  async createUser(input: {
    email: string;
    passwordHash: string;
    displayName: string;
    preferredLocale: Locale;
  }): Promise<UserRecord> {
    const now = new Date().toISOString();
    const user: UserRecord = {
      id: crypto.randomUUID(),
      email: input.email.toLowerCase(),
      password_hash: input.passwordHash,
      display_name: input.displayName,
      preferred_locale: input.preferredLocale,
      created_at: now,
      updated_at: now,
    };
    this.users.set(user.id, user);
    return user;
  }

  async findUserByEmail(email: string): Promise<UserRecord | null> {
    const lower = email.toLowerCase();
    for (const u of this.users.values()) {
      if (u.email === lower) return u;
    }
    return null;
  }

  async findUserById(id: string): Promise<UserRecord | null> {
    return this.users.get(id) ?? null;
  }

  async storeRefreshToken(input: {
    userId: string;
    tokenHash: string;
    deviceName: string;
    expiresAt: Date;
  }): Promise<RefreshTokenRecord> {
    const rec: RefreshTokenRecord = {
      id: crypto.randomUUID(),
      user_id: input.userId,
      token_hash: input.tokenHash,
      device_name: input.deviceName,
      expires_at: input.expiresAt.toISOString(),
      revoked_at: null,
    };
    this.tokens.set(input.tokenHash, rec);
    return rec;
  }

  async findActiveRefreshToken(tokenHash: string): Promise<RefreshTokenRecord | null> {
    const rec = this.tokens.get(tokenHash);
    if (!rec || rec.revoked_at) return null;
    if (new Date(rec.expires_at).getTime() <= Date.now()) return null;
    return rec;
  }

  async revokeRefreshToken(tokenHash: string): Promise<void> {
    const rec = this.tokens.get(tokenHash);
    if (rec) rec.revoked_at = new Date().toISOString();
  }

  async listDocuments(
    ownerId: string,
    opts?: { mode?: DocumentMode; includeArchived?: boolean },
  ): Promise<DocumentRecord[]> {
    return [...this.docs.values()].filter((d) => {
      if (d.owner_id !== ownerId) return false;
      if (!opts?.includeArchived && d.is_archived) return false;
      if (opts?.mode && d.mode !== opts.mode) return false;
      return true;
    });
  }

  async createDocument(input: {
    ownerId: string;
    title: string;
    mode: DocumentMode;
    defaultTemplate: PageTemplate;
    initialPageCount: number;
  }): Promise<{ document: DocumentRecord; pages: DocumentPageRecord[] }> {
    const now = new Date().toISOString();
    const doc: DocumentRecord = {
      id: crypto.randomUUID(),
      owner_id: input.ownerId,
      title: input.title,
      mode: input.mode,
      default_template: input.defaultTemplate,
      is_archived: false,
      created_at: now,
      updated_at: now,
    };
    this.docs.set(doc.id, doc);

    const createdPages: DocumentPageRecord[] = [];
    if (input.mode === 'notebook') {
      for (let i = 0; i < input.initialPageCount; i++) {
        createdPages.push({
          id: crypto.randomUUID(),
          document_id: doc.id,
          page_index: i,
          width_pt: 595.28,
          height_pt: 841.89,
          template: input.defaultTemplate,
          margin_left_ratio: 0,
          margin_right_ratio: 0,
          source_asset_id: null,
          source_page_number: null,
        });
      }
    }
    this.pages.set(doc.id, createdPages);
    return { document: doc, pages: createdPages };
  }

  async getDocumentById(
    id: string,
    ownerId: string,
  ): Promise<{ document: DocumentRecord; pages: DocumentPageRecord[] } | null> {
    const doc = this.docs.get(id);
    if (!doc || doc.owner_id !== ownerId) return null;
    return { document: doc, pages: this.pages.get(id) ?? [] };
  }

  async updateDocument(
    id: string,
    ownerId: string,
    patch: { title?: string; defaultTemplate?: PageTemplate; isArchived?: boolean },
  ): Promise<DocumentRecord | null> {
    const doc = this.docs.get(id);
    if (!doc || doc.owner_id !== ownerId) return null;
    if (patch.title !== undefined) doc.title = patch.title;
    if (patch.defaultTemplate !== undefined) doc.default_template = patch.defaultTemplate;
    if (patch.isArchived !== undefined) doc.is_archived = patch.isArchived;
    doc.updated_at = new Date().toISOString();
    return doc;
  }

  async deleteDocument(id: string, ownerId: string): Promise<boolean> {
    const doc = this.docs.get(id);
    if (!doc || doc.owner_id !== ownerId) return false;
    this.docs.delete(id);
    this.pages.delete(id);
    return true;
  }

  async findBlobBySha256(sha256: string): Promise<BinaryBlobRecord | null> {
    return this.blobs.get(sha256) ?? null;
  }

  async upsertBlobAndCreateAsset(input: {
    userId: string;
    sha256: string;
    storageKey: string;
    mimeType: string;
    byteSize: number;
    originalFilename: string;
    assetKind: AssetKind;
    metadata?: Record<string, unknown>;
  }): Promise<{ asset: UserAssetRecord; blob: BinaryBlobRecord; deduplicated: boolean }> {
    const existing = this.blobs.get(input.sha256);
    let deduplicated = false;
    let blob: BinaryBlobRecord;
    if (existing) {
      deduplicated = true;
      existing.ref_count += 1;
      blob = existing;
    } else {
      blob = {
        sha256: input.sha256,
        storage_key: input.storageKey,
        mime_type: input.mimeType,
        byte_size: input.byteSize,
        ref_count: 1,
        created_at: new Date().toISOString(),
      };
      this.blobs.set(input.sha256, blob);
    }

    const asset: UserAssetRecord = {
      id: crypto.randomUUID(),
      user_id: input.userId,
      blob_sha256: input.sha256,
      original_filename: input.originalFilename,
      asset_kind: input.assetKind,
      metadata: input.metadata ?? {},
      created_at: new Date().toISOString(),
    };
    this.assets.set(asset.id, asset);
    return { asset, blob, deduplicated };
  }

  async getUserAssetById(
    assetId: string,
    userId: string,
  ): Promise<{ asset: UserAssetRecord; blob: BinaryBlobRecord } | null> {
    const asset = this.assets.get(assetId);
    if (!asset || asset.user_id !== userId) return null;
    const blob = this.blobs.get(asset.blob_sha256);
    if (!blob) return null;
    return { asset, blob };
  }
}

describe('sync-backend Phase 1 API', () => {
  let tmpDir: string;
  let app: Awaited<ReturnType<typeof buildApp>>;

  beforeAll(async () => {
    tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'smart-notes-blobs-'));
    const config = loadConfig({
      NODE_ENV: 'test',
      STORAGE_ADAPTER: 'local',
      LOCAL_STORAGE_DIR: tmpDir,
      JWT_ACCESS_SECRET: 'test_access_secret_at_least_32_chars_01',
      JWT_REFRESH_SECRET: 'test_refresh_secret_at_least_32_chars_02',
    });
    app = await buildApp({
      config,
      repo: new InMemoryTestRepository(),
      storage: new LocalFsStorageAdapter(tmpDir),
    });
  });

  afterAll(async () => {
    await app.close();
    await fs.rm(tmpDir, { recursive: true, force: true });
  });

  it('responds 200 OK on /health', async () => {
    const res = await app.inject({ method: 'GET', url: '/health' });
    expect(res.statusCode).toBe(200);
    const body = res.json();
    expect(body.status).toBe('ok');
    expect(body.checks.database.ok).toBe(true);
    expect(body.checks.storage.ok).toBe(true);
  });

  it('supports JWT registration, login, token rotation, document CRUD, and SHA-256 deduplicated asset upload', async () => {
    // 1. Register
    const reg = await app.inject({
      method: 'POST',
      url: '/api/v1/auth/register',
      payload: {
        email: 'architect@smartnotes.dev',
        password: 'SuperSecurePassword123',
        display_name: 'Pad 8 Pro User',
        preferred_locale: 'ro',
      },
    });
    expect(reg.statusCode).toBe(201);
    const { access_token, refresh_token } = reg.json();
    expect(access_token).toBeTruthy();

    // 2. Fetch /me
    const me = await app.inject({
      method: 'GET',
      url: '/api/v1/auth/me',
      headers: { authorization: `Bearer ${access_token}` },
    });
    expect(me.statusCode).toBe(200);
    expect(me.json().preferred_locale).toBe('ro');

    // 3. Rotate refresh token & confirm replay is rejected
    const rotated = await app.inject({
      method: 'POST',
      url: '/api/v1/auth/refresh',
      payload: { refresh_token },
    });
    expect(rotated.statusCode).toBe(200);
    const replay = await app.inject({
      method: 'POST',
      url: '/api/v1/auth/refresh',
      payload: { refresh_token },
    });
    expect(replay.statusCode).toBe(401);

    // 4. Create notebook (with 3 pages) and endless sketch canvas
    const nb = await app.inject({
      method: 'POST',
      url: '/api/v1/documents',
      headers: { authorization: `Bearer ${access_token}` },
      payload: {
        title: 'Physics Mechanics Notes',
        mode: 'notebook',
        default_template: 'grid',
        initial_page_count: 3,
      },
    });
    expect(nb.statusCode).toBe(201);
    expect(nb.json().pages).toHaveLength(3);

    const sketch = await app.inject({
      method: 'POST',
      url: '/api/v1/documents',
      headers: { authorization: `Bearer ${access_token}` },
      payload: {
        title: 'System Architecture Endless Board',
        mode: 'sketch',
      },
    });
    expect(sketch.statusCode).toBe(201);
    expect(sketch.json().pages).toHaveLength(0);

    // 5. Upload identical PDF bytes twice -> second upload must deduplicate via SHA-256
    const samplePdf = Buffer.from('%PDF-1.7\n1 0 obj << /Type /Catalog >> endobj\n%%EOF\n');
    const boundary = '----SmartNotesBoundary';
    const buildMultipart = (filename: string) =>
      Buffer.concat([
        Buffer.from(
          `--${boundary}\r\nContent-Disposition: form-data; name="file"; filename="${filename}"\r\nContent-Type: application/pdf\r\n\r\n`,
        ),
        samplePdf,
        Buffer.from(`\r\n--${boundary}--\r\n`),
      ]);

    const upload1 = await app.inject({
      method: 'POST',
      url: '/api/v1/assets/upload',
      headers: {
        authorization: `Bearer ${access_token}`,
        'content-type': `multipart/form-data; boundary=${boundary}`,
      },
      payload: buildMultipart('lecture1.pdf'),
    });
    expect(upload1.statusCode).toBe(201);
    expect(upload1.json().deduplicated).toBe(false);
    expect(upload1.json().blob.ref_count).toBe(1);

    const upload2 = await app.inject({
      method: 'POST',
      url: '/api/v1/assets/upload',
      headers: {
        authorization: `Bearer ${access_token}`,
        'content-type': `multipart/form-data; boundary=${boundary}`,
      },
      payload: buildMultipart('lecture1_copy.pdf'),
    });
    expect(upload2.statusCode).toBe(201);
    expect(upload2.json().deduplicated).toBe(true);
    expect(upload2.json().blob.ref_count).toBe(2);
    expect(upload2.json().blob.sha256).toBe(upload1.json().blob.sha256);

    // 6. Download asset back and verify exact binary match
    const download = await app.inject({
      method: 'GET',
      url: `/api/v1/assets/${upload1.json().asset.id}/download`,
      headers: { authorization: `Bearer ${access_token}` },
    });
    expect(download.statusCode).toBe(200);
    expect(download.rawPayload.equals(samplePdf)).toBe(true);
  });

  it('includes complete PostgreSQL + pgvector initial migration SQL', async () => {
    const sqlPath = path.resolve(
      process.cwd(),
      'src/db/migrations/001_initial_schema.sql',
    );
    const sql = await fs.readFile(sqlPath, 'utf8');
    expect(sql).toContain('CREATE EXTENSION IF NOT EXISTS vector');
    expect(sql).toContain('CREATE TABLE IF NOT EXISTS binary_blobs');
    expect(sql).toContain('CREATE TABLE IF NOT EXISTS document_crdt_snapshots');
    expect(sql).toContain('CREATE TABLE IF NOT EXISTS semantic_blocks');
    expect(sql).toContain('embedding vector(1536)');
  });
});
