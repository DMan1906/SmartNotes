import { AssetKindSchema, type AssetKind } from '@smart-notes/shared-schema';
import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import type { JwtService } from '../auth/jwt.js';
import type { DataRepository } from '../db/repository.js';
import {
  sha256Hex,
  storageKeyForSha256,
  type BinaryStorageAdapter,
} from '../storage/adapter.js';

const PresignBodySchema = z.object({
  sha256: z.string().regex(/^[a-f0-9]{64}$/i, 'Expected 64-char hex SHA-256'),
  original_filename: z.string().min(1).max(255),
  mime_type: z.string().min(1).max(120),
  byte_size: z.number().int().positive(),
  asset_kind: AssetKindSchema,
});

const AssetParamSchema = z.object({
  id: z.string().uuid(),
});

function inferAssetKind(mimeType: string, filename: string): AssetKind {
  const lower = filename.toLowerCase();
  if (mimeType === 'application/pdf' || lower.endsWith('.pdf')) return 'pdf';
  if (
    mimeType === 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' ||
    lower.endsWith('.docx')
  ) {
    return 'docx';
  }
  if (
    mimeType === 'application/vnd.oasis.opendocument.text' ||
    lower.endsWith('.odt')
  ) {
    return 'odt';
  }
  if (mimeType.startsWith('audio/') || /\.(m4a|wav|mp3|ogg|aac)$/.test(lower)) {
    return 'audio';
  }
  return 'image';
}

export async function registerAssetRoutes(
  app: FastifyInstance,
  deps: { repo: DataRepository; storage: BinaryStorageAdapter; jwt: JwtService },
): Promise<void> {
  const requireAuth = deps.jwt.createAuthPreHandler();

  /**
   * Multipart upload with automatic SHA-256 content-addressable deduplication.
   * Identical binaries are written to Object Storage exactly once.
   */
  app.post('/api/v1/assets/upload', { preHandler: requireAuth }, async (request, reply) => {
    const part = await request.file();
    if (!part) {
      return reply.code(400).send({ error: 'Multipart file field is required' });
    }

    const buffer = await part.toBuffer();
    if (buffer.byteLength === 0) {
      return reply.code(400).send({ error: 'Uploaded file cannot be empty' });
    }

    const sha256 = sha256Hex(buffer);
    const storageKey = storageKeyForSha256(sha256);
    const mimeType = part.mimetype || 'application/octet-stream';
    const filename = part.filename || 'untitled.bin';
    const assetKind = inferAssetKind(mimeType, filename);

    const existingBlob = await deps.repo.findBlobBySha256(sha256);
    if (!existingBlob) {
      await deps.storage.putObject(storageKey, buffer, mimeType);
    }

    const result = await deps.repo.upsertBlobAndCreateAsset({
      userId: request.authUser!.id,
      sha256,
      storageKey,
      mimeType,
      byteSize: buffer.byteLength,
      originalFilename: filename,
      assetKind,
    });

    return reply.code(201).send({
      asset: result.asset,
      blob: {
        sha256: result.blob.sha256,
        mime_type: result.blob.mime_type,
        byte_size: result.blob.byte_size,
        ref_count: result.blob.ref_count,
      },
      deduplicated: result.deduplicated,
    });
  });

  /**
   * Pre-check SHA-256 deduplication and return a presigned S3 PUT URL only when
   * the blob does not yet exist in Object Storage.
   */
  app.post('/api/v1/assets/presign-upload', { preHandler: requireAuth }, async (request, reply) => {
    const parsed = PresignBodySchema.safeParse(request.body);
    if (!parsed.success) {
      return reply.code(400).send({ error: 'Invalid presign payload', details: parsed.error.flatten() });
    }
    const sha256 = parsed.data.sha256.toLowerCase();
    const storageKey = storageKeyForSha256(sha256);

    const existing = await deps.repo.findBlobBySha256(sha256);
    if (existing) {
      const created = await deps.repo.upsertBlobAndCreateAsset({
        userId: request.authUser!.id,
        sha256,
        storageKey: existing.storage_key,
        mimeType: existing.mime_type,
        byteSize: existing.byte_size,
        originalFilename: parsed.data.original_filename,
        assetKind: parsed.data.asset_kind,
      });
      return reply.code(200).send({
        deduplicated: true,
        upload_required: false,
        asset: created.asset,
      });
    }

    const presignedUrl = await deps.storage.getPresignedUploadUrl(
      storageKey,
      parsed.data.mime_type,
      900,
    );

    return reply.code(200).send({
      deduplicated: false,
      upload_required: true,
      storage_key: storageKey,
      presigned_put_url: presignedUrl,
      fallback_upload_endpoint: '/api/v1/assets/upload',
    });
  });

  app.get('/api/v1/assets/:id/download', { preHandler: requireAuth }, async (request, reply) => {
    const params = AssetParamSchema.safeParse(request.params);
    if (!params.success) {
      return reply.code(400).send({ error: 'Invalid asset id' });
    }

    const found = await deps.repo.getUserAssetById(params.data.id, request.authUser!.id);
    if (!found) {
      return reply.code(404).send({ error: 'Asset not found' });
    }

    const data = await deps.storage.getObject(found.blob.storage_key);
    reply.header('Content-Type', found.blob.mime_type);
    reply.header('ETag', `"${found.blob.sha256}"`);
    reply.header(
      'Content-Disposition',
      `inline; filename="${found.asset.original_filename.replace(/"/g, '')}"`,
    );
    return reply.send(data);
  });
}
