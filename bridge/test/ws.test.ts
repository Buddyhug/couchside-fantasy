import type { AddressInfo } from 'node:net';
import type { FastifyInstance } from 'fastify';
import WebSocket from 'ws';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp, type AppDeps } from '../src/app.js';
import { memoryDb } from './helpers/bridge.js';

let app: FastifyInstance | undefined;

afterEach(async () => {
  await app?.close();
  app = undefined;
});

async function startBridge(verifyDeviceToken?: AppDeps['verifyDeviceToken']): Promise<string> {
  app = await buildApp({ config: { logLevel: 'silent' }, db: memoryDb(), verifyDeviceToken });
  await app.listen({ host: '127.0.0.1', port: 0 });
  const { port } = app.server.address() as AddressInfo;
  return `ws://127.0.0.1:${port}`;
}

/** Resolves with the open socket, or with the HTTP status the bridge refused it with. */
function connect(url: string, token?: string): Promise<WebSocket | number> {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url, token ? { headers: { Authorization: `Bearer ${token}` } } : {});
    ws.on('open', () => resolve(ws));
    ws.on('unexpected-response', (_req, res) => {
      res.resume();
      resolve(res.statusCode ?? 0);
    });
    ws.on('error', reject);
  });
}

describe('GET /ws', () => {
  it('refuses a client without a token', async () => {
    const url = await startBridge();
    expect(await connect(`${url}/ws`)).toBe(401);
  });

  it('refuses a token no device has', async () => {
    const url = await startBridge();
    expect(await connect(`${url}/ws`, 'made-up-token')).toBe(401);
  });

  it('opens for a paired device and drops it when the bridge stops', async () => {
    const url = await startBridge((token: string) => (token === 'good-token' ? { deviceId: 'tv-1' } : null));
    expect(await connect(`${url}/ws`, 'wrong-token')).toBe(401);

    const ws = await connect(`${url}/ws`, 'good-token');
    if (!(ws instanceof WebSocket)) throw new Error(`expected an open socket, got HTTP ${ws}`);
    const closed = new Promise((resolve) => ws.once('close', resolve));

    await app?.close();
    app = undefined;
    await closed;
  });

  it('answers 404 to upgrades on any other path', async () => {
    const url = await startBridge(() => ({ deviceId: 'tv-1' }));
    expect(await connect(`${url}/elsewhere`, 'any-token')).toBe(404);
  });
});
