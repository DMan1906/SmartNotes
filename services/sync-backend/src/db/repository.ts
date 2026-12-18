import type { AssetKind, DocumentMode, Locale, PageTemplate } from '@smart-notes/shared-schema';
import type pg from 'pg';

export interface UserRecord {
  id: string;
  email: string;
  password_hash: string;
  display_name: string;
  preferred_locale: Locale;
  created_at: string;
  updated_at: string;
}

export interface RefreshTokenRecord {
  id: string;
  user_id: string;
  token_hash: string;
  device_name: string;
  expires_at: string;
  revoked_at: string | null;
}

export interface DocumentRecord {
  id: string;
  owner_id: string;
  title: string;
  mode: DocumentMode;
  default_template: PageTemplate;
  is_archived: boolean;
  created_at: string;
  updated_at: string;
}

export interface DocumentPageRecord {
  id: string;
  document_id: string;
  page_index: number;
  width_pt: number;
  height_pt: number;
  template: PageTemplate;
  margin_left_ratio: number;
  margin_right_ratio: number;
  source_asset_id: string | null;
  source_page_number: number | null;
}

export interface BinaryBlobRecord {
  sha256: string;
  storage_key: string;
  mime_type: string;
  byte_size: number;
  ref_count: number;
  created_at: string;
}

export interface UserAssetRecord {
  id: string;
  user_id: string;
  blob_sha256: string;
  original_filename: string;
  asset_kind: AssetKind;
  metadata: Record<string, unknown>;
  created_at: string;
}

export interface DataRepository {
  ping(): Promise<boolean>;

  // Users & Auth
  createUser(input: {
    email: string;
    passwordHash: string;
    displayName: string;
    preferredLocale: Locale;
  }): Promise<UserRecord>;
  findUserByEmail(email: string): Promise<UserRecord | null>;
  findUserById(id: string): Promise<UserRecord | null>;
  storeRefreshToken(input: {
    userId: string;
    tokenHash: string;
    deviceName: string;
    expiresAt: Date;
  }): Promise<RefreshTokenRecord>;
  findActiveRefreshToken(tokenHash: string): Promise<RefreshTokenRecord | null>;
  revokeRefreshToken(tokenHash: string): Promise<void>;

  // Documents
  listDocuments(
    ownerId: string,
    opts?: { mode?: DocumentMode; includeArchived?: boolean },
  ): Promise<DocumentRecord[]>;
  createDocument(input: {
    ownerId: string;
    title: string;
    mode: DocumentMode;
    defaultTemplate: PageTemplate;
    initialPageCount: number;
  }): Promise<{ document: DocumentRecord; pages: DocumentPageRecord[] }>;
  getDocumentById(
    id: string,
    ownerId: string,
  ): Promise<{ document: DocumentRecord; pages: DocumentPageRecord[] } | null>;
  updateDocument(
    id: string,
    ownerId: string,
    patch: { title?: string; defaultTemplate?: PageTemplate; isArchived?: boolean },
  ): Promise<DocumentRecord | null>;
  deleteDocument(id: string, ownerId: string): Promise<boolean>;

  // Deduplicated Binary Blobs & User Assets
  findBlobBySha256(sha256: string): Promise<BinaryBlobRecord | null>;
  upsertBlobAndCreateAsset(input: {
    userId: string;
    sha256: string;
    storageKey: string;
    mimeType: string;
    byteSize: number;
    originalFilename: string;
    assetKind: AssetKind;
    metadata?: Record<string, unknown>;
  }): Promise<{ asset: UserAssetRecord; blob: BinaryBlobRecord; deduplicated: boolean }>;
  getUserAssetById(
    assetId: string,
    userId: string,
  ): Promise<{ asset: UserAssetRecord; blob: BinaryBlobRecord } | null>;
}

export class PostgresRepository implements DataRepository {
  constructor(private readonly pool: pg.Pool) {}

  async ping(): Promise<boolean> {
    await this.pool.query('SELECT 1');
    return true;
  }

  async createUser(input: {
    email: string;
    passwordHash: string;
    displayName: string;
    preferredLocale: Locale;
  }): Promise<UserRecord> {
    const res = await this.pool.query<UserRecord>(
      `INSERT INTO users (email, password_hash, display_name, preferred_locale)
       VALUES ($1, $2, $3, $4)
       RETURNING id, email, password_hash, display_name, preferred_locale,
                 created_at::text, updated_at::text`,
      [input.email.toLowerCase(), input.passwordHash, input.displayName, input.preferredLocale],
    );
    return res.rows[0];
  }

  async findUserByEmail(email: string): Promise<UserRecord | null> {
    const res = await this.pool.query<UserRecord>(
      `SELECT id, email, password_hash, display_name, preferred_locale,
              created_at::text, updated_at::text
       FROM users WHERE email = $1`,
      [email.toLowerCase()],
    );
    return res.rows[0] ?? null;
  }

