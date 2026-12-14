import { createReadStream } from 'node:fs';
import { open, type FileHandle } from 'node:fs/promises';
import { StringDecoder } from 'node:string_decoder';
import { constants, createBrotliCompress, createBrotliDecompress, type BrotliCompress } from 'node:zlib';

/**
 * Replay recordings (HANDOFF 4.1): every distinct answer a source gave during a game
 * day and when it arrived, so the day can be played back on a weekday.
 *
 * A recording is JSON Lines: one header line, then one line per entry. A name ending
 * in `.br` means brotli with a 16 MB window, flushed after every entry. Answers a few
 * seconds apart are nearly identical, so this squeezes them about 140 times (a whole
 * Sunday is around 10 MB), and a crash or a pulled plug loses at most the entry being
 * written. Plain `.jsonl` works too, for small fixtures.
 */
export const RECORDING_VERSION = 1;

export type RecordingHeader = {
  recording: typeof RECORDING_VERSION;
  /** ISO-8601 UTC. */
  started: string;
  /** What was polled. URLs here must never carry credentials. */
  sources: { id: string; url: string }[];
  /** The program and version that wrote the file. */
  tool: string;
  /** The fantasy matchups whose Yahoo answers are in the file: the league and team each was read for. */
  matchups?: { leagueId: string; teamId: string }[];
  note?: string;
};

/** A source's answer, kept only when it differs from that source's previous one. */
export type RecordedAnswer = { t: string; source: string; status: number; ms?: number; body: unknown };

/** A poll that got no usable answer: timeout, network error, HTTP error or non-JSON. */
export type RecordedFailure = { t: string; source: string; error: string; status?: number; ms?: number };

export type RecordingEntry = RecordedAnswer | RecordedFailure;

export function isAnswer(entry: RecordingEntry): entry is RecordedAnswer {
  return 'body' in entry;
}

const BROTLI = {
  params: {
    [constants.BROTLI_PARAM_MODE]: constants.BROTLI_MODE_TEXT,
    [constants.BROTLI_PARAM_QUALITY]: 6,
    [constants.BROTLI_PARAM_LGWIN]: 24,
  },
};

/**
 * Writes a recording. Each write resolves once its entry is in the file, so a crash
 * right after loses nothing. Writes must not overlap: await each one.
 */
export class RecordingWriter {
  readonly path: string;
  readonly #file: FileHandle;
  readonly #brotli: BrotliCompress | null;
  /** File writes of compressed output, in order. */
  #written: Promise<unknown> = Promise.resolve();
  #failed: unknown;
  #bytes = 0;
  #entries = 0;

  private constructor(path: string, file: FileHandle, compress: boolean) {
    this.path = path;
    this.#file = file;
    this.#brotli = compress ? createBrotliCompress(BROTLI) : null;
    // Output arrives before each flush's callback runs; queue it for the file in order.
    this.#brotli?.on('data', (chunk: Buffer) => this.#append(chunk));
  }

  /** Starts a new recording. Refuses to overwrite an existing file. */
  static async create(path: string, header: RecordingHeader): Promise<RecordingWriter> {
    const writer = new RecordingWriter(path, await open(path, 'wx'), path.endsWith('.br'));
    await writer.#writeLine(header);
    return writer;
  }

  async write(entry: RecordingEntry): Promise<void> {
    await this.#writeLine(entry);
    this.#entries++;
  }

  /** Entries written so far, not counting the header. */
  get entries(): number {
    return this.#entries;
  }

  /** Bytes in the file so far. */
  get bytes(): number {
    return this.#bytes;
  }

  async close(): Promise<void> {
    const brotli = this.#brotli;
    if (brotli) {
      const ended = new Promise<void>((resolve, reject) => {
        brotli.once('end', resolve);
        brotli.once('error', reject);
      });
      brotli.end();
      await ended;
    }
    try {
      await this.#settle();
    } finally {
      await this.#file.close();
    }
  }

