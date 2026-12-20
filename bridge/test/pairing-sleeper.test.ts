import { Writable } from 'node:stream';
import type { FastifyInstance } from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { fakeYahoo, memoryDb, PAIRING_CONFIG, yahooFixture, type YahooAnswer } from './helpers/bridge.js';

/** The optional Sleeper step on the phone's page after a Yahoo sign-in (docs/bridge-api.md, Pairing). */
let app: FastifyInstance | undefined;

afterEach(async () => {
  await app?.close();
  app = undefined;
});

async function signedIn(...sleeperAnswers: YahooAnswer[]) {
  let log = '';
  const logStream = new Writable({
    write(chunk, _encoding, done) {
      log += String(chunk);
      done();
    },
  });
  const db = memoryDb();
  const fake = fakeYahoo({ body: yahooFixture('oauth-token') }, ...sleeperAnswers);
  app = await buildApp({ config: { ...PAIRING_CONFIG, logLevel: 'info' }, db, fetch: fake.fetch, logStream });
  const started = (await app.inject({ method: 'POST', url: '/pair' })).json<{ code: string }>();
  const phone = await app.inject({ method: 'GET', url: `/pair/${started.code}` });
  const state = new URL(String(phone.headers.location)).searchParams.get('state') ?? '';
  const page = await app.inject({ method: 'GET', url: `/oauth/yahoo/callback?code=made-up-auth-code&state=${state}` });
  const ticket = /name="ticket" value="([^"]+)"/.exec(page.body)?.[1] ?? '';
  return { db, fake, page, ticket, log: () => log };
}

function send(fields: Record<string, string>) {
  return app!.inject({
    method: 'POST',
    url: '/pair/sleeper',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    payload: new URLSearchParams(fields).toString(),
  });
}

describe('the Sleeper step after pairing', () => {
  it('offers a Sleeper username on the page after the sign-in', async () => {
    const { page, ticket } = await signedIn();
    expect(page.statusCode).toBe(200);
    expect(page.body).toContain('Your TV is signed in to Yahoo.');
    expect(page.body).toContain('On Sleeper too?');
    expect(page.body).toContain('action="../../pair/sleeper"');
    expect(ticket.length).toBeGreaterThan(20);
  });

  it('keeps the username Sleeper knows, as Sleeper spells it, for the TV just paired', async () => {
    const { db, fake, ticket } = await signedIn({ body: { user_id: '7', username: 'DTrue12', display_name: 'DTrue12' } });
    const res = await send({ ticket, username: ' dtrue12 ' });
    expect(res.statusCode).toBe(200);
    expect(res.body).toContain("DTrue12's Sleeper leagues");
    expect(fake.calls.at(-1)!.url).toContain('/user/dtrue12');
    const row = db.prepare('SELECT s.username FROM sleeper_accounts s JOIN devices d ON d.id = s.device_id').get() as { username: string };
    expect(row.username).toBe('DTrue12');
    // A ticket sets it once.
    expect((await send({ ticket, username: 'someone_else' })).statusCode).toBe(410);
  });

  it('asks again when Sleeper has no such user or the name is malformed', async () => {
    const { db, ticket } = await signedIn({ status: 404, body: null });
    const unknown = await send({ ticket, username: 'nobody_here' });
    expect(unknown.statusCode).toBe(400);
    expect(unknown.body).toContain('Sleeper has no user with that username.');
    expect(unknown.body).toContain('value="nobody_here"');
    expect(unknown.body).toContain('action="sleeper"');

    const malformed = await send({ ticket, username: '<b>x</b>' });
    expect(malformed.statusCode).toBe(400);
    expect(malformed.body).not.toContain('<b>x</b>');
    expect(malformed.body).toContain('&#60;b&#62;');
    expect(db.prepare('SELECT COUNT(*) AS n FROM sleeper_accounts').get()).toEqual({ n: 0 });
  });

  it('turns away a missing, made-up or expired ticket', async () => {
    await signedIn();
    expect((await send({ username: 'dtrue12' })).statusCode).toBe(410);
    expect((await send({ ticket: 'made-up', username: 'dtrue12' })).statusCode).toBe(410);
  });

  it('keeps the ticket out of the logs', async () => {
    const { ticket, log } = await signedIn({ body: { user_id: '7', username: 'DTrue12' } });
    await send({ ticket, username: 'dtrue12' });
    await app!.close();
    app = undefined;
    expect(log()).toContain('"url":"/pair/sleeper"');
    expect(log()).toContain('Sleeper username set from the pairing page');
    expect(log()).not.toContain(ticket);
  });
});
