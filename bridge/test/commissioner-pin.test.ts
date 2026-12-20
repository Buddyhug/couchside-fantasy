import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { MAX_PIN_FAILURES, PIN_WINDOW_MS, PinGuard, pinOf } from '../src/commissioner/pin.js';
import { memoryDb, testClock } from './helpers/bridge.js';

describe('PinGuard', () => {
  it('locks an address out after five wrong PINs, the right one included, until the window passes', () => {
    const clock = testClock(Date.parse('2026-12-20T18:00:00.000Z'));
    const guard = new PinGuard({ pin: '4242', now: clock.now });
    expect(guard.check('10.0.0.5', undefined)).toEqual({ result: 'none' });
    for (let i = 0; i < MAX_PIN_FAILURES; i++) expect(guard.check('10.0.0.5', String(1000 + i))).toEqual({ result: 'wrong' });
    expect(guard.check('10.0.0.5', '4242')).toEqual({ result: 'locked', retryAfterSec: PIN_WINDOW_MS / 1000 });
    // Another address isn't held up.
    expect(guard.check('10.0.0.9', '4242')).toEqual({ result: 'ok' });
    clock.advance(PIN_WINDOW_MS - 60_000);
    expect(guard.check('10.0.0.5', '4242')).toEqual({ result: 'locked', retryAfterSec: 60 });
    clock.advance(60_000);
    expect(guard.check('10.0.0.5', '4242')).toEqual({ result: 'ok' });
  });

  it('forgets wrong PINs once the right one comes', () => {
    const guard = new PinGuard({ pin: '4242' });
    for (let i = 0; i < MAX_PIN_FAILURES - 1; i++) guard.check('a', 'nope');
    expect(guard.check('a', '4242').result).toBe('ok');
    for (let i = 0; i < MAX_PIN_FAILURES - 1; i++) expect(guard.check('a', 'nope').result).toBe('wrong');
  });

  it('turns every PIN down when COMMISSIONER_PIN is unset', () => {
    const guard = new PinGuard({});
    expect(guard.enabled).toBe(false);
    expect(guard.check('a', '')).toEqual({ result: 'none' });
    expect(guard.check('a', '0000')).toEqual({ result: 'wrong' });
  });

  it('reads the PIN from the header first, then the body', () => {
    expect(pinOf({ 'x-commissioner-pin': '1' }, '2')).toBe('1');
    expect(pinOf({}, '2')).toBe('2');
    expect(pinOf({ 'x-commissioner-pin': '' }, 3)).toBeUndefined();
  });
});

describe('guessing the Commissioner PIN over HTTP', () => {
  it('answers 429 after five wrong PINs, across the Room and standings, while paired TVs carry on', async () => {
    const app = await buildApp({
      config: { logLevel: 'silent', commissionerPin: '4242' },
      db: memoryDb(),
      verifyDeviceToken: (token) => (token === 'tv-a-token' ? { deviceId: 'tv-a' } : null),
    });
    const post = (pin: string, remoteAddress = '100.64.0.7') =>
      app.inject({ method: 'POST', url: '/api/commissioner/posts', remoteAddress, headers: { 'x-commissioner-pin': pin }, payload: { title: 'Hi', body: 'There' } });

    for (let i = 0; i < MAX_PIN_FAILURES - 1; i++) expect((await post(String(1000 + i))).statusCode).toBe(403);
    const standings = await app.inject({ method: 'GET', url: '/api/league/standings', remoteAddress: '100.64.0.7', headers: { 'x-commissioner-pin': '9999' } });
    expect(standings.statusCode).toBe(401);

    const locked = await post('4242');
    expect(locked.statusCode).toBe(429);
    expect(locked.headers['retry-after']).toBe(String(PIN_WINDOW_MS / 1000));
    expect(locked.json()).toMatchObject({ error: 'too_many_pin_attempts' });
    const lockedRead = await app.inject({ method: 'GET', url: '/api/commissioner/posts', remoteAddress: '100.64.0.7', headers: { 'x-commissioner-pin': '4242' } });
    expect(lockedRead.statusCode).toBe(429);

    // A paired TV reads as itself, and the commissioner's own address still works.
    const tv = await app.inject({ method: 'GET', url: '/api/commissioner/posts', remoteAddress: '100.64.0.7', headers: { authorization: 'Bearer tv-a-token' } });
    expect(tv.statusCode).toBe(200);
    expect((await post('4242', '100.64.0.2')).statusCode).toBe(201);
    await app.close();
  });
});
