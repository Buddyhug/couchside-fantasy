/**
 * What the bridge reads from a source's channel list and guide (HANDOFF 4.2 and 4.3), in
 * one shape whatever the source. It never keeps a link: a stream's address and a guide's
 * address can carry the source's login.
 */
export type GuideChannel = {
  /** The source's own id: Xtream's stream_id, or the playlist's channel-id, tvg-id or name. */
  id: string;
  name: string;
  /** As the source numbers it, such as "4.1" or "1203". */
  number?: string;
  /** The playlist group or Xtream category, such as "USA | Sports". */
  group?: string;
  /** The channel's id in the XMLTV guide (tvg-id, or Xtream's epg_channel_id). */
  guideId?: string;
  /** Set when the bridge found guideId itself, from the guide's channel names (epg/automap.ts), rather than the source giving it. */
  guideIdBy?: GuideIdBy;
};

/** How the bridge found a channel's guide id: its id in other letter case, its name, or a close name. */
export type GuideIdBy = 'id-case' | 'name' | 'similar-name';

export type GuideProgram = {
  /** The channel's id in the XMLTV guide. */
  channel: string;
  /** ISO-8601 UTC. */
  start: string;
  /** ISO-8601 UTC. Left out when the guide leaves it out. */
  stop?: string;
  title: string;
  subTitle?: string;
  desc?: string;
  categories?: string[];
};

/** Why a source's channels or guide couldn't be read. Never holds a link, which can carry a login. */
export class GuideError extends Error {
  constructor(
    message: string,
    readonly reason: 'http' | 'network' | 'timeout' | 'too-big' | 'format' | 'login',
    readonly status?: number,
  ) {
    super(message);
    this.name = 'GuideError';
  }
}

/** Why a read failed, for people and recordings: a GuideError's message, which never holds a link, or else only the error's kind. */
export function whyItFailed(err: unknown): string {
  if (err instanceof GuideError) return err.message;
  return `something went wrong (${err instanceof Error ? err.name : typeof err})`;
}
