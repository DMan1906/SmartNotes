import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import type { JwtService } from '../auth/jwt.js';
import type { PairingHub } from '../sync/pairingHub.js';

const CreatePairBodySchema = z.object({
  document_id: z.string().min(1),
  ttl_minutes: z.number().int().min(5).max(480).optional().default(120),
});

const JoinPairBodySchema = z.object({
  pairing_code: z.string().regex(/^\d{6}$/, 'Expected 6-digit pairing code'),
});

export async function registerPairingRoutes(
  app: FastifyInstance,
  deps: { jwt: JwtService; pairingHub: PairingHub },
): Promise<void> {
  const requireAuth = deps.jwt.createAuthPreHandler();

  app.post('/api/v1/sessions/pair', { preHandler: requireAuth }, async (request, reply) => {
    const parsed = CreatePairBodySchema.safeParse(request.body);
    if (!parsed.success) {
      return reply.code(400).send({ error: 'Invalid pairing session payload' });
    }

    const session = deps.pairingHub.createSession(
      request.authUser!.id,
      parsed.data.document_id,
      parsed.data.ttl_minutes,
    );

    return reply.code(201).send({
      session_id: session.id,
      document_id: session.documentId,
      pairing_code: session.pairingCode,
      qr_payload: `smartnotes://pair?session=${session.id}&code=${session.pairingCode}&doc=${session.documentId}`,
      ws_path: `/ws/pair/${session.id}`,
      expires_at: session.expiresAt.toISOString(),
    });
  });

  app.post('/api/v1/sessions/pair/join', { preHandler: requireAuth }, async (request, reply) => {
    const parsed = JoinPairBodySchema.safeParse(request.body);
    if (!parsed.success) {
      return reply.code(400).send({ error: 'Invalid 6-digit pairing code' });
    }
    const session = deps.pairingHub.findByCode(parsed.data.pairing_code);
    if (!session) {
      return reply.code(404).send({ error: 'Pairing session not found or expired' });
    }

    return reply.send({
      session_id: session.id,
      document_id: session.documentId,
      ws_path: `/ws/pair/${session.id}`,
      sync_ws_path: `/ws/sync/${session.documentId}`,
      expires_at: session.expiresAt.toISOString(),
    });
  });
}
