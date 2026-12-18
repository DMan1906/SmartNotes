import type http from 'node:http';
import { URL } from 'node:url';
import { PairingDeviceRoleSchema } from '@smart-notes/shared-schema';
import { WebSocketServer } from 'ws';
import type { JwtService } from '../auth/jwt.js';
import type { PairingHub } from './pairingHub.js';
import type { YjsRoomManager } from './yjsRoomManager.js';

/**
 * Attaches binary Yjs CRDT Sync (/ws/sync/:documentId) and Multi-Device Live Pairing
 * (/ws/pair/:sessionId) WebSocket handlers directly to Fastify's underlying HTTP server.
 */
export function attachWebSocketGateway(
  httpServer: http.Server,
  deps: {
    jwt: JwtService;
    yjsRooms: YjsRoomManager;
    pairingHub: PairingHub;
  },
): WebSocketServer {
  const wss = new WebSocketServer({ noServer: true });

  httpServer.on('upgrade', async (request, socket, head) => {
    try {
      const url = new URL(request.url ?? '/', 'http://localhost');
      const token = url.searchParams.get('token');
      if (!token) {
        socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n');
        socket.destroy();
        return;
      }

      const verified = await deps.jwt.verifyAccessToken(token);
      const syncMatch = /^\/ws\/sync\/([^/]+)$/.exec(url.pathname);
      const pairMatch = /^\/ws\/pair\/([^/]+)$/.exec(url.pathname);

      if (syncMatch) {
        const documentId = decodeURIComponent(syncMatch[1]);
        wss.handleUpgrade(request, socket, head, (ws) => {
          void deps.yjsRooms.attachClient(documentId, ws, verified.sub);
        });
        return;
      }

      if (pairMatch) {
        const sessionId = decodeURIComponent(pairMatch[1]);
        const roleParsed = PairingDeviceRoleSchema.safeParse(url.searchParams.get('role') ?? 'companion');
        if (!roleParsed.success || !deps.pairingHub.findById(sessionId)) {
          socket.write('HTTP/1.1 404 Not Found\r\n\r\n');
          socket.destroy();
          return;
        }
        wss.handleUpgrade(request, socket, head, (ws) => {
          deps.pairingHub.attachPeer(sessionId, ws, roleParsed.data, verified.sub);
        });
        return;
      }

      socket.write('HTTP/1.1 404 Not Found\r\n\r\n');
      socket.destroy();
    } catch {
      socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n');
      socket.destroy();
    }
  });

  return wss;
}
