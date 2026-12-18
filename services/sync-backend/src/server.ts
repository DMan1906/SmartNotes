import 'dotenv/config';
import { Redis } from 'ioredis';
import { buildApp } from './app.js';
import { loadConfig } from './config.js';
import { createPool, runMigrations } from './db/pool.js';
import { PostgresRepository } from './db/repository.js';
import { createStorageAdapter, S3StorageAdapter } from './storage/adapter.js';
import { PostgresCrdtStore } from './sync/yjsRoomManager.js';

async function start(): Promise<void> {
  const config = loadConfig();
  const pool = createPool(config.DATABASE_URL);
  const redis = new Redis(config.REDIS_URL, {
    maxRetriesPerRequest: 3,
    lazyConnect: true,
  });

  await redis.connect();
  const applied = await runMigrations(pool);
  if (applied.length > 0) {
    console.log(`[sync-backend] Applied DB migrations: ${applied.join(', ')}`);
  }

  const storage = createStorageAdapter(config);
  if (storage instanceof S3StorageAdapter) {
    await storage.ensureBucket();
  }

  const repo = new PostgresRepository(pool);
  const crdtStore = new PostgresCrdtStore(pool);

  const app = await buildApp({
    config,
    repo,
    storage,
    crdtStore,
    pingRedis: async () => (await redis.ping()) === 'PONG',
  });

  const shutdown = async () => {
    await app.close();
    await redis.quit();
    await pool.end();
    process.exit(0);
  };
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);

  await app.listen({
    host: config.SYNC_BACKEND_HOST,
    port: config.SYNC_BACKEND_PORT,
  });
}

start().catch((err) => {
  console.error('[sync-backend] Fatal startup error:', err);
  process.exit(1);
});
