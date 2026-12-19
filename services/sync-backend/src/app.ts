import cors from '@fastify/cors';
import multipart from '@fastify/multipart';
import Fastify, { type FastifyInstance } from 'fastify';
import { JwtService } from './auth/jwt.js';
import type { AppConfig } from './config.js';
import type { DataRepository } from './db/repository.js';
import { registerAiGatewayRoutes } from './routes/ai.js';
import { registerAssetRoutes } from './routes/assets.js';
import { registerAuthRoutes } from './routes/auth.js';
import { registerDocumentRoutes } from './routes/documents.js';
import { registerHealthRoutes } from './routes/health.js';
import { registerPairingRoutes } from './routes/pairing.js';
import type { BinaryStorageAdapter } from './storage/adapter.js';
import { PairingHub } from './sync/pairingHub.js';
import { attachWebSocketGateway } from './sync/wsGateway.js';
import {
  InMemoryCrdtStore,
  YjsRoomManager,
  type CrdtPersistenceStore,
} from './sync/yjsRoomManager.js';

export interface BuildAppOptions {
  config: AppConfig;
  repo: DataRepository;
  storage: BinaryStorageAdapter;
  crdtStore?: CrdtPersistenceStore;
  pingRedis?: () => Promise<boolean>;
  onDocumentIdleDirty?: (documentId: string) => void;
}

export async function buildApp(opts: BuildAppOptions): Promise<FastifyInstance> {
  const app = Fastify({
    trustProxy: true, // Honors X-Forwarded-Proto / X-Forwarded-For behind Traefik / Dokploy SSL
    logger:
      opts.config.NODE_ENV === 'test'
        ? false
        : {
            level: opts.config.LOG_LEVEL,
          },
  });

  const allowedOrigins = opts.config.CORS_ORIGIN
    .split(',')
    .map((o) => o.trim())
    .filter(Boolean);

  await app.register(cors, {
    origin: allowedOrigins.includes('*') ? true : allowedOrigins,
    credentials: true,
    methods: ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS'],
  });

  await app.register(multipart, {
    limits: {
      fileSize: 100 * 1024 * 1024, // 100 MB per binary upload
      files: 1,
    },
  });

  const jwt = new JwtService(opts.config);
  const pairingHub = new PairingHub();
  const yjsRooms = new YjsRoomManager(
    opts.crdtStore ?? new InMemoryCrdtStore(),
    opts.onDocumentIdleDirty
      ? (docId) => opts.onDocumentIdleDirty?.(docId)
      : undefined,
  );

  await registerHealthRoutes(app, {
    repo: opts.repo,
    storage: opts.storage,
    pingRedis: opts.pingRedis,
  });
  await registerAuthRoutes(app, { repo: opts.repo, jwt });
  await registerDocumentRoutes(app, { repo: opts.repo, jwt });
  await registerAssetRoutes(app, { repo: opts.repo, storage: opts.storage, jwt });
  await registerPairingRoutes(app, { jwt, pairingHub });
  await registerAiGatewayRoutes(app, { jwt, config: opts.config });

  const wss = attachWebSocketGateway(app.server, { jwt, yjsRooms, pairingHub });
  app.addHook('onClose', async () => {
    yjsRooms.closeAll();
    wss.close();
  });

  return app;
}
