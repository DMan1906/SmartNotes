import type { FastifyInstance } from 'fastify';
import type { DataRepository } from '../db/repository.js';
import type { BinaryStorageAdapter } from '../storage/adapter.js';

export interface HealthDependencies {
  repo: DataRepository;
  storage: BinaryStorageAdapter;
  pingRedis?: () => Promise<boolean>;
}

export async function registerHealthRoutes(
  app: FastifyInstance,
  deps: HealthDependencies,
): Promise<void> {
  app.get('/health', async (_request, reply) => {
    const checks: Record<string, { ok: boolean; detail?: string }> = {};

    try {
      await deps.repo.ping();
      checks.database = { ok: true };
    } catch (err) {
      checks.database = { ok: false, detail: err instanceof Error ? err.message : 'db_error' };
    }

    try {
      await deps.storage.healthCheck();
      checks.storage = { ok: true, detail: deps.storage.kind };
    } catch (err) {
      checks.storage = { ok: false, detail: err instanceof Error ? err.message : 'storage_error' };
    }

    if (deps.pingRedis) {
      try {
        const pong = await deps.pingRedis();
        checks.redis = { ok: pong };
      } catch (err) {
        checks.redis = { ok: false, detail: err instanceof Error ? err.message : 'redis_error' };
      }
    } else {
      checks.redis = { ok: true, detail: 'not_configured_in_test' };
    }

    const allHealthy = Object.values(checks).every((c) => c.ok);
    return reply.code(allHealthy ? 200 : 503).send({
      status: allHealthy ? 'ok' : 'degraded',
      service: 'sync-backend',
      timestamp: new Date().toISOString(),
      checks,
    });
  });
}
