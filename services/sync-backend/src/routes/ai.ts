import type { FastifyInstance } from 'fastify';
import type { JwtService } from '../auth/jwt.js';
import type { AppConfig } from '../config.js';

/**
 * Authenticated gateway routes forwarding AI Explain, AI Summarize, Math Notes,
 * and Diagram-to-Clean requests from Android Tablet & Companion Web to ai-worker.
 */
export async function registerAiGatewayRoutes(
  app: FastifyInstance,
  deps: { jwt: JwtService; config: AppConfig },
): Promise<void> {
  const requireAuth = deps.jwt.createAuthPreHandler();
  const baseUrl = deps.config.AI_WORKER_URL.replace(/\/$/, '');

  const forwardJson = async (targetPath: string, body: unknown) => {
    const res = await fetch(`${baseUrl}${targetPath}`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(body),
    });
    const text = await res.text();
    let data: unknown = text;
    try {
      data = JSON.parse(text);
    } catch {
      // return raw text on non-JSON error
    }
    return { status: res.status, data };
  };

  for (const route of [
    '/api/v1/ai/explain',
    '/api/v1/ai/summarize',
    '/api/v1/math/evaluate',
    '/api/v1/diagram/clean',
    '/api/v1/canvas/cluster',
    '/api/v1/index/block',
  ]) {
    app.post(route, { preHandler: requireAuth }, async (request, reply) => {
      const result = await forwardJson(route, request.body);
      return reply.code(result.status).send(result.data);
    });
  }
}
