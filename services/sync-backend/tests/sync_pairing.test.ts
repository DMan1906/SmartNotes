import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import WebSocket from 'ws';
import * as Y from 'yjs';
import { buildApp } from '../src/app.js';
import { JwtService } from '../src/auth/jwt.js';
import { loadConfig } from '../src/config.js';
import type { DataRepository } from '../src/db/repository.js';
import { LocalFsStorageAdapter } from '../src/storage/adapter.js';
import {
  frameBinaryMessage,
  WS_MSG_STATE_VECTOR,
  WS_MSG_UPDATE,
} from '../src/sync/yjsRoomManager.js';

function waitForOpen(ws: WebSocket): Promise<void> {
  return new Promise((resolve, reject) => {
    ws.once('open', () => resolve());
    ws.once('error', reject);
  });
}

function waitForJsonMessage(
  ws: WebSocket,
  predicate: (msg: Record<string, unknown>) => boolean,
  timeoutMs = 3000,
): Promise<Record<string, unknown>> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('Timed out waiting for WS JSON message')), timeoutMs);
    const handler = (raw: WebSocket.RawData) => {
      const parsed = JSON.parse(raw.toString()) as Record<string, unknown>;
      if (predicate(parsed)) {
        clearTimeout(timer);
        ws.off('message', handler);
        resolve(parsed);
      }
    };
    ws.on('message', handler);
  });
}

