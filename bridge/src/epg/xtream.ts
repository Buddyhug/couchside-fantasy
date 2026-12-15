import type { GuideChannel } from './types.js';

/**
 * An Xtream Codes login. Its URLs carry the username and password, so none of them is
 * ever logged or recorded: `host` names the server instead.
 */
export type XtreamLogin = { server: string; host: string; username: string; password: string };

const ENDPOINTS = ['/get.php', '/player_api.php', '/xmltv.php', '/panel_api.php'];

/**
 * A login from .env's three values, tidied as the TV apps tidy it: the server may come
 * without a scheme (`example.com:8080` means http) or as a whole link from the provider,
 * whose endpoint and query are dropped. A link that carries the username and password
 * stands in for the other two values when they're empty.
 */
export function xtreamLogin(server: string, username = '', password = ''): XtreamLogin | { problem: string } {
  let text = server.trim();
  if (!text) return { problem: 'XTREAM_SERVER is empty.' };
  if (!text.includes('://')) text = `http://${text}`;
  let url: URL;
  try {
    url = new URL(text);
  } catch {
    return { problem: "XTREAM_SERVER isn't an address, such as http://your.provider:8080." };
  }
  if ((url.protocol !== 'http:' && url.protocol !== 'https:') || !url.hostname) {
    return { problem: "XTREAM_SERVER isn't an http or https address." };
  }
  const user = username.trim() || queryValue(url, 'username');
  const pass = password.trim() || queryValue(url, 'password');
  if (!user || !pass) return { problem: 'XTREAM_USERNAME and XTREAM_PASSWORD are needed with XTREAM_SERVER.' };

  let path = url.pathname.replace(/\/+$/, '');
  const endpoint = ENDPOINTS.find((e) => path.toLowerCase().endsWith(e));
  if (endpoint) path = path.slice(0, -endpoint.length);
  path = path.replace(/\/+$/, '');
  return { server: `${url.protocol}//${url.host}${path}`, host: url.hostname, username: user, password: pass };
}

function queryValue(url: URL, name: string): string {
  for (const [key, value] of url.searchParams) if (key.toLowerCase() === name && value.trim()) return value.trim();
  return '';
}

/** player_api.php with the login and the given action. It carries the login: never log it. */
export function xtreamApiUrl(login: XtreamLogin, action?: string): string {
  const query = new URLSearchParams({ username: login.username, password: login.password });
  if (action) query.set('action', action);
  return `${login.server}/player_api.php?${query}`;
}

/** The provider's XMLTV guide. It carries the login: never log it. */
export function xtreamGuideUrl(login: XtreamLogin): string {
  return `${login.server}/xmltv.php?${new URLSearchParams({ username: login.username, password: login.password })}`;
}

/** Where a login reads from, for logs and recordings: the server and endpoint, never the login. */
export function xtreamPlace(login: XtreamLogin, endpoint: 'player_api.php' | 'xmltv.php'): string {
  return `${login.server}/${endpoint}`;
}

export type XtreamAccount = { ok: true; status: string; maxConnections?: number } | { ok: false; why: string };

/** What player_api.php says about the login, from its user_info. */
export function xtreamAccount(answer: unknown): XtreamAccount {
  const info = record(record(answer)?.user_info);
  if (!info) return { ok: false, why: "its answer wasn't an Xtream account" };
  const auth = String(info.auth ?? '');
  if (auth !== '1') return { ok: false, why: 'it turned the username and password down' };
  const status = typeof info.status === 'string' ? info.status : 'Active';
  if (status.toLowerCase() !== 'active') return { ok: false, why: `it says the account is ${status.toLowerCase()}` };
  const max = Number(info.max_connections);
  return Number.isInteger(max) && max > 0 ? { ok: true, status, maxConnections: max } : { ok: true, status };
}

/**
 * The live channels from get_live_streams, with their group names from
 * get_live_categories. Providers write ids and numbers as numbers or strings, and leave
 * fields null or out, so each is read with care; entries without an id or name are left out.
 */
export function xtreamChannels(categories: unknown, streams: unknown): { channels: GuideChannel[]; skipped: number } {
  const groups = new Map<string, string>();
  for (const item of Array.isArray(categories) ? categories : []) {
    const category = record(item);
    const id = idOf(category?.category_id);
    const name = textOf(category?.category_name);
    if (id && name) groups.set(id, name);
  }

  const channels: GuideChannel[] = [];
  let skipped = 0;
  for (const item of Array.isArray(streams) ? streams : []) {
    const stream = record(item);
    const id = idOf(stream?.stream_id);
    const name = textOf(stream?.name);
    if (!stream || !id || !name) {
      skipped++;
      continue;
    }
    const channel: GuideChannel = { id, name };
    const number = idOf(stream.num);
    if (number) channel.number = number;
    const category = idOf(stream.category_id);
    const group = category ? groups.get(category) : undefined;
    if (group) channel.group = group;
    const guideId = textOf(stream.epg_channel_id);
    if (guideId) channel.guideId = guideId;
    channels.push(channel);
  }
  return { channels, skipped };
}

function record(value: unknown): Record<string, unknown> | undefined {
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : undefined;
}

/** An id or number written as a number or a string: "101", 101 → "101". */
function idOf(value: unknown): string | undefined {
  if (typeof value === 'number' && Number.isFinite(value)) return String(value);
  if (typeof value === 'string' && value.trim()) return value.trim();
  return undefined;
}

function textOf(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.replace(/\s+/g, ' ').trim() : undefined;
}
