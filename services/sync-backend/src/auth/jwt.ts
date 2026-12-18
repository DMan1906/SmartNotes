import crypto from 'node:crypto';
import type { FastifyReply, FastifyRequest } from 'fastify';
import { SignJWT, jwtVerify } from 'jose';
import type { AppConfig } from '../config.js';

export interface AuthTokenPayload {
  sub: string;
  email: string;
  type: 'access' | 'refresh';
}

declare module 'fastify' {
  interface FastifyRequest {
    authUser?: {
      id: string;
      email: string;
    };
  }
}

export function hashToken(token: string): string {
  return crypto.createHash('sha256').update(token).digest('hex');
}

export class JwtService {
  private readonly accessKey: Uint8Array;
  private readonly refreshKey: Uint8Array;

  constructor(private readonly config: AppConfig) {
    this.accessKey = new TextEncoder().encode(config.JWT_ACCESS_SECRET);
    this.refreshKey = new TextEncoder().encode(config.JWT_REFRESH_SECRET);
  }

  async signAccessToken(userId: string, email: string): Promise<string> {
    return new SignJWT({ email, type: 'access' })
      .setProtectedHeader({ alg: 'HS256' })
      .setSubject(userId)
      .setIssuedAt()
      .setExpirationTime(`${this.config.JWT_ACCESS_TTL_SECONDS}s`)
      .sign(this.accessKey);
  }

  async signRefreshToken(userId: string, email: string): Promise<{ token: string; expiresAt: Date }> {
    const expiresAt = new Date(Date.now() + this.config.JWT_REFRESH_TTL_SECONDS * 1000);
    const token = await new SignJWT({ email, type: 'refresh', jti: crypto.randomUUID() })
      .setProtectedHeader({ alg: 'HS256' })
      .setSubject(userId)
      .setIssuedAt()
      .setExpirationTime(`${this.config.JWT_REFRESH_TTL_SECONDS}s`)
      .sign(this.refreshKey);
    return { token, expiresAt };
  }

  async verifyAccessToken(token: string): Promise<AuthTokenPayload> {
    const { payload } = await jwtVerify(token, this.accessKey);
    if (!payload.sub || typeof payload.email !== 'string' || payload.type !== 'access') {
      throw new Error('Invalid access token payload');
    }
    return { sub: payload.sub, email: payload.email, type: 'access' };
  }

  async verifyRefreshToken(token: string): Promise<AuthTokenPayload> {
    const { payload } = await jwtVerify(token, this.refreshKey);
    if (!payload.sub || typeof payload.email !== 'string' || payload.type !== 'refresh') {
      throw new Error('Invalid refresh token payload');
    }
    return { sub: payload.sub, email: payload.email, type: 'refresh' };
  }

  createAuthPreHandler() {
    return async (request: FastifyRequest, reply: FastifyReply): Promise<void> => {
      const header = request.headers.authorization;
      if (!header || !header.startsWith('Bearer ')) {
        reply.code(401).send({ error: 'Missing or invalid Authorization header' });
        return;
      }
      const token = header.slice('Bearer '.length).trim();
      try {
        const verified = await this.verifyAccessToken(token);
        request.authUser = { id: verified.sub, email: verified.email };
      } catch {
        reply.code(401).send({ error: 'Invalid or expired access token' });
      }
    };
  }
}
