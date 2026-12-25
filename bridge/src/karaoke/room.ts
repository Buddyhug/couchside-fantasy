import { randomBytes, randomInt } from 'node:crypto';
import { z } from 'zod';

/**
 * Karaoke rooms: one per paired TV. Guests join from their phones with the room's code, add songs,
 * and singers take turns. Rooms live in memory only: a party's queue doesn't outlast a bridge restart,
 * and nobody's name or song list is kept on disk.
 */

/** Where a queued song plays from: `request` is only a name somebody typed. */
export const SONG_SOURCES = ['request', 'library', 'youtube'] as const;
export type SongSource = (typeof SONG_SOURCES)[number];

export const songSchema = z.object({
  title: z.string().trim().min(1).max(120),
  artist: z.string().trim().max(120).default(''),
  source: z.enum(SONG_SOURCES).default('request'),
  /** The library song's id or the YouTube video id. */
  ref: z.string().trim().max(200).optional(),
});
export type Song = z.infer<typeof songSchema>;

export type Singer = { id: string; name: string; color: number };

export type QueueEntry = {
  id: string;
  singerId: string;
  singerName: string;
  singerColor: number;
  song: Song;
  addedAt: number;
};

export type RoomView = {
  code: string;
  /** Who is singing now, or null between songs. */
  current: QueueEntry | null;
  /** Everyone waiting, in the order they'll sing. */
  queue: QueueEntry[];
  singers: number;
};

/** How many songs one guest can have waiting at once, so one phone can't fill the night. */
export const MAX_WAITING_PER_SINGER = 3;
const MAX_SINGERS = 40;
const MAX_QUEUE = 100;
/** A room nobody touched for this long is closed. */
export const ROOM_IDLE_MS = 12 * 60 * 60_000;
const COLORS = 8;

export class RoomError extends Error {
  constructor(
    readonly code: 'room_full' | 'queue_full' | 'too_many_songs' | 'not_found' | 'not_yours',
    message: string,
  ) {
    super(message);
  }
}

const newId = (): string => randomBytes(9).toString('base64url');

export class KaraokeRoom {
  readonly code: string;
  /** Opens the page that fixes lyrics on the PC. Only the TV shows it, so guests with the code can't. */
  readonly wordsKey = randomBytes(18).toString('base64url');
  private readonly singers = new Map<string, Singer & { token: string; sung: number }>();
  private waiting: QueueEntry[] = [];
  private current: QueueEntry | null = null;
  touchedAt: number;

  constructor(code: string, private readonly now: () => number) {
    this.code = code;
    this.touchedAt = now();
  }

  /** A guest joins (or a phone that lost its token joins again). Returns their token, which they send with every request. */
  join(name: string): { singer: Singer; token: string } {
    if (this.singers.size >= MAX_SINGERS) throw new RoomError('room_full', 'This room is full.');
    const clean = name.replace(/\s+/g, ' ').trim().slice(0, 24) || `Singer ${this.singers.size + 1}`;
    const singer = { id: newId(), name: clean, color: this.singers.size % COLORS, token: randomBytes(18).toString('base64url'), sung: 0 };
    this.singers.set(singer.id, singer);
    this.touch();
    return { singer: { id: singer.id, name: singer.name, color: singer.color }, token: singer.token };
  }

  /** The TV adds a song for someone by name: the singer with that name, or a new one. */
  addAs(name: string, song: Song): QueueEntry {
    const clean = name.replace(/\s+/g, ' ').trim().slice(0, 24) || 'TV';
    const known = [...this.singers.values()].find((s) => s.name.toLowerCase() === clean.toLowerCase());
    const id = known?.id ?? this.join(clean).singer.id;
    return this.add(id, song);
  }

  /** The singer a guest token belongs to, or null. */
  singerFor(token: string): Singer | null {
    for (const s of this.singers.values()) if (s.token === token) return { id: s.id, name: s.name, color: s.color };
    return null;
  }

  add(singerId: string, song: Song): QueueEntry {
    const singer = this.singers.get(singerId);
    if (!singer) throw new RoomError('not_found', 'Join the room first.');
    if (this.waiting.length >= MAX_QUEUE) throw new RoomError('queue_full', 'The queue is full. Try again after a few songs.');
    if (this.waiting.filter((e) => e.singerId === singerId).length >= MAX_WAITING_PER_SINGER) {
      throw new RoomError('too_many_songs', `You already have ${MAX_WAITING_PER_SINGER} songs waiting.`);
    }
    const entry: QueueEntry = { id: newId(), singerId, singerName: singer.name, singerColor: singer.color, song, addedAt: this.now() };
    this.waiting.push(entry);
    this.touch();
    return entry;
  }