  async findUserById(id: string): Promise<UserRecord | null> {
    const res = await this.pool.query<UserRecord>(
      `SELECT id, email, password_hash, display_name, preferred_locale,
              created_at::text, updated_at::text
       FROM users WHERE id = $1`,
      [id],
    );
    return res.rows[0] ?? null;
  }

  async storeRefreshToken(input: {
    userId: string;
    tokenHash: string;
    deviceName: string;
    expiresAt: Date;
  }): Promise<RefreshTokenRecord> {
    const res = await this.pool.query<RefreshTokenRecord>(
      `INSERT INTO refresh_tokens (user_id, token_hash, device_name, expires_at)
       VALUES ($1, $2, $3, $4)
       RETURNING id, user_id, token_hash, device_name, expires_at::text, revoked_at::text`,
      [input.userId, input.tokenHash, input.deviceName, input.expiresAt.toISOString()],
    );
    return res.rows[0];
  }

  async findActiveRefreshToken(tokenHash: string): Promise<RefreshTokenRecord | null> {
    const res = await this.pool.query<RefreshTokenRecord>(
      `SELECT id, user_id, token_hash, device_name, expires_at::text, revoked_at::text
       FROM refresh_tokens
       WHERE token_hash = $1 AND revoked_at IS NULL AND expires_at > NOW()`,
      [tokenHash],
    );
    return res.rows[0] ?? null;
  }

  async revokeRefreshToken(tokenHash: string): Promise<void> {
    await this.pool.query(
      'UPDATE refresh_tokens SET revoked_at = NOW() WHERE token_hash = $1 AND revoked_at IS NULL',
      [tokenHash],
    );
  }

  async listDocuments(
    ownerId: string,
    opts?: { mode?: DocumentMode; includeArchived?: boolean },
  ): Promise<DocumentRecord[]> {
    const conditions = ['owner_id = $1'];
    const params: unknown[] = [ownerId];

    if (!opts?.includeArchived) {
      conditions.push('is_archived = FALSE');
    }
    if (opts?.mode) {
      params.push(opts.mode);
      conditions.push(`mode = $${params.length}`);
    }

    const res = await this.pool.query<DocumentRecord>(
      `SELECT id, owner_id, title, mode, default_template, is_archived,
              created_at::text, updated_at::text
       FROM documents
       WHERE ${conditions.join(' AND ')}
       ORDER BY updated_at DESC`,
      params,
    );
    return res.rows;
  }

  async createDocument(input: {
    ownerId: string;
    title: string;
    mode: DocumentMode;
    defaultTemplate: PageTemplate;
    initialPageCount: number;
  }): Promise<{ document: DocumentRecord; pages: DocumentPageRecord[] }> {
    const client = await this.pool.connect();
    try {
      await client.query('BEGIN');
      const docRes = await client.query<DocumentRecord>(
        `INSERT INTO documents (owner_id, title, mode, default_template)
         VALUES ($1, $2, $3, $4)
         RETURNING id, owner_id, title, mode, default_template, is_archived,
                   created_at::text, updated_at::text`,
        [input.ownerId, input.title, input.mode, input.defaultTemplate],
      );
      const doc = docRes.rows[0];
      const pages: DocumentPageRecord[] = [];

      if (input.mode === 'notebook') {
        for (let i = 0; i < input.initialPageCount; i++) {
          const pageRes = await client.query<DocumentPageRecord>(
            `INSERT INTO document_pages (document_id, page_index, template)
             VALUES ($1, $2, $3)
             RETURNING id, document_id, page_index, width_pt, height_pt, template,
                       margin_left_ratio, margin_right_ratio, source_asset_id, source_page_number`,
            [doc.id, i, input.defaultTemplate],
          );
          pages.push(pageRes.rows[0]);
        }
      }

      await client.query('COMMIT');
      return { document: doc, pages };
    } catch (err) {
      await client.query('ROLLBACK');
      throw err;
    } finally {
      client.release();
    }
  }

  async getDocumentById(
    id: string,
    ownerId: string,
  ): Promise<{ document: DocumentRecord; pages: DocumentPageRecord[] } | null> {
    const docRes = await this.pool.query<DocumentRecord>(
      `SELECT id, owner_id, title, mode, default_template, is_archived,
              created_at::text, updated_at::text
       FROM documents WHERE id = $1 AND owner_id = $2`,
      [id, ownerId],
    );
    const doc = docRes.rows[0];
    if (!doc) {
      return null;
    }
    const pagesRes = await this.pool.query<DocumentPageRecord>(
      `SELECT id, document_id, page_index, width_pt, height_pt, template,
              margin_left_ratio, margin_right_ratio, source_asset_id, source_page_number
       FROM document_pages WHERE document_id = $1 ORDER BY page_index ASC`,
      [doc.id],
    );
    return { document: doc, pages: pagesRes.rows };
  }

