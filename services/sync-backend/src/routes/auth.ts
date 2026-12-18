import { LocaleSchema } from '@smart-notes/shared-schema';
import bcrypt from 'bcryptjs';
import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { hashToken, type JwtService } from '../auth/jwt.js';
import type { DataRepository } from '../db/repository.js';

const RegisterBodySchema = z.object({
  email: z.string().email().max(255),
  password: z.string().min(8).max(128),
  display_name: z.string().trim().min(1).max(120),
  preferred_locale: LocaleSchema.optional().default('ro'),
  device_name: z.string().trim().max(120).optional().default('xiaomi-pad-8-pro'),
});

const LoginBodySchema = z.object({
  email: z.string().email(),
  password: z.string().min(1),
  device_name: z.string().trim().max(120).optional().default('xiaomi-pad-8-pro'),
});

const RefreshBodySchema = z.object({
  refresh_token: z.string().min(16),
  device_name: z.string().trim().max(120).optional().default('xiaomi-pad-8-pro'),
});

export async function registerAuthRoutes(
  app: FastifyInstance,
  deps: { repo: DataRepository; jwt: JwtService },
): Promise<void> {
  const requireAuth = deps.jwt.createAuthPreHandler();

  app.post('/api/v1/auth/register', async (request, reply) => {
    const parsed = RegisterBodySchema.safeParse(request.body);
    if (!parsed.success) {
      return reply.code(400).send({ error: 'Invalid request body', details: parsed.error.flatten() });
    }
    const { email, password, display_name, preferred_locale, device_name } = parsed.data;

    const existing = await deps.repo.findUserByEmail(email);
    if (existing) {
      return reply.code(409).send({ error: 'An account with this email already exists' });
    }

    const passwordHash = await bcrypt.hash(password, 10);
    const user = await deps.repo.createUser({
      email,
      passwordHash,
      displayName: display_name,
      preferredLocale: preferred_locale,
    });

    const accessToken = await deps.jwt.signAccessToken(user.id, user.email);
    const refresh = await deps.jwt.signRefreshToken(user.id, user.email);
    await deps.repo.storeRefreshToken({
      userId: user.id,
      tokenHash: hashToken(refresh.token),
      deviceName: device_name,
      expiresAt: refresh.expiresAt,
    });

    return reply.code(201).send({
      access_token: accessToken,
      refresh_token: refresh.token,
      user: {
        id: user.id,
        email: user.email,
        display_name: user.display_name,
        preferred_locale: user.preferred_locale,
      },
    });
  });

  app.post('/api/v1/auth/login', async (request, reply) => {
    const parsed = LoginBodySchema.safeParse(request.body);
    if (!parsed.success) {
      return reply.code(400).send({ error: 'Invalid credentials payload' });
    }
    const { email, password, device_name } = parsed.data;
    const user = await deps.repo.findUserByEmail(email);
    if (!user) {
      return reply.code(401).send({ error: 'Invalid email or password' });
    }

    const valid = await bcrypt.compare(password, user.password_hash);
    if (!valid) {
      return reply.code(401).send({ error: 'Invalid email or password' });
    }

    const accessToken = await deps.jwt.signAccessToken(user.id, user.email);
    const refresh = await deps.jwt.signRefreshToken(user.id, user.email);
    await deps.repo.storeRefreshToken({
      userId: user.id,
      tokenHash: hashToken(refresh.token),
      deviceName: device_name,
      expiresAt: refresh.expiresAt,
    });

    return reply.send({
      access_token: accessToken,
      refresh_token: refresh.token,
      user: {
        id: user.id,
        email: user.email,
        display_name: user.display_name,
        preferred_locale: user.preferred_locale,
      },
    });
  });

  app.post('/api/v1/auth/refresh', async (request, reply) => {
    const parsed = RefreshBodySchema.safeParse(request.body);
    if (!parsed.success) {
      return reply.code(400).send({ error: 'Missing refresh_token' });
    }
    const { refresh_token, device_name } = parsed.data;

    try {
      const verified = await deps.jwt.verifyRefreshToken(refresh_token);
      const tokenHash = hashToken(refresh_token);
      const active = await deps.repo.findActiveRefreshToken(tokenHash);
      if (!active) {
        return reply.code(401).send({ error: 'Refresh token revoked or expired' });
      }

      await deps.repo.revokeRefreshToken(tokenHash);
      const accessToken = await deps.jwt.signAccessToken(verified.sub, verified.email);
      const nextRefresh = await deps.jwt.signRefreshToken(verified.sub, verified.email);
      await deps.repo.storeRefreshToken({
        userId: verified.sub,
        tokenHash: hashToken(nextRefresh.token),
        deviceName: device_name,
        expiresAt: nextRefresh.expiresAt,
      });

      return reply.send({
        access_token: accessToken,
        refresh_token: nextRefresh.token,
      });
    } catch {
      return reply.code(401).send({ error: 'Invalid refresh token' });
    }
  });

  app.get('/api/v1/auth/me', { preHandler: requireAuth }, async (request, reply) => {
    const user = await deps.repo.findUserById(request.authUser!.id);
    if (!user) {
      return reply.code(404).send({ error: 'User not found' });
    }
    return reply.send({
      id: user.id,
      email: user.email,
      display_name: user.display_name,
      preferred_locale: user.preferred_locale,
      created_at: user.created_at,
    });
  });
}
