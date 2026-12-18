import type pg from 'pg';
import type { WebSocket } from 'ws';
import * as Y from 'yjs';

export const WS_MSG_STATE_VECTOR = 0x01;
export const WS_MSG_UPDATE = 0x02;
export const WS_MSG_AWARENESS = 0x03;

export interface CrdtPersistenceStore {
  loadDocumentState(documentId: string): Promise<{ snapshot: Uint8Array | null; updates: Uint8Array[] }>;
  appendUpdate(documentId: string, update: Uint8Array, clientId: string): Promise<void>;
  saveCompactedSnapshot(documentId: string, fullState: Uint8Array, stateVector: Uint8Array): Promise<void>;
}

export class PostgresCrdtStore implements CrdtPersistenceStore {
  constructor(private readonly pool: pg.Pool) {}

  async loadDocumentState(documentId: string): Promise<{ snapshot: Uint8Array | null; updates: Uint8Array[] }> {
    const snapRes = await this.pool.query<{ state_blob: Buffer }>(
      'SELECT state_blob FROM document_crdt_snapshots WHERE document_id = $1',
      [documentId],
    );
    const updatesRes = await this.pool.query<{ update_blob: Buffer }>(
      'SELECT update_blob FROM document_crdt_updates WHERE document_id = $1 ORDER BY id ASC',
      [documentId],
    );
    return {
      snapshot: snapRes.rows[0] ? new Uint8Array(snapRes.rows[0].state_blob) : null,
      updates: updatesRes.rows.map((r) => new Uint8Array(r.update_blob)),
    };
  }

  async appendUpdate(documentId: string, update: Uint8Array, clientId: string): Promise<void> {
    await this.pool.query(
      'INSERT INTO document_crdt_updates (document_id, update_blob, client_id) VALUES ($1, $2, $3)',
      [documentId, Buffer.from(update), clientId],
    );
  }

  async saveCompactedSnapshot(
    documentId: string,
    fullState: Uint8Array,
    stateVector: Uint8Array,
  ): Promise<void> {
    const client = await this.pool.connect();
    try {
      await client.query('BEGIN');
      await client.query(
        `INSERT INTO document_crdt_snapshots (document_id, state_blob, state_vector, version, updated_at)
         VALUES ($1, $2, $3, 1, NOW())
         ON CONFLICT (document_id) DO UPDATE
         SET state_blob = EXCLUDED.state_blob,
             state_vector = EXCLUDED.state_vector,
             version = document_crdt_snapshots.version + 1,
             updated_at = NOW()`,
        [documentId, Buffer.from(fullState), Buffer.from(stateVector)],
      );
      await client.query('DELETE FROM document_crdt_updates WHERE document_id = $1', [documentId]);
      await client.query('COMMIT');
    } catch (err) {
      await client.query('ROLLBACK');
      throw err;
    } finally {
      client.release();
    }
  }
}

export class InMemoryCrdtStore implements CrdtPersistenceStore {
  private snapshots = new Map<string, Uint8Array>();
  private updates = new Map<string, Uint8Array[]>();

  async loadDocumentState(documentId: string) {
    return {
      snapshot: this.snapshots.get(documentId) ?? null,
      updates: this.updates.get(documentId) ?? [],
    };
  }

  async appendUpdate(documentId: string, update: Uint8Array): Promise<void> {
    const list = this.updates.get(documentId) ?? [];
    list.push(update);
    this.updates.set(documentId, list);
  }

  async saveCompactedSnapshot(documentId: string, fullState: Uint8Array): Promise<void> {
    this.snapshots.set(documentId, fullState);
    this.updates.set(documentId, []);
  }
}

interface ActiveRoom {
  documentId: string;
  doc: Y.Doc;
  clients: Set<WebSocket>;
  updatesSinceCompact: number;
  dirtyTimer?: ReturnType<typeof setTimeout>;
}

export function frameBinaryMessage(msgType: number, payload: Uint8Array): Buffer {
  const buf = Buffer.allocUnsafe(1 + payload.byteLength);
  buf[0] = msgType;
  buf.set(payload, 1);
  return buf;
}

/**
 * Real-time Yjs CRDT Room Manager supporting conflict-free offline delta sync,
 * periodic PostgreSQL snapshot compaction, and 15-20s debounced AI dirty-block triggers.
 */
