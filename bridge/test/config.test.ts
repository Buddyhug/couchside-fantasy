import { randomBytes } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { ConfigError, envSchema, loadConfig } from '../src/config.js';

function readEnvExample(): Record<string, string> {
  const text = readFileSync(new URL('../.env.example', import.meta.url), 'utf8');
  return Object.fromEntries([...text.matchAll(/^([A-Z][A-Z0-9_]*)=(.*)$/gm)].map((m) => [m[1], m[2]]));
}

describe('loadConfig', () => {
  it('runs with nothing set (Phase 0 needs no settings)', () => {
    const config = loadConfig({});
    expect(config).toMatchObject({ host: '0.0.0.0', port: 8787, logLevel: 'info', dataDir: './data' });
    expect(config.publicUrl).toBeUndefined();
    expect(config.apns.env).toBe('development');
  });

  it('locks pairing only when PAIRING_LOCKED says true', () => {
    expect(loadConfig({}).pairingLocked).toBe(false);
    expect(loadConfig({ PAIRING_LOCKED: 'false' }).pairingLocked).toBe(false);
    expect(loadConfig({ PAIRING_LOCKED: 'true' }).pairingLocked).toBe(true);
    expect(() => loadConfig({ PAIRING_LOCKED: 'yes' })).toThrow('PAIRING_LOCKED: must be true or false');
  });

  it('asks a paired TV about new devices unless PAIRING_APPROVAL says false', () => {
    expect(loadConfig({}).pairingApproval).toBe(true);
    expect(loadConfig({ PAIRING_APPROVAL: 'false' }).pairingApproval).toBe(false);
    expect(() => loadConfig({ PAIRING_APPROVAL: 'no' })).toThrow('PAIRING_APPROVAL: must be true or false');
  });

  it('treats empty values as unset', () => {
    const config = loadConfig({ PORT: '', YAHOO_CLIENT_ID: '', PUBLIC_URL: '   ' });
    expect(config.port).toBe(8787);
    expect(config.yahoo.clientId).toBeUndefined();
    expect(config.publicUrl).toBeUndefined();
  });

  it('parses values that are set', () => {
    const p8 = Buffer.from('-----BEGIN PRIVATE KEY-----\nMIGT\n-----END PRIVATE KEY-----\n').toString('base64');
    const config = loadConfig({
      PORT: '9000',
      PUBLIC_URL: 'https://bridge.example.ts.net/',
      TOKEN_ENCRYPTION_KEY: randomBytes(32).toString('base64'),
      APNS_KEY_P8_BASE64: p8,
      APNS_ENV: 'production',
    });
    expect(config.port).toBe(9000);
    expect(config.publicUrl).toBe('https://bridge.example.ts.net');
    expect(config.tokenEncryptionKey).toHaveLength(32);
    expect(config.apns.keyP8).toContain('BEGIN PRIVATE KEY');
    expect(config.apns.env).toBe('production');
  });

  it('reads the guide sources, keeping playlist and guide links to http and https', () => {
    const config = loadConfig({
      XTREAM_SERVER: 'iptv.example:8080',
      XTREAM_USERNAME: 'made-up-user',
      XTREAM_PASSWORD: 'made-up-pass',
      M3U_URL: 'http://dvr.example:8089/devices/ANY/channels.m3u',
    });
    expect(config.guides).toEqual({
      xtream: { server: 'iptv.example:8080', username: 'made-up-user', password: 'made-up-pass' },
      m3uUrl: 'http://dvr.example:8089/devices/ANY/channels.m3u',
      xmltvUrl: undefined,
      offsetMinutes: { xtream: 0, m3u: 0 },
    });
    expect(() => loadConfig({ XMLTV_URL: 'file:///etc/passwd' })).toThrow(ConfigError);
  });

  it('allows plain http only for localhost', () => {
    expect(loadConfig({ PUBLIC_URL: 'http://localhost:8787' }).publicUrl).toBe('http://localhost:8787');
    expect(() => loadConfig({ PUBLIC_URL: 'http://bridge.lan:8787' })).toThrow(ConfigError);
  });

  it('names each bad variable without echoing its value', () => {
    const bad = {
      PORT: 'eighty',
      LOG_LEVEL: 'loud',
      TOKEN_ENCRYPTION_KEY: 'hunter2-not-a-key',
      SESSION_SECRET: 'too-short-secret',
      M3U_URL: 'ftp://made-up-user:made-up-pass@iptv.example/get.php',
      XMLTV_URL: 'not a link, made-up-pass',
      ESPN_S2: 'made-up-espn-s2-value; with a semicolon',
      ESPN_SWID: 'made-up-swid',
    };
    let message = '';
    try {
      loadConfig(bad);
    } catch (err) {
      expect(err).toBeInstanceOf(ConfigError);
      message = (err as Error).message;
    }
    for (const [name, value] of Object.entries(bad)) {
      expect(message).toContain(name);
      expect(message).not.toContain(value);
    }
  });
});

