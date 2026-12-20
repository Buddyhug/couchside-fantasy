import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { COMMISSIONER_CATEGORIES, SIDE_BET_STATUSES, type CommissionerCategory, type CommissionerStore, type SideBetStatus } from './store.js';
import { commissionerWebPage } from './page.js';
import { PinGuard, pinOf, type PinCheck } from './pin.js';

export type CommissionerRouteDeps = {
  store: CommissionerStore;
  /** COMMISSIONER_PIN. Without it, nothing that only the commissioner may do is allowed. */
  pin?: string;
  /** Checks the PIN and locks out guessing. Shared with the standings route; made from `pin` when left out. */
  pinGuard?: PinGuard;
  /** A paired TV or phone's device ID from its bearer token, or null. */
  authenticateDevice?: (req: FastifyRequest) => string | null;
  /** A leaguemate signed in on the chat page (Yahoo session cookie): an ID for them, or null. */
  authenticateMember?: (req: FastifyRequest) => string | null;
  onBroadcast?: (post: { leagueId: string; title: string; body: string; author: string }) => void;
};

/** Who is asking. Votes are counted per `id`, so nobody can vote twice by naming another voter. */
type Caller = { role: 'commissioner' | 'device' | 'member'; id: string };

export function registerCommissionerRoutes(
  app: FastifyInstance,
  { store, pin, pinGuard, authenticateDevice, authenticateMember, onBroadcast }: CommissionerRouteDeps,
): void {
  const guard = pinGuard ?? new PinGuard(pin ? { pin } : {});
  const checkPin = (req: FastifyRequest, bodyPin?: unknown) => guard.check(req.ip, pinOf(req.headers, bodyPin));
  const tooMany = (reply: FastifyReply, retryAfterSec: number) =>
    void reply
      .code(429)
      .header('Retry-After', String(retryAfterSec))
      .send({ error: 'too_many_pin_attempts', message: 'Too many wrong PINs. Try again in a few minutes.' });

  const caller = (req: FastifyRequest, pinResult: PinCheck): Caller | null => {
    if (pinResult.result === 'ok') return { role: 'commissioner', id: 'commissioner' };
    const device = authenticateDevice?.(req);
    if (device) return { role: 'device', id: `device:${device}` };
    const member = authenticateMember?.(req);
    if (member) return { role: 'member', id: `member:${member}` };
    return null;
  };

  /** Posts, polls and deleting bets: the commissioner only, which needs COMMISSIONER_PIN set. */
  const commissionerOnly = (req: FastifyRequest, reply: FastifyReply, bodyPin?: unknown): boolean => {
    const checked = checkPin(req, bodyPin);
    if (checked.result === 'ok') return true;
    if (checked.result === 'locked') {
      tooMany(reply, checked.retryAfterSec);
      return false;
    }
    void (guard.enabled
      ? reply.code(403).send({ error: 'Invalid Commissioner PIN' })
      : reply.code(403).send({ error: 'commissioner_disabled', message: "Set COMMISSIONER_PIN in the bridge's .env to post, run polls or remove bets." }));
    return false;
  };

  /** Reading, voting and side bets: the commissioner, a paired device, or a signed-in leaguemate. */
  const leagueOnly = (req: FastifyRequest, reply: FastifyReply, bodyPin?: unknown): Caller | null => {
    const checked = checkPin(req, bodyPin);
    const who = caller(req, checked);
    if (!who && checked.result === 'locked') tooMany(reply, checked.retryAfterSec);
    else if (!who) void reply.code(401).send({ error: 'unauthorized', message: 'Pair this device, sign in on the chat page, or enter the Commissioner PIN.' });
    return who;
  };

  app.get('/commissioner', async (_req, reply) => {
    return reply.type('text/html; charset=utf-8').send(commissionerWebPage({ pinRequired: true, enabled: Boolean(pin) }));
  });

  app.get('/api/commissioner/posts', async (req, reply) => {
    if (!leagueOnly(req, reply)) return reply;
    const q = req.query as Record<string, unknown> | undefined;
    const leagueId = typeof q?.leagueId === 'string' && q.leagueId.trim() ? q.leagueId.trim() : undefined;
    const limit = typeof q?.limit === 'string' ? Number.parseInt(q.limit, 10) : 30;
    const posts = store.list(leagueId, Number.isFinite(limit) ? limit : 30);
    return reply.send({ posts, pinRequired: true });
  });

  app.post('/api/commissioner/posts', async (req, reply) => {
    const b = (req.body ?? {}) as Record<string, unknown>;
    if (!commissionerOnly(req, reply, b.pin)) return reply;
    const title = typeof b.title === 'string' ? b.title.trim() : '';
    const body = typeof b.body === 'string' ? b.body.trim() : '';
    if (!title || !body) return reply.code(400).send({ error: 'Title and body are required' });
    const rawCat = typeof b.category === 'string' ? b.category : 'update';
    const category: CommissionerCategory = COMMISSIONER_CATEGORIES.includes(rawCat as CommissionerCategory)
      ? (rawCat as CommissionerCategory)
      : 'update';
    const post = store.create({
      leagueId: typeof b.leagueId === 'string' ? b.leagueId : 'all',
      title,
      body,
      category,
      pinned: Boolean(b.pinned),
      author: typeof b.author === 'string' ? b.author : 'Commissioner',
    });
    if (b.broadcast && onBroadcast) {
      onBroadcast({ leagueId: post.leagueId, title: post.title, body: post.body, author: post.author });
    }
    return reply.code(201).send({ post });
  });

  app.patch('/api/commissioner/posts/:id', async (req, reply) => {
    const b = (req.body ?? {}) as Record<string, unknown>;
    if (!commissionerOnly(req, reply, b.pin)) return reply;
    const { id } = req.params as { id: string };
    const updated = store.setPinned(id, Boolean(b.pinned));
    if (!updated) return reply.code(404).send({ error: 'Post not found' });
    return reply.send({ ok: true });
  });

  app.delete('/api/commissioner/posts/:id', async (req, reply) => {
    if (!commissionerOnly(req, reply)) return reply;
    const { id } = req.params as { id: string };
    const removed = store.remove(id);
    if (!removed) return reply.code(404).send({ error: 'Post not found' });
    return reply.send({ ok: true });
  });

  app.get('/api/commissioner/polls', async (req, reply) => {
    if (!leagueOnly(req, reply)) return reply;
    const q = req.query as Record<string, unknown> | undefined;
    const leagueId = typeof q?.leagueId === 'string' && q.leagueId.trim() ? q.leagueId.trim() : undefined;
    return reply.send({ polls: store.listPolls(leagueId) });
  });

  app.post('/api/commissioner/polls', async (req, reply) => {
    const b = (req.body ?? {}) as Record<string, unknown>;
    if (!commissionerOnly(req, reply, b.pin)) return reply;
    const question = typeof b.question === 'string' ? b.question.trim() : '';
    const options = Array.isArray(b.options) ? b.options.filter((x): x is string => typeof x === 'string') : [];
    if (!question || options.length < 2) return reply.code(400).send({ error: 'Question and at least 2 options are required' });
    const poll = store.createPoll({
      leagueId: typeof b.leagueId === 'string' ? b.leagueId : 'all',
      question,
      options,
    });
    return reply.code(201).send({ poll });
  });

  app.post('/api/commissioner/polls/:id/vote', async (req, reply) => {
    const { id } = req.params as { id: string };
    const b = (req.body ?? {}) as Record<string, unknown>;
    const who = leagueOnly(req, reply, b.pin);
    if (!who) return reply;
    const optionIdx = typeof b.optionIdx === 'number' ? b.optionIdx : Number(b.optionIdx);
    // One vote per caller. A voterId in the body is ignored: it let anyone vote as often as they liked.
    const voterId = who.id;
    const poll = store.votePoll(id, voterId, optionIdx);
    if (!poll) return reply.code(400).send({ error: 'Invalid poll or option' });
    return reply.send({ poll });
  });

  app.delete('/api/commissioner/polls/:id', async (req, reply) => {
    if (!commissionerOnly(req, reply)) return reply;
    const { id } = req.params as { id: string };
    const removed = store.removePoll(id);
    if (!removed) return reply.code(404).send({ error: 'Poll not found' });
    return reply.send({ ok: true });
  });

  app.get('/api/commissioner/bets', async (req, reply) => {
    if (!leagueOnly(req, reply)) return reply;
    const q = req.query as Record<string, unknown> | undefined;
    const leagueId = typeof q?.leagueId === 'string' && q.leagueId.trim() ? q.leagueId.trim() : undefined;
    return reply.send({ bets: store.listBets(leagueId) });
  });

  app.post('/api/commissioner/bets', async (req, reply) => {
    const b = (req.body ?? {}) as Record<string, unknown>;
    if (!leagueOnly(req, reply, b.pin)) return reply;
    const title = typeof b.title === 'string' ? b.title.trim() : '';
    const stakes = typeof b.stakes === 'string' ? b.stakes.trim() : 'Bragging rights';
    const proposer = typeof b.proposer === 'string' ? b.proposer.trim() : 'Commissioner';
    const opponent = typeof b.opponent === 'string' ? b.opponent.trim() : '';
    if (!title) return reply.code(400).send({ error: 'Bet title is required' });
    const bet = store.createBet({
      leagueId: typeof b.leagueId === 'string' ? b.leagueId : 'all',
      title,
      stakes,
      proposer,
      opponent,
    });
    if (b.broadcast && onBroadcast) {
      onBroadcast({
        leagueId: bet.leagueId,
        title: `Side Bet (${bet.stakes})`,
        body: `${bet.proposer}: ${bet.title}`,
        author: bet.proposer,
      });
    }
    return reply.code(201).send({ bet });
  });

  app.patch('/api/commissioner/bets/:id', async (req, reply) => {
    const { id } = req.params as { id: string };
    const b = (req.body ?? {}) as Record<string, unknown>;
    if (!leagueOnly(req, reply, b.pin)) return reply;
    const rawStatus = typeof b.status === 'string' ? b.status : undefined;
    const status = rawStatus && SIDE_BET_STATUSES.includes(rawStatus as SideBetStatus) ? (rawStatus as SideBetStatus) : undefined;
    const updated = store.updateBet(id, {
      ...(status ? { status } : {}),
      ...(typeof b.opponent === 'string' ? { opponent: b.opponent } : {}),
      ...(typeof b.winner === 'string' ? { winner: b.winner } : {}),
    });
    if (!updated) return reply.code(404).send({ error: 'Side bet not found' });
    if (status === 'settled' && updated.winner && onBroadcast) {
      onBroadcast({
        leagueId: updated.leagueId,
        title: 'Side Bet Settled',
        body: `${updated.winner} wins "${updated.title}" (${updated.stakes})!`,
        author: updated.winner,
      });
    }
    return reply.send({ bet: updated });
  });

  app.delete('/api/commissioner/bets/:id', async (req, reply) => {
    if (!commissionerOnly(req, reply)) return reply;
    const { id } = req.params as { id: string };
    const removed = store.removeBet(id);
    if (!removed) return reply.code(404).send({ error: 'Side bet not found' });
    return reply.send({ ok: true });
  });
}
