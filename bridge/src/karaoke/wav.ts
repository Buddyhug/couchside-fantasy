import { open, type FileHandle } from 'node:fs/promises';

/** The sound inside a 16-bit PCM WAV file: where it starts, how long it is, and how it's laid out. */
export type WavInfo = { channels: number; sampleRate: number; dataStart: number; dataBytes: number };

/** Fills [buf] from [position]; how many bytes the file really had. */
async function readFully(file: FileHandle, buf: Buffer, position: number): Promise<number> {
  let got = 0;
  while (got < buf.length) {
    const { bytesRead } = await file.read(buf, got, buf.length - got, position + got);
    if (bytesRead === 0) break;
    got += bytesRead;
  }
  return got;
}

export async function readWavInfo(file: FileHandle): Promise<WavInfo> {
  const { size } = await file.stat();
  const head = Buffer.alloc(12);
  if ((await readFully(file, head, 0)) < 12 || head.toString('latin1', 0, 4) !== 'RIFF' || head.toString('latin1', 8, 12) !== 'WAVE') {
    throw new Error('not a WAV file');
  }
  let at = 12;
  let format: { channels: number; sampleRate: number } | null = null;
  while (at + 8 <= size) {
    const chunk = Buffer.alloc(8);
    await readFully(file, chunk, at);
    const id = chunk.toString('latin1', 0, 4);
    const length = chunk.readUInt32LE(4);
    if (id === 'fmt ') {
      const fmt = Buffer.alloc(16);
      await readFully(file, fmt, at + 8);
      if (fmt.readUInt16LE(14) !== 16) throw new Error('only 16-bit WAV files are read');
      format = { channels: fmt.readUInt16LE(2), sampleRate: fmt.readUInt32LE(4) };
    } else if (id === 'data') {
      if (!format) throw new Error('a WAV file with no format');
      return { ...format, dataStart: at + 8, dataBytes: Math.min(length, size - at - 8) };
    }
    at += 8 + length + (length % 2);
  }
  throw new Error('a WAV file with no sound');
}

function wavHeader(channels: number, sampleRate: number, dataBytes: number): Buffer {
  const h = Buffer.alloc(44);
  h.write('RIFF', 0, 'latin1');
  h.writeUInt32LE(36 + dataBytes, 4);
  h.write('WAVEfmt ', 8, 'latin1');
  h.writeUInt32LE(16, 16);
  h.writeUInt16LE(1, 20);
  h.writeUInt16LE(channels, 22);
  h.writeUInt32LE(sampleRate, 24);
  h.writeUInt32LE(sampleRate * channels * 2, 28);
  h.writeUInt16LE(channels * 2, 32);
  h.writeUInt16LE(16, 34);
  h.write('data', 36, 'latin1');
  h.writeUInt32LE(dataBytes, 40);
  return h;
}

const FRAMES = 32_768;

/**
 * Puts a song's music and its vocals side by side in one WAV with four channels: music left and right,
 * then vocals left and right. One file means the TV can turn the singer up and down without the two
 * ever drifting apart.
 */
export async function weaveStems(musicPath: string, vocalsPath: string, outPath: string): Promise<void> {
  const music = await open(musicPath, 'r');
  try {
    const vocals = await open(vocalsPath, 'r');
    try {
      const m = await readWavInfo(music);
      const v = await readWavInfo(vocals);
      if (m.channels !== 2 || v.channels !== 2 || m.sampleRate !== v.sampleRate) throw new Error('the two halves of the song do not match');
      const frames = Math.min(Math.floor(m.dataBytes / 4), Math.floor(v.dataBytes / 4));
      if (frames === 0) throw new Error('the split song is empty');
      const out = await open(outPath, 'w');
      try {
        await out.writeFile(wavHeader(4, m.sampleRate, frames * 8));
        const a = Buffer.alloc(FRAMES * 4);
        const b = Buffer.alloc(FRAMES * 4);
        const both = Buffer.alloc(FRAMES * 8);
        for (let at = 0; at < frames; at += FRAMES) {
          const n = Math.min(FRAMES, frames - at);
          const got = await Promise.all([readFully(music, a.subarray(0, n * 4), m.dataStart + at * 4), readFully(vocals, b.subarray(0, n * 4), v.dataStart + at * 4)]);
          if (got[0] < n * 4 || got[1] < n * 4) throw new Error('the split song is cut short');
          for (let i = 0; i < n; i++) {
            a.copy(both, i * 8, i * 4, i * 4 + 4);
            b.copy(both, i * 8 + 4, i * 4, i * 4 + 4);
          }
          await out.writeFile(both.subarray(0, n * 8));
        }
      } finally {
        await out.close();
      }
    } finally {
      await vocals.close();
    }
  } finally {
    await music.close();
  }
}

/** Writes the vocals of a woven file as one channel at half its rate, for a listener that needs a file. */
export async function writeVocals(path: string, outPath: string): Promise<void> {
  const file = await open(path, 'r');
  try {
    const info = await readWavInfo(file);
    if (info.channels !== 4) throw new Error('not a split song');
    const total = Math.floor(info.dataBytes / 16) * 2;
    const out = await open(outPath, 'w');
    try {
      await out.writeFile(wavHeader(1, info.sampleRate / 2, total));
      const buf = Buffer.alloc(FRAMES * 8);
      const one = Buffer.alloc(FRAMES);
      for (let at = 0; at < total; at += FRAMES) {
        const n = Math.min(FRAMES, total - at);
        await readFully(file, buf.subarray(0, n * 8), info.dataStart + at * 8);
        for (let i = 0; i < n; i += 2) {
          const sum = buf.readInt16LE(i * 8 + 4) + buf.readInt16LE(i * 8 + 6) + buf.readInt16LE(i * 8 + 12) + buf.readInt16LE(i * 8 + 14);
          one.writeInt16LE(Math.round(sum / 4), i);
        }
        await out.writeFile(one.subarray(0, n));
      }
    } finally {
      await out.close();
    }
  } finally {
    await file.close();
  }
}

/** The vocals of a woven file, as one channel from -1 to 1, averaged down to a quarter of its rate: enough to find pitch. */
export async function readVocals(path: string): Promise<{ samples: Float32Array; sampleRate: number }> {
  const file = await open(path, 'r');
  try {
    const info = await readWavInfo(file);
    if (info.channels !== 4) throw new Error('not a split song');
    const total = Math.floor(info.dataBytes / 8);
    const samples = new Float32Array(Math.floor(total / 4));
    const buf = Buffer.alloc(FRAMES * 8);
    for (let at = 0; at + 4 <= total; at += FRAMES) {
      const n = Math.min(FRAMES, total - at);
      await readFully(file, buf.subarray(0, n * 8), info.dataStart + at * 8);
      for (let i = 0; i + 4 <= n; i += 4) {
        let sum = 0;
        for (let k = 0; k < 4; k++) sum += buf.readInt16LE((i + k) * 8 + 4) + buf.readInt16LE((i + k) * 8 + 6);
        samples[(at + i) / 4] = sum / 8 / 32_768;
      }
    }
    return { samples, sampleRate: info.sampleRate / 4 };
  } finally {
    await file.close();
  }
}
