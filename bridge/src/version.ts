import { readFileSync } from 'node:fs';

// src/ and dist/ sit side by side, so this finds bridge/package.json in both dev and Docker.
const pkg = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')) as {
  version: string;
};

export const VERSION: string = pkg.version;
