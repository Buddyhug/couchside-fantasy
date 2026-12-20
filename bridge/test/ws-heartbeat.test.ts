import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import WebSocket, { type WebSocketServer } from 'ws';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { attachWebSocket, closeWebSocket } from '../src/ws/server.js';

let server: Server | undefined;
let wss: WebSocketServer | undefined;

afterEach(async () => {
  if (wss) await closeWebSocket(wss);
  await new Promise<void>((resolve) => (server ? server.close(() => resolve()) : resolve()));
  server = undefined;
  wss = undefined;
});

/** A bridge socket that pings every `heartbeatMs`, and counts the devices it has open. */
async function start(heartbeatMs: number): Promise<{ url: string; open: () => number }> {
  server = createServer();
  let open = 0;
  wss = attachWebSocket(
    server,
    (token) => (token === 'good' ? { kind: 'device', deviceId: 'tv-1' } : null),
    (socket) => {
      open++;
      socket.once('close', () => open--);
    },
    undefined,
    { heartbeatMs },
  );
  await new Promise<void>((resolve) => server!.listen(0, '127.0.0.1', resolve));
  const { port } = server.address() as AddressInfo;
  return { url: `ws://127.0.0.1:${port}/ws`, open: () => open };
}

function connect(url: string, options: WebSocket.ClientOptions = {}): Promise<WebSocket> {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url, { headers: { Authorization: 'Bearer good' }, ...options });
    ws.once('open', () => resolve(ws));
    ws.once('error', reject);
  });
}

const wait = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

describe('the WebSocket heartbeat', () => {
  it('keeps a device that answers pings', async () => {
    const bridge = await start(30);
    const ws = await connect(bridge.url);
    await wait(200);
    expect(ws.readyState).toBe(WebSocket.OPEN);
    expect(bridge.open()).toBe(1);
    ws.close();
  });

  it('closes a socket that has gone quiet, as when a TV loses power, so the bridge stops reading for it', async () => {
    const bridge = await start(30);
    const ws = await connect(bridge.url, { autoPong: false });
    const closed = new Promise((resolve) => ws.once('close', resolve));
    await closed;
    await vi.waitFor(() => expect(bridge.open()).toBe(0));
  });

  it('counts a ping or a message from the device as an answer', async () => {
    const bridge = await start(40);
    const ws = await connect(bridge.url, { autoPong: false });
    const talk = setInterval(() => ws.ping(), 10);
    await wait(250);
    clearInterval(talk);
    expect(ws.readyState).toBe(WebSocket.OPEN);
    expect(bridge.open()).toBe(1);
    ws.close();
  });
});