  async updateDocument(
    id: string,
    ownerId: string,
    patch: { title?: string; defaultTemplate?: PageTemplate; isArchived?: boolean },
  ): Promise<DocumentRecord | null> {
    const fields: string[] = [];
    const params: unknown[] = [];

    if (patch.title !== undefined) {
      params.push(patch.title);
      fields.push(`title = $${params.length}`);
    }
    if (patch.defaultTemplate !== undefined) {
      params.push(patch.defaultTemplate);
      fields.push(`default_template = $${params.length}`);
    }
    if (patch.isArchived !== undefined) {
      params.push(patch.isArchived);
      fields.push(`is_archived = $${params.length}`);
    }
    if (fields.length === 0) {
      const existing = await this.getDocumentById(id, ownerId);
      return existing?.document ?? null;
    }

    fields.push('updated_at = NOW()');
    params.push(id, ownerId);

    const res = await this.pool.query<DocumentRecord>(
      `UPDATE documents
       SET ${fields.join(', ')}
       WHERE id = $${params.length - 1} AND owner_id = $${params.length}
       RETURNING id, owner_id, title, mode, default_template, is_archived,
                 created_at::text, updated_at::text`,
      params,
    );
    return res.rows[0] ?? null;
  }

  async deleteDocument(id: string, ownerId: string): Promise<boolean> {
    const res = await this.pool.query(
      'DELETE FROM documents WHERE id = $1 AND owner_id = $2',
      [id, ownerId],
    );
    return (res.rowCount ?? 0) > 0;
  }

  async findBlobBySha256(sha256: string): Promise<BinaryBlobRecord | null> {
    const res = await this.pool.query<BinaryBlobRecord>(
      `SELECT sha256, storage_key, mime_type, byte_size::int AS byte_size, ref_count, created_at::text
       FROM binary_blobs WHERE sha256 = $1`,
      [sha256],
    );
    return res.rows[0] ?? null;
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
    const client = await this.pool.connect();
    try {
      await client.query('BEGIN');
      const existing = await client.query<BinaryBlobRecord>(
        `SELECT sha256, storage_key, mime_type, byte_size::int AS byte_size, ref_count, created_at::text
         FROM binary_blobs WHERE sha256 = $1 FOR UPDATE`,
        [input.sha256],
      );

      let blob: BinaryBlobRecord;
      let deduplicated = false;
      if (existing.rows[0]) {
        deduplicated = true;
        const updated = await client.query<BinaryBlobRecord>(
          `UPDATE binary_blobs SET ref_count = ref_count + 1
           WHERE sha256 = $1
           RETURNING sha256, storage_key, mime_type, byte_size::int AS byte_size, ref_count, created_at::text`,
          [input.sha256],
        );
        blob = updated.rows[0];
      } else {
        const inserted = await client.query<BinaryBlobRecord>(
          `INSERT INTO binary_blobs (sha256, storage_key, mime_type, byte_size, ref_count)
           VALUES ($1, $2, $3, $4, 1)
           RETURNING sha256, storage_key, mime_type, byte_size::int AS byte_size, ref_count, created_at::text`,
          [input.sha256, input.storageKey, input.mimeType, input.byteSize],
        );
        blob = inserted.rows[0];
      }

      const assetRes = await client.query<UserAssetRecord>(
        `INSERT INTO user_assets (user_id, blob_sha256, original_filename, asset_kind, metadata)
         VALUES ($1, $2, $3, $4, $5::jsonb)
         RETURNING id, user_id, blob_sha256, original_filename, asset_kind, metadata, created_at::text`,
        [
          input.userId,
          input.sha256,
          input.originalFilename,
          input.assetKind,
          JSON.stringify(input.metadata ?? {}),
        ],
      );

      await client.query('COMMIT');
      return { asset: assetRes.rows[0], blob, deduplicated };
    } catch (err) {
      await client.query('ROLLBACK');
      throw err;
    } finally {
      client.release();
    }
  }

  async getUserAssetById(
    assetId: string,
    userId: string,
  ): Promise<{ asset: UserAssetRecord; blob: BinaryBlobRecord } | null> {
    const res = await this.pool.query(
      `SELECT a.id, a.user_id, a.blob_sha256, a.original_filename, a.asset_kind, a.metadata,
              a.created_at::text AS asset_created_at,
              b.sha256, b.storage_key, b.mime_type, b.byte_size::int AS byte_size,
              b.ref_count, b.created_at::text AS blob_created_at
       FROM user_assets a
       JOIN binary_blobs b ON b.sha256 = a.blob_sha256
       WHERE a.id = $1 AND a.user_id = $2`,
      [assetId, userId],
    );
    const row = res.rows[0];
    if (!row) return null;
    return {
      asset: {
        id: row.id,
        user_id: row.user_id,
        blob_sha256: row.blob_sha256,
        original_filename: row.original_filename,
        asset_kind: row.asset_kind,
        metadata: row.metadata,
        created_at: row.asset_created_at,
      },
      blob: {
        sha256: row.sha256,
        storage_key: row.storage_key,
        mime_type: row.mime_type,
        byte_size: row.byte_size,
        ref_count: row.ref_count,
        created_at: row.blob_created_at,
      },
    };
  }
}