  /** A guest takes back one of their own songs. */
  removeOwn(singerId: string, entryId: string): void {
    const entry = this.waiting.find((e) => e.id === entryId);
    if (!entry) throw new RoomError('not_found', 'That song is no longer waiting.');
    if (entry.singerId !== singerId) throw new RoomError('not_yours', "That's someone else's song.");
    this.remove(entryId);
  }

  /** The TV removes any waiting song. */
  remove(entryId: string): void {
    const before = this.waiting.length;
    this.waiting = this.waiting.filter((e) => e.id !== entryId);
    if (this.waiting.length === before) throw new RoomError('not_found', 'That song is no longer waiting.');
    this.touch();
  }

  /**
   * The TV found what a typed request meant: the entry, waiting or being sung, keeps its singer and its
   * place and plays [song] from now on.
   */
  setSong(entryId: string, song: Song): void {
    const entry = this.current?.id === entryId ? this.current : this.waiting.find((e) => e.id === entryId);
    if (!entry) throw new RoomError('not_found', 'That song is no longer waiting.');
    entry.song = song;
    this.touch();
  }

  /** The TV moves a waiting song to the front of the line. */
  playNext(entryId: string): void {
    const entry = this.waiting.find((e) => e.id === entryId);
    if (!entry) throw new RoomError('not_found', 'That song is no longer waiting.');
    this.waiting = [entry, ...this.waiting.filter((e) => e.id !== entryId)];
    // A song moved by hand keeps its place ahead of the turn order.
    this.pinned = entryId;
    this.touch();
  }

  private pinned: string | null = null;

  /** The current song is over (sung or skipped); the next in turn starts. Returns who sings now. */
  next(): QueueEntry | null {
    if (this.current) {
      const s = this.singers.get(this.current.singerId);
      if (s) s.sung += 1;
    }
    const [first] = this.ordered();
    this.current = first ?? null;
    if (first) this.waiting = this.waiting.filter((e) => e.id !== first.id);
    if (this.pinned === first?.id) this.pinned = null;
    this.touch();
    return this.current;
  }

  /** Stops the current song without starting another. */
  stop(): void {
    this.current = null;
    this.touch();
  }

  view(): RoomView {
    return { code: this.code, current: this.current, queue: this.ordered(), singers: this.singers.size };
  }

  /**
   * Turns: a singer's k-th waiting song goes in round (songs they've sung + k). Earlier rounds sing first;
   * within a round, whoever queued first. So someone who just sang waits for everyone else's turn.
   */
  private ordered(): QueueEntry[] {
    const seen = new Map<string, number>();
    const keyed = this.waiting.map((entry) => {
      const nth = seen.get(entry.singerId) ?? 0;
      seen.set(entry.singerId, nth + 1);
      const sung = this.singers.get(entry.singerId)?.sung ?? 0;
      const singing = this.current?.singerId === entry.singerId ? 1 : 0;
      return { entry, round: sung + singing + nth };
    });
    keyed.sort((a, b) => a.round - b.round || a.entry.addedAt - b.entry.addedAt);
    const order = keyed.map((k) => k.entry);
    if (!this.pinned) return order;
    const pin = order.find((e) => e.id === this.pinned);
    return pin ? [pin, ...order.filter((e) => e !== pin)] : order;
  }

  private touch(): void {
    this.touchedAt = this.now();
  }
}

/** Every TV's room, found by device (for the TV) or by code (for guests). */
export class KaraokeRooms {
  private readonly byDevice = new Map<string, KaraokeRoom>();

  constructor(private readonly now: () => number = Date.now) {}

  /** The TV's room, opened the first time it asks. */
  forDevice(deviceId: string): KaraokeRoom {
    this.sweep();
    let room = this.byDevice.get(deviceId);
    if (!room) {
      room = new KaraokeRoom(this.freeCode(), this.now);
      this.byDevice.set(deviceId, room);
    }
    return room;
  }

  /** A fresh room for the TV, with a new code: the old queue and guests are gone. */
  reset(deviceId: string): KaraokeRoom {
    this.byDevice.delete(deviceId);
    return this.forDevice(deviceId);
  }

  byCode(code: string): KaraokeRoom | null {
    this.sweep();
    for (const room of this.byDevice.values()) if (room.code === code) return room;
    return null;
  }

  byWordsKey(key: string): KaraokeRoom | null {
    this.sweep();
    for (const room of this.byDevice.values()) if (room.wordsKey === key) return room;
    return null;
  }

  private freeCode(): string {
    const used = new Set([...this.byDevice.values()].map((r) => r.code));
    for (;;) {
      const code = String(randomInt(1000, 10000));
      if (!used.has(code)) return code;
    }
  }

  private sweep(): void {
    const cutoff = this.now() - ROOM_IDLE_MS;
    for (const [id, room] of this.byDevice) if (room.touchedAt < cutoff) this.byDevice.delete(id);
  }
}
