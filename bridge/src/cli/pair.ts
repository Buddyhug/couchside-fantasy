/**
 * npm run pair: pairs this computer with the bridge the way a TV does, to try pairing
 * before the TV app has it. Prints the link to open on a phone, waits while the phone
 * signs in to Yahoo, then connects once with the device token the bridge gives.
 *
 *   npm run pair                                        # the bridge at http://localhost:8787
 *   npm run pair -- --bridge https://bridge.your-tailnet.ts.net
 */
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import WebSocket from 'ws';
import { clock, fail } from './common.js';

const USAGE = 'Usage: npm run pair -- [--bridge <address>]   (default: http://localhost:8787)';
const TOKEN_FILE = join('data', 'device-token');

type Started = { code: string; url: string; expiresAt: string; pairingToken: string };
type Message = { t?: string; code?: string; message?: string; deviceToken?: string };

function bridgeAddress(args: readonly string[]): string {
  let address = 'http://localhost:8787';
  for (let i = 0; i < args.length; i++) {
    const arg = args[i];
    if (arg === '--bridge' && args[i + 1]) {
      address = args[++i]!;
    } else if (arg === '--help' || arg === '-h') {
      console.log(USAGE);
      process.exit(0);
    } else {
      fail(`Unknown option: ${arg}\n${USAGE}`);
    }
  }
  if (!URL.canParse(address)) fail(`Not an address: ${address}`);
  return address.replace(/\/+$/, '');
}

async function startPairing(bridge: string): Promise<Started> {
  let res: Response;
  try {
    res = await fetch(`${bridge}/pair`, { method: 'POST' });
  } catch {
    fail(`Couldn't reach the bridge at ${bridge}. Is it running? (npm run dev)`);
  }
  const body = (await res.json().catch(() => ({}))) as Partial<Started> & { message?: string };
  if (!res.ok || !body.code || !body.url || !body.expiresAt || !body.pairingToken) {
    fail(body.message ?? `The bridge answered HTTP ${res.status}.`);
  }
  return body as Started;
}

/** Opens the bridge's WebSocket with a token. Any problem ends the program. */
function connect(bridge: string, token: string): Promise<WebSocket> {
  return new Promise((resolve) => {
    const socket = new WebSocket(`${bridge.replace(/^http/, 'ws')}/ws`, { headers: { Authorization: `Bearer ${token}` } });
    socket.once('open', () => resolve(socket));
    socket.once('unexpected-response', (_req, res) => fail(`The bridge turned the connection down (HTTP ${res.statusCode}).`));
    socket.once('error', (err) => fail(`Lost the bridge: ${err.message}`));
  });
}

/** Waits on the pairing socket for the device token. Prints what the bridge says on the way. */
function waitForDeviceToken(socket: WebSocket): Promise<string> {
  return new Promise((resolve) => {
    let deviceToken: string | undefined;
    socket.on('message', (data) => {
      const message = JSON.parse(String(data)) as Message;
      if (message.t === 'paired' && message.deviceToken) {
        deviceToken = message.deviceToken;
        resolve(deviceToken);
      } else if (message.t === 'error') {
        if (message.code === 'pairing_expired') fail(message.message ?? 'The code expired.');
        console.log(message.message ?? message.code);
      }
    });
    socket.on('close', () => {
      if (!deviceToken) fail('The bridge ended the pairing.');
    });
  });
}

const bridge = bridgeAddress(process.argv.slice(2));
const started = await startPairing(bridge);
const typeAt = started.url.slice(0, started.url.length - started.code.length - 1);
console.log(`On your phone, open\n\n  ${started.url}\n`);
console.log(`or open ${typeAt} and type ${started.code.slice(0, 4)}-${started.code.slice(4)}.`);
console.log(`The code works until ${clock(Date.parse(started.expiresAt))}. Waiting for the phone...`);

const deviceToken = await waitForDeviceToken(await connect(bridge, started.pairingToken));

// Connecting once with the device token finishes the pairing: a device that never
// connects is dropped when its code expires.
(await connect(bridge, deviceToken)).close();
mkdirSync('data', { recursive: true });
writeFileSync(TOKEN_FILE, `${deviceToken}\n`, { mode: 0o600 });
console.log(`Paired. The device token is in ${TOKEN_FILE}, for trying the bridge by hand.`);
console.log("Keep it private: it's this computer's sign-in to the bridge.");
console.log('Next, pick the league to follow: npm run follow');
process.exit(0);
