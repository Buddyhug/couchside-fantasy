import type { IncomingMessage, Server } from 'node:http';
import type { Duplex } from 'node:stream';
import { WebSocketServer, type WebSocket } from 'ws';
import type { ChatSession } from '../chat/session.js';

/**
 * Who a WebSocket belongs to: a paired device, a TV still pairing, or a leaguemate
 * authenticated to `/chat` via a signed HttpOnly session cookie (docs/bridge-api.md).
 */
export type Client =
  | { kind: 'device'; deviceId: string }
  | { kind: 'pairing'; pairingId: string; expiresAt: number }
  | { kind: 'chat'; session: ChatSession };

/** Turns a bearer token into the client it belongs to, or null. */
export type VerifyToken = (token: string) => Client | null;

/** Turns a Cookie header into a chat-only session client, or null. */
export type VerifyChatCookie = (cookieHeader: string | undefined) => ChatSession | null;

/** How often the bridge pings each socket. One that sends nothing back by the next ping is closed. */
export const HEARTBEAT_MS = 30_000;

/**
 * Serves the WebSocket at GET /ws on the bridge's HTTP server. Clients authenticate
 * during the upgrade with `Authorization: Bearer <token>`, a device token or pairing
 * token, or a signed `couchside_chat` session cookie (docs/bridge-api.md). Anyone else
 * gets a plain 401 and never opens a socket.
 *
 * A TV that loses power or Wi-Fi leaves its socket open on the bridge's side, and the
 * bridge would go on reading Yahoo for it for hours. So every socket is pinged each
 * `heartbeatMs`, and one that answered nothing since the last ping (no pong, ping or
 * message) is closed.
 */
export function attachWebSocket(
  server: Server,
  verify: VerifyToken,
  onConnection: (socket: WebSocket, client: Client) => void,
  verifyCookie?: VerifyChatCookie,
  options: { heartbeatMs?: number } = {},
): WebSocketServer {
  const wss = new WebSocketServer({ noServer: true, maxPayload: 64 * 1024 });
  const alive = new WeakMap<WebSocket, boolean>();
  wss.on('connection', (ws: WebSocket) => {
    alive.set(ws, true);
    const heard = () => alive.set(ws, true);
    ws.on('pong', heard);
    ws.on('ping', heard);
    ws.on('message', heard);
  });
  const heartbeat = setInterval(() => {
    for (const ws of wss.clients) {
      if (alive.get(ws) === false) {
        ws.terminate();
        continue;
      }
      alive.set(ws, false);
      try {
        ws.ping();
      } catch {
        ws.terminate();
      }
    }
  }, options.heartbeatMs ?? HEARTBEAT_MS);
  heartbeat.unref();
  wss.on('close', () => clearInterval(heartbeat));

  server.on('upgrade', (req: IncomingMessage, socket: Duplex, head: Buffer) => {
    if (pathOf(req.url) !== '/ws') return refuse(socket, 404, 'Not Found');

    const token = bearerToken(req.headers.authorization) ?? queryToken(req.url);
    let client: Client | null = token ? verify(token) : null;
    if (!client && verifyCookie) {
      const session = verifyCookie(req.headers.cookie);
      if (session) client = { kind: 'chat', session };
    }
    if (!client) return refuse(socket, 401, 'Unauthorized');

    wss.handleUpgrade(req, socket, head, (ws) => {
      wss.emit('connection', ws, req);
      onConnection(ws, client);
    });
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

/** The token in an `Authorization: Bearer <token>` header, or null. */
export function bearerToken(authorization: string | undefined): string | null {
  const match = /^Bearer\s+(\S+)$/i.exec(authorization ?? '');
  return match?.[1] ?? null;
}

/** For browser WebSockets (GET /chat), which cannot set Authorization headers. */
function queryToken(url: string | undefined): string | null {
  if (!url) return null;
  const q = url.indexOf('?');
  if (q === -1) return null;
  const token = new URLSearchParams(url.slice(q + 1)).get('token')?.trim();
  return token || null;
}

function refuse(socket: Duplex, status: number, reason: string): void {
  socket.once('finish', () => socket.destroy());
  socket.end(`HTTP/1.1 ${status} ${reason}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
}
