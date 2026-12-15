import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { createGunzip } from 'node:zlib';
import type { Fetch } from '../yahoo/oauth.js';
import { GuideError } from './types.js';

export type DownloadOptions = {
  fetch: Fetch;
  /** Stops past this many bytes of text, so a runaway answer can't fill the disk or memory. */
  maxBytes: number;
  /** For the whole download, body included. */
  timeoutMs: number;
  /** Stops the download early, as when the recorder stops. */
  signal?: AbortSignal;
};

/**
 * GETs a channel list or a guide and yields its text as it arrives, gunzipping it when it
 * comes gzipped (an .xml.gz guide). Errors say what went wrong, never the address, which
 * can carry a login.
 */
export async function* downloadText(url: string, options: DownloadOptions): AsyncGenerator<string> {
  const timeout = AbortSignal.timeout(options.timeoutMs);
  const signal = options.signal ? AbortSignal.any([timeout, options.signal]) : timeout;
  try {
    let res: Response;
    try {
      res = await options.fetch(url, { signal, redirect: 'follow' });
    } catch (err) {
      throw failure(err, timeout, options);
    }
    if (!res.ok) {
      await res.body?.cancel().catch(() => undefined);
      throw new GuideError(`it answered HTTP ${res.status}`, 'http', res.status);
    }
    if (!res.body) return;

    const decoder = new TextDecoder('utf-8');
    let bytes = 0;
    for await (const chunk of gunzipped(res.body)) {
      bytes += chunk.byteLength;
      if (bytes > options.maxBytes) throw new GuideError(`it's bigger than ${megabytes(options.maxBytes)}`, 'too-big');
      const text = decoder.decode(chunk, { stream: true });
      if (text) yield text;
    }
    const rest = decoder.decode();
    if (rest) yield rest;
  } catch (err) {
    throw failure(err, timeout, options);
  }
}

/** The whole text of a download. */
export async function downloadAll(url: string, options: DownloadOptions): Promise<string> {
  let text = '';
  for await (const chunk of downloadText(url, options)) text += chunk;
  return text;
}

/** Splits text that arrives in pieces into lines, without their line ends. */
export async function* linesOf(chunks: AsyncIterable<string>): AsyncGenerator<string> {
  let carry = '';
  for await (const chunk of chunks) {
    const parts = (carry + chunk).split('\n');
    carry = parts.pop() ?? '';
    for (const part of parts) yield part.endsWith('\r') ? part.slice(0, -1) : part;
  }
  if (carry) yield carry.endsWith('\r') ? carry.slice(0, -1) : carry;
}

/** The body's bytes, gunzipped when they start with gzip's magic number. */
async function* gunzipped(body: ReadableStream<Uint8Array>): AsyncGenerator<Uint8Array> {
  const reader = body.getReader();
  try {
    const first = await reader.read();
    if (first.done) return;
    const head = first.value;
    async function* all(): AsyncGenerator<Uint8Array> {
      yield head;
      for (;;) {
        const next = await reader.read();
        if (next.done) return;
        yield next.value;
      }
    }
    if (head[0] !== 0x1f || head[1] !== 0x8b) {
      yield* all();
      return;
    }
    // pipeline() passes a failed read on to the gunzip stream, so it ends the loop below.
    const gunzip = createGunzip();
    const piped = pipeline(Readable.from(all()), gunzip).catch(() => undefined);
    try {
      for await (const chunk of gunzip as AsyncIterable<Buffer>) yield chunk;
    } catch (err) {
      const code = (err as { code?: unknown }).code;
      if (typeof code === 'string' && code.startsWith('Z_')) throw new GuideError("it looked gzipped, but didn't unzip", 'format');
      throw err;
    } finally {
      gunzip.destroy();
      await piped;
    }
  } finally {
    await reader.cancel().catch(() => undefined);
  }
}

/** A GuideError for what went wrong, saying nothing of the address. The caller's own stop passes through. */
function failure(err: unknown, timeout: AbortSignal, options: DownloadOptions): unknown {
  if (err instanceof GuideError) return err;
  if (options.signal?.aborted && !timeout.aborted) return err;
  if (timeout.aborted) return new GuideError(`it took longer than ${Math.round(options.timeoutMs / 1000)} seconds`, 'timeout');
  const code = systemCode(err);
  if (code === 'ENOTFOUND' || code === 'EAI_AGAIN') return new GuideError(`its server's name wasn't found (${code})`, 'network');
  if (code === 'ECONNREFUSED') return new GuideError('nothing answered at its server (ECONNREFUSED)', 'network');
  return new GuideError(code ? `it couldn't be reached (${code})` : "it couldn't be reached", 'network');
}

/** The system error code behind a failed fetch, which Node keeps in `cause`. */
function systemCode(err: unknown): string | undefined {
  for (let e: unknown = err, depth = 0; e && typeof e === 'object' && depth < 4; e = (e as { cause?: unknown }).cause, depth++) {
    const code = (e as { code?: unknown }).code;
    if (typeof code === 'string' && /^[A-Z0-9_]{2,64}$/.test(code)) return code;
  }
  return undefined;
}

function megabytes(bytes: number): string {
  return `${Math.round(bytes / 1_048_576)} MB`;
}