  async #writeLine(value: unknown): Promise<void> {
    // JSON.stringify never emits a raw newline, so one value is always one line.
    const line = `${JSON.stringify(value)}\n`;
    const brotli = this.#brotli;
    if (brotli) {
      brotli.write(line);
      await new Promise<void>((resolve) => brotli.flush(constants.BROTLI_OPERATION_FLUSH, () => resolve()));
    } else {
      this.#append(Buffer.from(line));
    }
    await this.#settle();
  }

  #append(chunk: Buffer): void {
    this.#written = this.#written.then(async () => {
      if (this.#failed) return;
      try {
        await this.#file.write(chunk);
        this.#bytes += chunk.length;
      } catch (err) {
        this.#failed = err;
      }
    });
  }

  async #settle(): Promise<void> {
    await this.#written;
    if (this.#failed) throw this.#failed;
  }
}

export type Recording = {
  path: string;
  header: RecordingHeader;
  /** Every entry in order. Iterate once. */
  entries: AsyncGenerator<RecordingEntry>;
  /** After iterating: true if the file stops mid-entry (the recorder didn't get to close it). */
  readonly truncated: boolean;
  /** After iterating: lines that weren't valid entries and were left out. */
  readonly skipped: number;
};

export class RecordingFormatError extends Error {
  override name = 'RecordingFormatError';
}

/** Opens a recording and reads its header. Entries are read as you iterate. */
export async function openRecording(path: string): Promise<Recording> {
  const state = { truncated: false, skipped: 0 };
  const lines = readLines(path, () => {
    state.truncated = true;
  });

  const first = await lines.next();
  const header = first.done ? undefined : parseJson(first.value);
  if (!isHeader(header)) {
    await lines.return(undefined);
    const newer = isObject(header) && typeof header['recording'] === 'number' && header['recording'] > RECORDING_VERSION;
    throw new RecordingFormatError(
      newer ? `${path} was made by a newer bridge (format ${String(header['recording'])})` : `${path} isn't a recording`,
    );
  }

  async function* entries(): AsyncGenerator<RecordingEntry> {
    for await (const line of lines) {
      const value = parseJson(line);
      if (isEntry(value)) yield value;
      else state.skipped++;
    }
  }

  return {
    path,
    header,
    entries: entries(),
    get truncated() {
      return state.truncated;
    },
    get skipped() {
      return state.skipped;
    },
  };
}

async function* readLines(path: string, onTruncated: () => void): AsyncGenerator<string> {
  const file = createReadStream(path);
  let input: NodeJS.ReadableStream = file;
  if (path.endsWith('.br')) {
    const brotli = createBrotliDecompress();
    file.on('error', (err) => brotli.destroy(err));
    input = file.pipe(brotli);
  }

  const decoder = new StringDecoder('utf8');
  let rest = '';
  let searchFrom = 0;
  try {
    for await (const chunk of input) {
      rest += decoder.write(chunk as Buffer);
      let newline = rest.indexOf('\n', searchFrom);
      while (newline !== -1) {
        const line = rest.slice(0, newline);
        rest = rest.slice(newline + 1);
        if (line.trim()) yield line;
        newline = rest.indexOf('\n');
      }
      searchFrom = rest.length;
    }
    rest += decoder.end();
  } catch (err) {
    // The compressed stream ends mid-block: the writer never closed the file.
    if ((err as NodeJS.ErrnoException).code !== 'Z_BUF_ERROR') throw err;
    onTruncated();
    return;
  }
  // A last line without its newline is fine if it's whole (a hand-made fixture), and
  // the sign of a cut-off write if it isn't.
  if (rest.trim()) {
    if (parseJson(rest) === undefined) onTruncated();
    else yield rest;
  }
}

function parseJson(line: string): unknown {
  try {
    return JSON.parse(line) as unknown;
  } catch {
    return undefined;
  }
}

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function isHeader(value: unknown): value is RecordingHeader {
  return (
    isObject(value) &&
    value['recording'] === RECORDING_VERSION &&
    typeof value['started'] === 'string' &&
    Array.isArray(value['sources'])
  );
}

function isEntry(value: unknown): value is RecordingEntry {
  if (!isObject(value) || typeof value['t'] !== 'string' || typeof value['source'] !== 'string') return false;
  if (Number.isNaN(Date.parse(value['t']))) return false;
  return 'body' in value ? typeof value['status'] === 'number' : typeof value['error'] === 'string';
}
