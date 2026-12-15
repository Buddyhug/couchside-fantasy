import type { GuideChannel } from './types.js';

/** What readM3u found: the live channels, and the guide the playlist names, if any. */
export type M3uRead = {
  channels: GuideChannel[];
  /** The playlist's own guide link (url-tvg or x-tvg-url), as Channels DVR gives it. It can carry a login: never log it. */
  guideUrl?: string;
  /** Entries left out: films and series in an IPTV playlist, or entries without a name. */
  skipped: number;
};

const ATTRIBUTE = /([A-Za-z0-9_-]+)="([^"]*)"/g;

/**
 * The live channels in an M3U playlist, read line by line as it arrives. It keeps each
 * channel's name, number, group and guide id, never its stream link, which can carry a
 * login. Films and series in an IPTV playlist (links under /movie/ or /series/) are
 * left out.
 */
export async function readM3u(lines: AsyncIterable<string>): Promise<M3uRead> {
  const channels: GuideChannel[] = [];
  let guideUrl: string | undefined;
  let skipped = 0;
  let pending: GuideChannel | undefined;
  let group: string | undefined;
  let first = true;

  for await (const raw of lines) {
    const line = (first ? raw.replace(/^﻿/, '') : raw).trim();
    first = false;
    if (!line) continue;
    if (line.startsWith('#EXTM3U')) {
      const header = attributesOf(line);
      guideUrl = (header['url-tvg'] ?? header['x-tvg-url'])?.split(',')[0]?.trim() || undefined;
    } else if (line.startsWith('#EXTINF')) {
      if (pending) skipped++;
      pending = channelOf(line);
      if (!pending) skipped++;
    } else if (line.startsWith('#EXTGRP:')) {
      // Its entry's group, written just before or after the entry's #EXTINF.
      group = line.slice('#EXTGRP:'.length).trim() || undefined;
    } else if (line.startsWith('#')) {
      continue;
    } else if (pending) {
      // The link itself is only looked at, never kept.
      if (/\/(movie|series)\//i.test(line)) skipped++;
      else channels.push(group && !pending.group ? { ...pending, group } : pending);
      pending = undefined;
      group = undefined;
    }
  }
  if (pending) skipped++;
  return guideUrl ? { channels, guideUrl, skipped } : { channels, skipped };
}

/** One #EXTINF line as a channel: the name after the first comma outside quotes, and its attributes. */
function channelOf(line: string): GuideChannel | undefined {
  const comma = commaOutsideQuotes(line);
  const name = comma < 0 ? '' : line.slice(comma + 1).trim();
  const attributes = attributesOf(comma < 0 ? line : line.slice(0, comma));
  const shown = name || attributes['tvg-name'] || '';
  if (!shown) return undefined;
  const channel: GuideChannel = { id: attributes['channel-id'] || attributes['tvg-id'] || shown, name: shown };
  const number = attributes['channel-number'] || attributes['tvg-chno'];
  if (number) channel.number = number;
  if (attributes['group-title']) channel.group = attributes['group-title'];
  if (attributes['tvg-id']) channel.guideId = attributes['tvg-id'];
  return channel;
}

function attributesOf(text: string): Record<string, string> {
  const found: Record<string, string> = {};
  for (const [, key, value] of text.matchAll(ATTRIBUTE)) {
    const name = key!.toLowerCase();
    if (!(name in found)) found[name] = value!.trim();
  }
  return found;
}

function commaOutsideQuotes(line: string): number {
  let quoted = false;
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (c === '"') quoted = !quoted;
    else if (c === ',' && !quoted) return i;
  }
  return -1;
}
