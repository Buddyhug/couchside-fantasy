import type { IncomingMessage, Server } from 'node:http';
import type { Duplex } from 'node:stream';
import { WebSocketServer, type WebSocket } from 'ws';

export type Device = { deviceId: string };

/** Turns a bearer token into the paired device it belongs to, or null. */
export type VerifyDeviceToken = (token: string) => Device | null;

/** Pairing (Phase 1) issues device tokens. Until it exists, no token is valid. */
export const noDevicesYet: VerifyDeviceToken = () => null;

/**
 * Serves the WebSocket at GET /ws on the bridge's HTTP server. Clients authenticate
 * during the upgrade with `Authorization: Bearer <deviceToken>` (docs/bridge-api.md),
 * so an unpaired client gets a plain 401 and never opens a socket.
 */
export function attachWebSocket(
  server: Server,
  verify: VerifyDeviceToken,
  onConnection: (socket: WebSocket, device: Device) => void,
): WebSocketServer {
  const wss = new WebSocketServer({ noServer: true, maxPayload: 64 * 1024 });

  server.on('upgrade', (req: IncomingMessage, socket: Duplex, head: Buffer) => {
    if (pathOf(req.url) !== '/ws') return refuse(socket, 404, 'Not Found');

    const token = bearerToken(req);
    const device = token ? verify(token) : null;
    if (!device) return refuse(socket, 401, 'Unauthorized');

    wss.handleUpgrade(req, socket, head, (ws) => onConnection(ws, device));
  });

  return wss;
}

/** Disconnects every client and stops the server. Call before the HTTP server closes. */
export async function closeWebSocket(wss: WebSocketServer): Promise<void> {
  for (const client of wss.clients) client.terminate();
  await new Promise<void>((resolve) => wss.close(() => resolve()));
}

function pathOf(url: string | undefined): string {
  return (url ?? '').split('?')[0] ?? '';
}

function bearerToken(req: IncomingMessage): string | null {
  const match = /^Bearer\s+(\S+)$/i.exec(req.headers.authorization ?? '');
  return match?.[1] ?? null;
}

function refuse(socket: Duplex, status: number, reason: string): void {
  socket.once('finish', () => socket.destroy());
  socket.end(`HTTP/1.1 ${status} ${reason}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
}
