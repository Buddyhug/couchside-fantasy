import Fastify, { type FastifyInstance } from 'fastify';
import type { Config } from './config.js';
import { isDbHealthy, type Db } from './db/index.js';
import { VERSION } from './version.js';
import { attachWebSocket, closeWebSocket, noDevicesYet, type VerifyDeviceToken } from './ws/server.js';

export type AppDeps = {
  config: Pick<Config, 'logLevel'>;
  db: Db;
  /** Defaults to rejecting every token until pairing exists (Phase 1). */
  verifyDeviceToken?: VerifyDeviceToken;
  /** Where log lines go. Tests pass a stream to inspect them; production logs to stdout. */
  logStream?: NodeJS.WritableStream;
};

export async function buildApp({
  config,
  db,
  verifyDeviceToken = noDevicesYet,
  logStream,
}: AppDeps): Promise<FastifyInstance> {
  const app = Fastify({
    logger: {
      level: config.logLevel,
      ...(logStream ? { stream: logStream } : {}),
      serializers: {
        // Log the path only. Query strings can carry OAuth codes and other secrets.
        req: (req) => ({ method: req.method, url: pathOnly(req.url), remoteAddress: req.socket?.remoteAddress }),
      },
    },
  });

  // Fastify's default 404 logs the full URL, query string included.
  app.setNotFoundHandler((_req, reply) => {
    void reply.code(404).send({ statusCode: 404, error: 'Not Found', message: 'Not found' });
  });

  app.get('/health', async (_req, reply) => {
    const ok = isDbHealthy(db);
    return reply.code(ok ? 200 : 503).send({ ok, version: VERSION });
  });

  const wss = attachWebSocket(app.server, verifyDeviceToken, (socket, device) => {
    socket.on('error', (err) => app.log.warn({ err, deviceId: device.deviceId }, 'websocket error'));
    // Phase 1: send the snapshot, then deltas (docs/bridge-api.md).
  });

  // Open sockets would keep the HTTP server from closing, so drop them first.
  app.addHook('preClose', async () => closeWebSocket(wss));

  return app;
}

function pathOnly(url: string | undefined): string {
  return (url ?? '').split('?')[0] ?? '';
}
