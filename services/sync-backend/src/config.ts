import { z } from 'zod';

const EnvSchema = z.object({
  NODE_ENV: z.enum(['development', 'test', 'production']).default('development'),
  LOG_LEVEL: z.enum(['fatal', 'error', 'warn', 'info', 'debug', 'trace', 'silent']).default('info'),
  SYNC_BACKEND_HOST: z.string().default('0.0.0.0'),
  SYNC_BACKEND_PORT: z.coerce.number().int().positive().default(4000),
  DATABASE_URL: z
    .string()
    .default('postgresql://smartnotes:smartnotes_dev_password@localhost:5432/smartnotes'),
  REDIS_URL: z.string().default('redis://localhost:6379'),
  STORAGE_ADAPTER: z.enum(['s3', 'local']).default('s3'),
  S3_ENDPOINT: z.string().default('http://localhost:9000'),
  S3_REGION: z.string().default('us-east-1'),
  S3_BUCKET: z.string().default('smart-notes-blobs'),
  S3_ACCESS_KEY_ID: z.string().default('minioadmin'),
  S3_SECRET_ACCESS_KEY: z.string().default('minioadmin_dev_secret'),
  S3_FORCE_PATH_STYLE: z
    .string()
    .optional()
    .transform((v) => v !== 'false'),
  LOCAL_STORAGE_DIR: z.string().default('./.local-blobs'),
  JWT_ACCESS_SECRET: z
    .string()
    .min(16)
    .default('dev_access_secret_replace_in_production_01'),
  JWT_REFRESH_SECRET: z
    .string()
    .min(16)
    .default('dev_refresh_secret_replace_in_production_02'),
  JWT_ACCESS_TTL_SECONDS: z.coerce.number().int().positive().default(900),
  JWT_REFRESH_TTL_SECONDS: z.coerce.number().int().positive().default(2592000),
  CORS_ORIGIN: z.string().default('http://localhost:3000'),
  AI_WORKER_URL: z.string().default('http://localhost:8000'),
});

export type AppConfig = z.infer<typeof EnvSchema>;

/**
 * Supports standard Dokploy env aliases (`CORS_ORIGINS`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `JWT_SECRET`)
 * while preserving 100% backward compatibility with existing environment keys.
 */
export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  const normalized: NodeJS.ProcessEnv = { ...env };
  if (!normalized.CORS_ORIGIN && normalized.CORS_ORIGINS) {
    normalized.CORS_ORIGIN = normalized.CORS_ORIGINS;
  }
  if (!normalized.S3_ACCESS_KEY_ID && normalized.S3_ACCESS_KEY) {
    normalized.S3_ACCESS_KEY_ID = normalized.S3_ACCESS_KEY;
  }
  if (!normalized.S3_SECRET_ACCESS_KEY && normalized.S3_SECRET_KEY) {
    normalized.S3_SECRET_ACCESS_KEY = normalized.S3_SECRET_KEY;
  }
  if (!normalized.JWT_ACCESS_SECRET && normalized.JWT_SECRET) {
    normalized.JWT_ACCESS_SECRET = normalized.JWT_SECRET;
  }
  if (!normalized.JWT_REFRESH_SECRET && normalized.JWT_SECRET) {
    normalized.JWT_REFRESH_SECRET = `${normalized.JWT_SECRET}_refresh`;
  }
  return EnvSchema.parse(normalized);
}
