import { readFile } from 'node:fs/promises';

/**
 * A lyrics or UltraStar file as text. Most are UTF-8, but many UltraStar files and older .lrc files were
 * saved by Windows programs in its own Western alphabet, where "é" is one byte that isn't UTF-8 at all:
 * read as UTF-8, "Bésame" comes out as "B�same". So what isn't valid UTF-8 is read as Windows-1252.
 */
export function decodeText(bytes: Uint8Array): string {
  if (bytes[0] === 0xff && bytes[1] === 0xfe) return new TextDecoder('utf-16le').decode(bytes);
  if (bytes[0] === 0xfe && bytes[1] === 0xff) return new TextDecoder('utf-16be').decode(bytes);
  try {
    return new TextDecoder('utf-8', { fatal: true }).decode(bytes);
  } catch {
    return new TextDecoder('windows-1252').decode(bytes);
  }
}

export async function readText(file: string): Promise<string> {
  return decodeText(await readFile(file));
}

/** A name as it's searched: small letters, no accents, no apostrophes, anything else that isn't a letter or digit a space. */
export function searchable(text: string): string {
  return text
    .normalize('NFD')
    .replace(/\p{M}+/gu, '')
    .toLowerCase()
    .replace(/['’`´]/g, '')
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim();
}
