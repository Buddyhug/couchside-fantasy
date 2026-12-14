import type { Config } from '../config.js';
import type { YahooApp } from './oauth.js';

/** Whether .env has what Yahoo sign-in needs, and if not, which values it still lacks. */
export type YahooSetup =
  | { ready: true; app: YahooApp; key: Buffer; publicUrl: string; missing: readonly string[] }
  | { ready: false; missing: readonly string[] };

/** The Yahoo app and token key from the bridge's settings, once all four values are set. */
export function yahooSetup(config: Partial<Pick<Config, 'publicUrl' | 'tokenEncryptionKey' | 'yahoo'>>): YahooSetup {
  const { publicUrl, tokenEncryptionKey, yahoo } = config;
  if (publicUrl && tokenEncryptionKey && yahoo?.clientId && yahoo.clientSecret) {
    return {
      ready: true,
      app: { clientId: yahoo.clientId, clientSecret: yahoo.clientSecret, redirectUri: `${publicUrl}/oauth/yahoo/callback` },
      key: tokenEncryptionKey,
      publicUrl,
      missing: [],
    };
  }
  const missing = [
    publicUrl ? null : 'PUBLIC_URL',
    tokenEncryptionKey ? null : 'TOKEN_ENCRYPTION_KEY',
    yahoo?.clientId ? null : 'YAHOO_CLIENT_ID',
    yahoo?.clientSecret ? null : 'YAHOO_CLIENT_SECRET',
  ].filter((name): name is string => name !== null);
  return { ready: false, missing };
}