describe('ESPN cookies', () => {
  const S2 = 'AEBmadeUpEspnS2Value%2Bnot%2Freal%3DAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA';
  it('takes ESPN_S2 and ESPN_SWID together, as ESPN writes SWID', () => {
    expect(loadConfig({ ESPN_S2: S2, ESPN_SWID: '0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d' }).espnCookies).toEqual({
      espnS2: S2,
      swid: '{0A1B2C3D-4E5F-4A6B-8C7D-9E0F1A2B3C4D}',
    });
    expect(loadConfig({}).espnCookies).toBeUndefined();
  });

  it('refuses one without the other, without echoing it', () => {
    expect(() => loadConfig({ ESPN_S2: S2 })).toThrow(/ESPN_SWID: needed with ESPN_S2/);
    try {
      loadConfig({ ESPN_S2: S2 });
    } catch (err) {
      expect((err as Error).message).not.toContain(S2);
    }
    expect(() => loadConfig({ ESPN_SWID: '{0A1B2C3D-4E5F-4A6B-8C7D-9E0F1A2B3C4D}' })).toThrow(/ESPN_S2: needed with ESPN_SWID/);
  });
});

describe('guide offsets', () => {
  it('reads hours, in steps of 15 minutes, as minutes', () => {
    expect(loadConfig({}).guides.offsetMinutes).toEqual({ xtream: 0, m3u: 0 });
    expect(loadConfig({ XTREAM_GUIDE_OFFSET_HOURS: '-1', M3U_GUIDE_OFFSET_HOURS: '0.25' }).guides.offsetMinutes).toEqual({ xtream: -60, m3u: 15 });
  });

  it('turns down an offset that is not a number, too big, or not in 15-minute steps', () => {
    for (const value of ['soon', '13', '-12.5', '0.1']) {
      expect(() => loadConfig({ XTREAM_GUIDE_OFFSET_HOURS: value }), value).toThrow(ConfigError);
    }
  });
});

describe('.env.example', () => {
  it('lists exactly the variables the bridge reads', () => {
    expect(Object.keys(readEnvExample()).sort()).toEqual(Object.keys(envSchema.shape).sort());
  });

  it('loads as-is, with every secret left blank', () => {
    const env = readEnvExample();
    expect(() => loadConfig(env)).not.toThrow();
    const guides = ['XTREAM_SERVER', 'XTREAM_USERNAME', 'XTREAM_PASSWORD', 'M3U_URL', 'XMLTV_URL'];
    for (const secret of ['TOKEN_ENCRYPTION_KEY', 'YAHOO_CLIENT_SECRET', 'SESSION_SECRET', 'APNS_KEY_P8_BASE64', 'ESPN_S2', 'ESPN_SWID', ...guides]) {
      expect(env[secret], secret).toBe('');
    }
  });
});
