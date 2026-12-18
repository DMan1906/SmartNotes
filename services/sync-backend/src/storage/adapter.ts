import crypto from 'node:crypto';
import fs from 'node:fs/promises';
import path from 'node:path';
import {
  CreateBucketCommand,
  GetObjectCommand,
  HeadBucketCommand,
  HeadObjectCommand,
  PutObjectCommand,
  S3Client,
} from '@aws-sdk/client-s3';
import { getSignedUrl } from '@aws-sdk/s3-request-presigner';
import type { AppConfig } from '../config.js';

export interface BinaryStorageAdapter {
  readonly kind: 's3' | 'local';
  healthCheck(): Promise<boolean>;
  exists(storageKey: string): Promise<boolean>;
  putObject(storageKey: string, data: Buffer, mimeType: string): Promise<void>;
  getObject(storageKey: string): Promise<Buffer>;
  getPresignedUploadUrl(
    storageKey: string,
    mimeType: string,
    expiresInSeconds?: number,
  ): Promise<string | null>;
  getPresignedDownloadUrl(storageKey: string, expiresInSeconds?: number): Promise<string | null>;
}

export function sha256Hex(buffer: Buffer): string {
  return crypto.createHash('sha256').update(buffer).digest('hex');
}

export function storageKeyForSha256(sha256: string): string {
  return `blobs/${sha256.slice(0, 2)}/${sha256}`;
}

/**
 * Production S3-compatible storage adapter (MinIO / AWS S3 / Cloudflare R2).
 */
export class S3StorageAdapter implements BinaryStorageAdapter {
  readonly kind = 's3' as const;
  private readonly client: S3Client;
  private readonly bucket: string;

  constructor(config: AppConfig) {
    this.bucket = config.S3_BUCKET;
    this.client = new S3Client({
      region: config.S3_REGION,
      endpoint: config.S3_ENDPOINT,
      forcePathStyle: config.S3_FORCE_PATH_STYLE,
      credentials: {
        accessKeyId: config.S3_ACCESS_KEY_ID,
        secretAccessKey: config.S3_SECRET_ACCESS_KEY,
      },
    });
  }

  async ensureBucket(): Promise<void> {
    try {
      await this.client.send(new HeadBucketCommand({ Bucket: this.bucket }));
    } catch {
      await this.client.send(new CreateBucketCommand({ Bucket: this.bucket }));
    }
  }

  async healthCheck(): Promise<boolean> {
    await this.client.send(new HeadBucketCommand({ Bucket: this.bucket }));
    return true;
  }

  async exists(storageKey: string): Promise<boolean> {
    try {
      await this.client.send(
        new HeadObjectCommand({ Bucket: this.bucket, Key: storageKey }),
      );
      return true;
    } catch {
      return false;
    }
  }

  async putObject(storageKey: string, data: Buffer, mimeType: string): Promise<void> {
    await this.client.send(
      new PutObjectCommand({
        Bucket: this.bucket,
        Key: storageKey,
        Body: data,
        ContentType: mimeType,
      }),
    );
  }

  async getObject(storageKey: string): Promise<Buffer> {
    const res = await this.client.send(
      new GetObjectCommand({ Bucket: this.bucket, Key: storageKey }),
    );
    if (!res.Body) {
      throw new Error(`Empty body returned for object ${storageKey}`);
    }
    const bytes = await res.Body.transformToByteArray();
    return Buffer.from(bytes);
  }

  async getPresignedUploadUrl(
    storageKey: string,
    mimeType: string,
    expiresInSeconds = 900,
  ): Promise<string> {
    const cmd = new PutObjectCommand({
      Bucket: this.bucket,
      Key: storageKey,
      ContentType: mimeType,
    });
    return getSignedUrl(this.client, cmd, { expiresIn: expiresInSeconds });
  }

  async getPresignedDownloadUrl(
    storageKey: string,
    expiresInSeconds = 900,
  ): Promise<string> {
    const cmd = new GetObjectCommand({ Bucket: this.bucket, Key: storageKey });
    return getSignedUrl(this.client, cmd, { expiresIn: expiresInSeconds });
  }
}

/**
 * Documented local filesystem fallback adapter for offline development & tests.
 * Enabled explicitly via STORAGE_ADAPTER=local in .env.
 */
export class LocalFsStorageAdapter implements BinaryStorageAdapter {
  readonly kind = 'local' as const;

  constructor(private readonly baseDir: string) {}

  private resolvePath(storageKey: string): string {
    const safeKey = path.normalize(storageKey).replace(/^(\.\.[/\\])+/, '');
    return path.join(this.baseDir, safeKey);
  }

  async healthCheck(): Promise<boolean> {
    await fs.mkdir(this.baseDir, { recursive: true });
    return true;
  }

  async exists(storageKey: string): Promise<boolean> {
    try {
      await fs.access(this.resolvePath(storageKey));
      return true;
    } catch {
      return false;
    }
  }

  async putObject(storageKey: string, data: Buffer, _mimeType: string): Promise<void> {
    const target = this.resolvePath(storageKey);
    await fs.mkdir(path.dirname(target), { recursive: true });
    await fs.writeFile(target, data);
  }

  async getObject(storageKey: string): Promise<Buffer> {
    return fs.readFile(this.resolvePath(storageKey));
  }

  async getPresignedUploadUrl(): Promise<null> {
    return null;
  }

  async getPresignedDownloadUrl(): Promise<null> {
    return null;
  }
}

export function createStorageAdapter(config: AppConfig): BinaryStorageAdapter {
  if (config.STORAGE_ADAPTER === 'local') {
    return new LocalFsStorageAdapter(config.LOCAL_STORAGE_DIR);
  }
  return new S3StorageAdapter(config);
}
