import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp, buildBridge } from '../src/app.js';
import { openDb } from '../src/db/index.js';
import { Devices } from '../src/devices.js';

const dirs: string[] = [];

afterEach(() => {
  while (dirs.length) {
    const dir = dirs.pop();
    if (dir) rmSync(dir, { recursive: true, force: true });
  }
});

function tempDb() {
  const dir = mkdtempSync(join(tmpdir(), 'couchside-admin-'));
  dirs.push(dir);
  return openDb(dir);
}

describe('Cloud Management Admin Dashboard', () => {
  it('serves /admin, lists & revokes paired devices, and syncs non-secret preference backups', async () => {
    const db = tempDb();
    const devices = new Devices(db, Date.now);
    const created = devices.add();
    const app = await buildApp({ config: { logLevel: 'silent', adminToken: 'secret-admin' }, db });

    const html = await app.inject({ method: 'GET', url: '/admin' });
    expect(html.statusCode).toBe(200);
    expect(html.body).toContain('Couchside Cloud Management');

    const denied = await app.inject({ method: 'GET', url: '/api/admin/overview' });
    expect(denied.statusCode).toBe(403);

    const overview = await app.inject({
      method: 'GET',
      url: '/api/admin/overview',
      headers: { 'x-admin-token': 'secret-admin' },
    });
    expect(overview.statusCode).toBe(200);
    const body = overview.json() as { status: { ok: boolean }; devices: Array<{ id: string }> };
    expect(body.status.ok).toBe(true);
    expect(body.devices.some((d) => d.id === created.deviceId)).toBe(true);

    const put = await app.inject({
      method: 'PUT',
      url: '/api/admin/backups/living-room-shield',
      headers: { authorization: 'Bearer secret-admin' },
      payload: { nflTeamTheme: 'DET', swearFilter: true, toastSpot: 'BottomRight' },
    });
    expect(put.statusCode).toBe(200);

    const get = await app.inject({
      method: 'GET',
      url: '/api/admin/backups/living-room-shield',
      headers: { 'x-admin-token': 'secret-admin' },
    });
    expect(get.statusCode).toBe(200);
    expect((get.json() as { preferences: { nflTeamTheme: string; swearFilter: boolean } }).preferences).toMatchObject({
      nflTeamTheme: 'DET',
      swearFilter: true,
    });

    const del = await app.inject({
      method: 'DELETE',
      url: `/api/admin/devices/${created.deviceId}`,
      headers: { 'x-admin-token': 'secret-admin' },
    });
    expect(del.statusCode).toBe(200);

    await app.close();
    db.close();
  });

  it('allows device-token preference sync when ADMIN_TOKEN is set and closes live sockets on revoke', async () => {
    const db = tempDb();
    const devices = new Devices(db, Date.now);
    const created = devices.add();
    const { app, live } = await buildBridge({ config: { logLevel: 'silent', adminToken: 'secret-admin' }, db });

    // Device token works on /device/preferences even when ADMIN_TOKEN protects /api/admin/*
    const deniedAdmin = await app.inject({
      method: 'PUT',
      url: '/api/admin/backups/shield-tv',
      headers: { authorization: `Bearer ${created.deviceToken}` },
      payload: { nflTeamTheme: 'BUF' },
    });
    expect(deniedAdmin.statusCode).toBe(403);

    const saved = await app.inject({
      method: 'PUT',
      url: '/device/preferences?profileId=shield-tv',
      headers: { authorization: `Bearer ${created.deviceToken}` },
      payload: { nflTeamTheme: 'BUF', swearFilter: true },
    });
    expect(saved.statusCode).toBe(200);

    const loaded = await app.inject({
      method: 'GET',
      url: '/device/preferences?profileId=shield-tv',
      headers: { authorization: `Bearer ${created.deviceToken}` },
    });
    expect(loaded.statusCode).toBe(200);
    expect((loaded.json() as { preferences: { nflTeamTheme: string } }).preferences.nflTeamTheme).toBe('BUF');

    // Revoking the device immediately closes its connected WebSocket.
    let closedCode: number | undefined;
    const fakePeer = {
      readyState: 1,
      send: () => undefined,
      once: () => undefined,
      close: (code?: number) => {
        closedCode = code;
      },
    };
    await live.connect(fakePeer, created.deviceId);
    const del = await app.inject({
      method: 'DELETE',
      url: `/api/admin/devices/${created.deviceId}`,
      headers: { 'x-admin-token': 'secret-admin' },
    });
    expect(del.statusCode).toBe(200);
    expect(closedCode).toBe(4001);

    await app.close();
    db.close();
  });

  it('stays off, with every admin call refused, when ADMIN_TOKEN is not set', async () => {
    const db = tempDb();
    const created = new Devices(db, Date.now).add();
    const app = await buildApp({ config: { logLevel: 'silent' }, db });

    const page = await app.inject({ method: 'GET', url: '/admin' });
    expect(page.statusCode).toBe(200);
    expect(page.body).toContain('ADMIN_TOKEN');
    for (const [method, url] of [
      ['GET', '/api/admin/overview'],
      ['DELETE', `/api/admin/devices/${created.deviceId}`],
      ['GET', '/api/admin/backups/shield-tv'],
      ['PUT', '/api/admin/backups/shield-tv'],
    ] as const) {
      const res = await app.inject({ method, url, payload: method === 'PUT' ? { layout: 'Overlay' } : undefined });
      expect(res.statusCode, `${method} ${url}`).toBe(403);
      expect(res.json()).toMatchObject({ error: 'admin_disabled' });
    }
    // The device is still paired.
    expect(new Devices(db, Date.now).verify(created.deviceToken)).not.toBeNull();

    await app.close();
    db.close();
  });
});
