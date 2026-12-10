import { existsSync } from 'node:fs';
import { buildApp } from './app.js';
import { ConfigError, loadConfig, type Config } from './config.js';
import { openDb } from './db/index.js';

// Local runs read bridge/.env. In Docker, Compose passes the same file as environment.
if (existsSync('.env')) process.loadEnvFile('.env');

function readConfig(): Config {
  try {
    return loadConfig(process.env);
  } catch (err) {
    if (err instanceof ConfigError) {
      console.error(err.message);
      process.exit(1);
    }
    throw err;
  }
}

const config = readConfig();
const db = openDb(config.dataDir);
const app = await buildApp({ config, db });

let stopping = false;
async function stop(signal: NodeJS.Signals): Promise<void> {
  if (stopping) return;
  stopping = true;
  app.log.info({ signal }, 'shutting down');
  await app.close();
  db.close();
  process.exit(0);
}
process.on('SIGINT', (signal) => void stop(signal));
process.on('SIGTERM', (signal) => void stop(signal));

try {
  await app.listen({ host: config.host, port: config.port });
} catch (err) {
  app.log.error(err, 'could not start the bridge');
  db.close();
  process.exit(1);
}
