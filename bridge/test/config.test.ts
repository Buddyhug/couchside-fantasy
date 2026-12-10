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

describe('.env.example', () => {
  it('lists exactly the variables the bridge reads', () => {
    expect(Object.keys(readEnvExample()).sort()).toEqual(Object.keys(envSchema.shape).sort());
  });

  it('loads as-is, with every secret left blank', () => {
    const env = readEnvExample();
    expect(() => loadConfig(env)).not.toThrow();
    for (const secret of ['TOKEN_ENCRYPTION_KEY', 'YAHOO_CLIENT_SECRET', 'SESSION_SECRET', 'APNS_KEY_P8_BASE64']) {
      expect(env[secret], secret).toBe('');
    }
  });
});
