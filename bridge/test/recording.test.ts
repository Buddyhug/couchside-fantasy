import { mkdtempSync, readFileSync, rmSync, statSync, truncateSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import {
  openRecording,
  RECORDING_VERSION,
  RecordingFormatError,
  RecordingWriter,
  type RecordingEntry,
  type RecordingHeader,
} from '../src/replay/recording.js';
import { espnBoard } from './helpers/espn.js';

let dir: string;
beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), 'couchside-recording-'));
});
afterEach(() => {
  rmSync(dir, { recursive: true, force: true });
});

const header: RecordingHeader = {
  recording: RECORDING_VERSION,
  started: '2026-12-13T15:00:00.000Z',
  sources: [{ id: 'espn.scoreboard', url: 'https://site.api.espn.com/scoreboard' }],
  tool: 'test',
};

/** A clock running down through a game: nearly identical answers, like a real Sunday. */
function entries(count: number): RecordingEntry[] {
  const out: RecordingEntry[] = [];
  for (let i = 0; i < count; i++) {
    const t = new Date(Date.parse('2026-12-13T18:00:00Z') + i * 10_000).toISOString();
    if (i === 7) {
      out.push({ t, source: 'espn.scoreboard', error: 'no answer in time', ms: 8000 });
      continue;
    }
    const clock = `${14 - Math.floor(i / 6)}:${String(59 - ((i * 10) % 60)).padStart(2, '0')}`;
    const games = Array.from({ length: 13 }, (_, g) => ({
      id: String(g),
      kickoff: '2026-12-13T18:00Z',
      state: 'in' as const,
      clock,
      home: g === 0 ? Math.floor(i / 20) * 7 : 0,
    }));
    out.push({ t, source: 'espn.scoreboard', status: 200, ms: 140, body: espnBoard(games) });
  }
  return out;
}

async function writeAll(path: string, list: RecordingEntry[], close = true): Promise<RecordingWriter> {
  const writer = await RecordingWriter.create(path, header);
  for (const entry of list) await writer.write(entry);
  if (close) await writer.close();
  return writer;
}

async function readAll(path: string) {
  const recording = await openRecording(path);
  const read: RecordingEntry[] = [];
  for await (const entry of recording.entries) read.push(entry);
  return { recording, read };
}

describe('recordings', () => {
  it('round-trip through brotli, many times smaller than the JSON', async () => {
    const path = join(dir, 'day.jsonl.br');
    const list = entries(60);
    const writer = await writeAll(path, list);
    expect(writer.entries).toBe(60);

    const { recording, read } = await readAll(path);
    expect(recording.header).toEqual(header);
    expect(read).toEqual(list);
    expect(recording.truncated).toBe(false);
    expect(recording.skipped).toBe(0);

    const json = list.reduce((n, e) => n + JSON.stringify(e).length + 1, 0);
    expect(statSync(path).size).toBe(writer.bytes);
    expect(json / writer.bytes).toBeGreaterThan(20);
  });

  it('round-trip as plain JSON Lines too', async () => {
    const path = join(dir, 'day.jsonl');
    const list = entries(5);
    await writeAll(path, list);
    const lines = readFileSync(path, 'utf8').trimEnd().split('\n');
    expect(lines).toHaveLength(6);
    expect(JSON.parse(lines[0]!)).toEqual(header);
    expect((await readAll(path)).read).toEqual(list);
  });

  it('never overwrite an existing file', async () => {
    const path = join(dir, 'day.jsonl.br');
    await writeAll(path, entries(2));
    await expect(RecordingWriter.create(path, header)).rejects.toMatchObject({ code: 'EEXIST' });
    expect((await readAll(path)).read).toHaveLength(2);
  });

  it('can be read while still being written, as after a crash', async () => {
    const path = join(dir, 'day.jsonl.br');
    const list = entries(30);
    const writer = await writeAll(path, list, false);
    try {
      const { recording, read } = await readAll(path);
      expect(read).toEqual(list);
      expect(recording.truncated).toBe(true);
    } finally {
      await writer.close();
    }
  });

  it('give back every whole entry when the file is cut off anywhere', async () => {
    const path = join(dir, 'day.jsonl.br');
    const list = entries(30);
    await writeAll(path, list);
    const full = readFileSync(path);
    for (const fraction of [0.95, 0.7, 0.5, 0.2, 0.05]) {
      const cut = join(dir, `cut-${fraction}.jsonl.br`);
      writeFileSync(cut, full);
      truncateSync(cut, Math.floor(full.length * fraction));
      const recording = await openRecording(cut).catch(() => null);
      if (!recording) continue; // cut inside the header: nothing to recover
      const read: RecordingEntry[] = [];
      for await (const entry of recording.entries) read.push(entry);
      expect(recording.truncated).toBe(true);
      expect(read).toEqual(list.slice(0, read.length));
    }
  });

  it('accept a plain file without its last newline, and notice one cut mid-line', async () => {
    const path = join(dir, 'day.jsonl');
    const list = entries(3);
    const text = [header, ...list].map((v) => JSON.stringify(v)).join('\n');
    writeFileSync(path, text);
    const whole = await readAll(path);
    expect(whole.read).toEqual(list);
    expect(whole.recording.truncated).toBe(false);

    writeFileSync(path, text.slice(0, -40));
    const cut = await readAll(path);
    expect(cut.read).toEqual(list.slice(0, 2));
    expect(cut.recording.truncated).toBe(true);
  });

  it('skip and count lines that are not entries', async () => {
    const path = join(dir, 'day.jsonl');
    const [a, b] = entries(2);
    const lines = [header, a, 'not json', { t: 'yesterday', source: 'x', error: 'bad time' }, { t: a!.t }, b];
    writeFileSync(path, lines.map((v) => (typeof v === 'string' ? v : JSON.stringify(v))).join('\n') + '\n');
    const { recording, read } = await readAll(path);
    expect(read).toEqual([a, b]);
    expect(recording.skipped).toBe(3);
  });

  it("refuse files that aren't recordings, and say when one is from a newer bridge", async () => {
    const notOne = join(dir, 'notes.jsonl');
    writeFileSync(notOne, '{"hello":"world"}\n');
    await expect(openRecording(notOne)).rejects.toThrow(RecordingFormatError);
    await expect(openRecording(notOne)).rejects.toThrow("isn't a recording");

    const newer = join(dir, 'newer.jsonl');
    writeFileSync(newer, JSON.stringify({ ...header, recording: RECORDING_VERSION + 1 }) + '\n');
    await expect(openRecording(newer)).rejects.toThrow('newer bridge');

    const empty = join(dir, 'empty.jsonl.br');
    writeFileSync(empty, '');
    await expect(openRecording(empty)).rejects.toThrow("isn't a recording");
  });
});
