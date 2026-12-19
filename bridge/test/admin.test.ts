import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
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
});