describe('Phase 3: Yjs CRDT Offline Delta Sync & 2-Device Live Pairing', () => {
  let tmpDir: string;
  let baseUrl: string;
  let wsBaseUrl: string;
  let accessToken: string;
  let app: Awaited<ReturnType<typeof buildApp>>;

  beforeAll(async () => {
    tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'smart-notes-phase3-'));
    const config = loadConfig({
      NODE_ENV: 'test',
      STORAGE_ADAPTER: 'local',
      LOCAL_STORAGE_DIR: tmpDir,
      JWT_ACCESS_SECRET: 'phase3_access_secret_min_32_chars_001',
      JWT_REFRESH_SECRET: 'phase3_refresh_secret_min_32_chars_002',
    });

    // Minimal repository mock solely to satisfy buildApp dependencies for WS tests
    const stubRepo = { ping: async () => true } as unknown as DataRepository;
    app = await buildApp({
      config,
      repo: stubRepo,
      storage: new LocalFsStorageAdapter(tmpDir),
    });

    const address = await app.listen({ host: '127.0.0.1', port: 0 });
    baseUrl = address;
    wsBaseUrl = address.replace(/^http/, 'ws');

    const jwt = new JwtService(config);
    accessToken = await jwt.signAccessToken('00000000-0000-0000-0000-000000000001', 'pad8pro@smartnotes.dev');
  });

  afterAll(async () => {
    await app.close();
    await fs.rm(tmpDir, { recursive: true, force: true });
  });

  it('merges concurrent offline Yjs CRDT edits conflict-free upon reconnect', async () => {
    const docId = 'doc_offline_merge_test';

    // Two devices edit offline without any connection
    const tabletDoc = new Y.Doc();
    const webDoc = new Y.Doc();
    tabletDoc.getMap('strokes').set('str_tablet_1', { tool: 'calligraphy_pen', color: '#8B5CF6FF' });
    webDoc.getMap('strokes').set('str_web_1', { tool: 'highlighter', color: '#FDE04766' });

    const wsTablet = new WebSocket(`${wsBaseUrl}/ws/sync/${docId}?token=${accessToken}`);
    const wsWeb = new WebSocket(`${wsBaseUrl}/ws/sync/${docId}?token=${accessToken}`);
    await Promise.all([waitForOpen(wsTablet), waitForOpen(wsWeb)]);

    const bindClient = (ws: WebSocket, doc: Y.Doc) => {
      ws.on('message', (raw: Buffer) => {
        const buf = Buffer.isBuffer(raw) ? raw : Buffer.from(raw as ArrayBuffer);
        const type = buf[0];
        const payload = new Uint8Array(buf.buffer, buf.byteOffset + 1, buf.byteLength - 1);
        if (type === WS_MSG_UPDATE) {
          Y.applyUpdate(doc, payload, 'remote');
        } else if (type === WS_MSG_STATE_VECTOR) {
          const diff = Y.encodeStateAsUpdate(doc, payload);
          if (diff.byteLength > 0) {
            ws.send(frameBinaryMessage(WS_MSG_UPDATE, diff));
          }
        }
      });
    };

    bindClient(wsTablet, tabletDoc);
    bindClient(wsWeb, webDoc);

    // Push offline updates from both clients
    wsTablet.send(frameBinaryMessage(WS_MSG_UPDATE, Y.encodeStateAsUpdate(tabletDoc)));
    wsWeb.send(frameBinaryMessage(WS_MSG_UPDATE, Y.encodeStateAsUpdate(webDoc)));
    wsTablet.send(frameBinaryMessage(WS_MSG_STATE_VECTOR, Y.encodeStateVector(tabletDoc)));
    wsWeb.send(frameBinaryMessage(WS_MSG_STATE_VECTOR, Y.encodeStateVector(webDoc)));

    // Wait briefly for delta exchange
    await new Promise((r) => setTimeout(r, 120));

    expect(tabletDoc.getMap('strokes').has('str_tablet_1')).toBe(true);
    expect(tabletDoc.getMap('strokes').has('str_web_1')).toBe(true);
    expect(webDoc.getMap('strokes').has('str_tablet_1')).toBe(true);
    expect(webDoc.getMap('strokes').has('str_web_1')).toBe(true);

    wsTablet.close();
    wsWeb.close();
  });

  it('pairs Phone Companion & Desktop Mirror with Tablet and relays color change in <150ms', async () => {
    const createRes = await fetch(`${baseUrl}/api/v1/sessions/pair`, {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        authorization: `Bearer ${accessToken}`,
      },
      body: JSON.stringify({ document_id: 'doc_live_board' }),
    });
    expect(createRes.status).toBe(201);
    const created = (await createRes.json()) as {
      session_id: string;
      pairing_code: string;
      ws_path: string;
    };
    expect(created.pairing_code).toMatch(/^\d{6}$/);

    const joinRes = await fetch(`${baseUrl}/api/v1/sessions/pair/join`, {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        authorization: `Bearer ${accessToken}`,
      },
      body: JSON.stringify({ pairing_code: created.pairing_code }),
    });
    expect(joinRes.status).toBe(200);

    const wsTablet = new WebSocket(`${wsBaseUrl}${created.ws_path}?token=${accessToken}&role=tablet`);
    const wsCompanion = new WebSocket(`${wsBaseUrl}${created.ws_path}?token=${accessToken}&role=companion`);
    const wsMirror = new WebSocket(`${wsBaseUrl}${created.ws_path}?token=${accessToken}&role=mirror`);
    await Promise.all([waitForOpen(wsTablet), waitForOpen(wsCompanion), waitForOpen(wsMirror)]);

    // Companion sends live color & brush update -> Tablet must receive in < 150ms
    const tabletColorPromise = waitForJsonMessage(wsTablet, (m) => m.type === 'tool_state_update');
    const t0 = performance.now();
    wsCompanion.send(
      JSON.stringify({
        type: 'tool_state_update',
        tool: 'calligraphy_pen',
        color: '#8B5CF6FF',
        base_width: 0.005,
      }),
    );
    const received = await tabletColorPromise;
    const latencyMs = performance.now() - t0;

    expect(received.color).toBe('#8B5CF6FF');
    expect(latencyMs).toBeLessThan(150);

    // Tablet sends ephemeral laser pointer -> Desktop Mirror receives it
    const mirrorLaserPromise = waitForJsonMessage(wsMirror, (m) => m.type === 'laser_pointer');
    wsTablet.send(
      JSON.stringify({
        type: 'laser_pointer',
        x: 720,
        y: 340,
        ttl_ms: 2000,
      }),
    );
    const laserMsg = await mirrorLaserPromise;
    expect(laserMsg.x).toBe(720);
    expect(laserMsg.ttl_ms).toBe(2000);

    wsTablet.close();
    wsCompanion.close();
    wsMirror.close();
  });
});