export class YjsRoomManager {
  private readonly rooms = new Map<string, ActiveRoom>();
  private readonly compactThreshold = 50;

  constructor(
    private readonly store: CrdtPersistenceStore,
    private readonly onDocumentIdleDirty?: (documentId: string, doc: Y.Doc) => void,
    private readonly dirtyDebounceMs: number = 15_000,
  ) {}

  async getOrLoadRoom(documentId: string): Promise<ActiveRoom> {
    const existing = this.rooms.get(documentId);
    if (existing) return existing;

    const doc = new Y.Doc();
    const persisted = await this.store.loadDocumentState(documentId);
    if (persisted.snapshot) {
      Y.applyUpdate(doc, persisted.snapshot);
    }
    for (const upd of persisted.updates) {
      Y.applyUpdate(doc, upd);
    }

    const room: ActiveRoom = {
      documentId,
      doc,
      clients: new Set(),
      updatesSinceCompact: persisted.updates.length,
    };
    this.rooms.set(documentId, room);
    return room;
  }

  async attachClient(documentId: string, socket: WebSocket, clientId: string): Promise<void> {
    const room = await this.getOrLoadRoom(documentId);
    room.clients.add(socket);

    // Send server state vector immediately so client can send any offline deltas
    const serverVector = Y.encodeStateVector(room.doc);
    socket.send(frameBinaryMessage(WS_MSG_STATE_VECTOR, serverVector));

    // Also push current document state so fresh clients hydrate right away
    const initialState = Y.encodeStateAsUpdate(room.doc);
    if (initialState.byteLength > 2) {
      socket.send(frameBinaryMessage(WS_MSG_UPDATE, initialState));
    }

    socket.on('message', async (rawData: Buffer) => {
      const data = Buffer.isBuffer(rawData) ? rawData : Buffer.from(rawData as ArrayBuffer);
      if (data.byteLength < 1) return;
      const msgType = data[0];
      const payload = new Uint8Array(data.buffer, data.byteOffset + 1, data.byteLength - 1);

      if (msgType === WS_MSG_STATE_VECTOR) {
        const diff = Y.encodeStateAsUpdate(room.doc, payload);
        if (diff.byteLength > 0 && socket.readyState === 1) {
          socket.send(frameBinaryMessage(WS_MSG_UPDATE, diff));
        }
        return;
      }

      if (msgType === WS_MSG_UPDATE) {
        Y.applyUpdate(room.doc, payload, clientId);
        await this.store.appendUpdate(documentId, payload, clientId);
        room.updatesSinceCompact += 1;

        // Broadcast CRDT delta to every other connected device
        const frame = frameBinaryMessage(WS_MSG_UPDATE, payload);
        for (const peer of room.clients) {
          if (peer !== socket && peer.readyState === 1) {
            peer.send(frame);
          }
        }

        if (room.updatesSinceCompact >= this.compactThreshold) {
          const full = Y.encodeStateAsUpdate(room.doc);
          const sv = Y.encodeStateVector(room.doc);
          await this.store.saveCompactedSnapshot(documentId, full, sv);
          room.updatesSinceCompact = 0;
        }

        this.scheduleDirtyNotification(room);
        return;
      }

      if (msgType === WS_MSG_AWARENESS) {
        const frame = frameBinaryMessage(WS_MSG_AWARENESS, payload);
        for (const peer of room.clients) {
          if (peer !== socket && peer.readyState === 1) {
            peer.send(frame);
          }
        }
      }
    });

    socket.on('close', () => {
      room.clients.delete(socket);
    });
  }

  private scheduleDirtyNotification(room: ActiveRoom): void {
    if (!this.onDocumentIdleDirty) return;
    if (room.dirtyTimer) clearTimeout(room.dirtyTimer);
    room.dirtyTimer = setTimeout(() => {
      this.onDocumentIdleDirty?.(room.documentId, room.doc);
    }, this.dirtyDebounceMs);
  }

  closeAll(): void {
    for (const room of this.rooms.values()) {
      if (room.dirtyTimer) clearTimeout(room.dirtyTimer);
      room.doc.destroy();
    }
    this.rooms.clear();
  }
}
