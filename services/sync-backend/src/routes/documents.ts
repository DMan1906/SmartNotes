import {
  CreateDocumentRequestSchema,
  DocumentModeSchema,
  UpdateDocumentRequestSchema,
} from '@smart-notes/shared-schema';
import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import type { JwtService } from '../auth/jwt.js';
import type { DataRepository } from '../db/repository.js';

const ListQuerySchema = z.object({
  mode: DocumentModeSchema.optional(),
  include_archived: z
    .enum(['true', 'false'])
    .optional()
    .transform((v) => v === 'true'),
});

const IdParamSchema = z.object({
  id: z.string().uuid(),
});

export async function registerDocumentRoutes(
  app: FastifyInstance,
  deps: { repo: DataRepository; jwt: JwtService },
): Promise<void> {
  const requireAuth = deps.jwt.createAuthPreHandler();

  app.get('/api/v1/documents', { preHandler: requireAuth }, async (request, reply) => {
    const parsed = ListQuerySchema.safeParse(request.query);
    if (!parsed.success) {
      return reply.code(400).send({ error: 'Invalid query parameters' });
    }
    const docs = await deps.repo.listDocuments(request.authUser!.id, {
      mode: parsed.data.mode,
      includeArchived: parsed.data.include_archived,
    });
    return reply.send({ documents: docs });
  });

  app.post('/api/v1/documents', { preHandler: requireAuth }, async (request, reply) => {
    const parsed = CreateDocumentRequestSchema.safeParse(request.body);
    if (!parsed.success) {
      return reply.code(400).send({ error: 'Invalid document payload', details: parsed.error.flatten() });
    }
    const created = await deps.repo.createDocument({
      ownerId: request.authUser!.id,
      title: parsed.data.title,
      mode: parsed.data.mode,
      defaultTemplate: parsed.data.default_template,
      initialPageCount: parsed.data.initial_page_count,
    });
    return reply.code(201).send(created);
  });

  app.get('/api/v1/documents/:id', { preHandler: requireAuth }, async (request, reply) => {
    const params = IdParamSchema.safeParse(request.params);
    if (!params.success) {
      return reply.code(400).send({ error: 'Invalid document id' });
    }
    const found = await deps.repo.getDocumentById(params.data.id, request.authUser!.id);
    if (!found) {
      return reply.code(404).send({ error: 'Document not found' });
    }
    return reply.send(found);
  });

  app.patch('/api/v1/documents/:id', { preHandler: requireAuth }, async (request, reply) => {
    const params = IdParamSchema.safeParse(request.params);
    const body = UpdateDocumentRequestSchema.safeParse(request.body);
    if (!params.success || !body.success) {
      return reply.code(400).send({ error: 'Invalid update request' });
    }
    const updated = await deps.repo.updateDocument(params.data.id, request.authUser!.id, {
      title: body.data.title,
      defaultTemplate: body.data.default_template,
      isArchived: body.data.is_archived,
    });
    if (!updated) {
      return reply.code(404).send({ error: 'Document not found' });
    }
    return reply.send({ document: updated });
  });

  app.delete('/api/v1/documents/:id', { preHandler: requireAuth }, async (request, reply) => {
    const params = IdParamSchema.safeParse(request.params);
    if (!params.success) {
      return reply.code(400).send({ error: 'Invalid document id' });
    }
    const deleted = await deps.repo.deleteDocument(params.data.id, request.authUser!.id);
    if (!deleted) {
      return reply.code(404).send({ error: 'Document not found' });
    }
    return reply.code(204).send();
  });
}
