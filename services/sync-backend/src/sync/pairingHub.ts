import crypto from 'node:crypto';
import {
  PairingMessageSchema,
  type PairingDeviceRole,
  type PairingMessage,
} from '@smart-notes/shared-schema';
import type { WebSocket } from 'ws';

export interface PairingSessionRecord {
  id: string;
  hostUserId: string;
  documentId: string;
  pairingCode: string;
  expiresAt: Date;
  createdAt: Date;
}

interface ConnectedPeer {
  socket: WebSocket;
  role: PairingDeviceRole;
  userId: string;
  deviceId: string;
}

/**
 * Multi-device Live Pairing Hub connecting:
 * - Tablet (Xiaomi Pad 8 Pro host)
 * - Companion Dock (Phone: color/brush/layers/undo/redo + Instant Camera Drop)
 * - Live Mirror (Desktop/Laptop: real-time viewport/delta stream + 2s fade-out Laser Pointer)
 */
export class PairingHub {
  private readonly sessionsById = new Map<string, PairingSessionRecord>();
  private readonly sessionsByCode = new Map<string, PairingSessionRecord>();
  private readonly peersBySession = new Map<string, Set<ConnectedPeer>>();

  createSession(hostUserId: string, documentId: string, ttlMinutes = 120): PairingSessionRecord {
    const id = crypto.randomUUID();
    let code = this.generateSixDigitCode();
    while (this.sessionsByCode.has(code)) {
      code = this.generateSixDigitCode();
    }
    const now = new Date();
    const record: PairingSessionRecord = {
      id,
      hostUserId,
      documentId,
      pairingCode: code,
      createdAt: now,
      expiresAt: new Date(now.getTime() + ttlMinutes * 60_000),
    };
    this.sessionsById.set(id, record);
    this.sessionsByCode.set(code, record);
    this.peersBySession.set(id, new Set());
    return record;
  }

  findByCode(code: string): PairingSessionRecord | null {
    const session = this.sessionsByCode.get(code.trim());
    if (!session) return null;
    if (session.expiresAt.getTime() <= Date.now()) {
      this.sessionsByCode.delete(code.trim());
      this.sessionsById.delete(session.id);
      return null;
    }
    return session;
  }

  findById(sessionId: string): PairingSessionRecord | null {
    const session = this.sessionsById.get(sessionId);
    if (!session) return null;
    if (session.expiresAt.getTime() <= Date.now()) {
      this.sessionsById.delete(sessionId);
      this.sessionsByCode.delete(session.pairingCode);
      return null;
    }
    return session;
  }

  attachPeer(
    sessionId: string,
    socket: WebSocket,
    role: PairingDeviceRole,
    userId: string,
  ): boolean {
    const session = this.findById(sessionId);
    if (!session) return false;

    const peerSet = this.peersBySession.get(sessionId) ?? new Set<ConnectedPeer>();
    this.peersBySession.set(sessionId, peerSet);

    const peer: ConnectedPeer = {
      socket,
      role,
      userId,
      deviceId: crypto.randomUUID(),
    };
    peerSet.add(peer);

    this.broadcastRoster(sessionId, peerSet);

    socket.on('message', (raw) => {
      try {
        const text = Buffer.isBuffer(raw) ? raw.toString('utf8') : String(raw);
        const parsedJson = JSON.parse(text);
        const validated = PairingMessageSchema.safeParse(parsedJson);
        if (!validated.success) {
          socket.send(JSON.stringify({ type: 'error', error: 'Invalid pairing message schema' }));
          return;
        }
        this.relayMessage(peerSet, peer, validated.data);
      } catch {
        socket.send(JSON.stringify({ type: 'error', error: 'Malformed JSON payload' }));
      }
    });

    socket.on('close', () => {
      peerSet.delete(peer);
      this.broadcastRoster(sessionId, peerSet);
    });

    return true;
  }

  private relayMessage(
    peerSet: Set<ConnectedPeer>,
    sender: ConnectedPeer,
    message: PairingMessage,
  ): void {
    const envelope = JSON.stringify({
      ...message,
      _sender_role: sender.role,
      _sender_device_id: sender.deviceId,
      _server_ts: Date.now(),
    });
    for (const target of peerSet) {
      if (target !== sender && target.socket.readyState === 1) {
        target.socket.send(envelope);
      }
    }
  }

  private broadcastRoster(sessionId: string, peerSet: Set<ConnectedPeer>): void {
    const devices = [...peerSet].map((p) => ({
      device_id: p.deviceId,
      role: p.role,
    }));
    const companionConnected = devices.some((d) => d.role === 'companion');
    const payload = JSON.stringify({
      type: 'session_roster',
      session_id: sessionId,
      devices,
      auto_hide_tablet_chrome: companionConnected,
    });
    for (const target of peerSet) {
      if (target.socket.readyState === 1) {
        target.socket.send(payload);
      }
    }
  }

  private generateSixDigitCode(): string {
    return crypto.randomInt(100_000, 999_999).toString();
  }
}
