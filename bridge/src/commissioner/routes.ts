import { timingSafeEqual } from 'node:crypto';
import type { FastifyInstance, FastifyRequest } from 'fastify';
import { COMMISSIONER_CATEGORIES, SIDE_BET_STATUSES, type CommissionerCategory, type CommissionerStore, type SideBetStatus } from './store.js';
import { commissionerWebPage } from './page.js';

export type CommissionerRouteDeps = {
  store: CommissionerStore;
  pin?: string;
  onBroadcast?: (post: { leagueId: string; title: string; body: string; author: string }) => void;
};

export function registerCommissionerRoutes(app: FastifyInstance, { store, pin, onBroadcast }: CommissionerRouteDeps): void {
  const checkPin = (req: FastifyRequest, bodyPin?: unknown): boolean => {
    if (!pin) return true;
    const headerPin = typeof req.headers['x-commissioner-pin'] === 'string' ? req.headers['x-commissioner-pin'] : undefined;
    const provided = headerPin ?? (typeof bodyPin === 'string' ? bodyPin : '');
    const a = Buffer.from(provided);
    const b = Buffer.from(pin);
    return a.length === b.length && timingSafeEqual(a, b);
  };

  app.get('/commissioner', async (_req, reply) => {
    return reply.type('text/html; charset=utf-8').send(commissionerWebPage({ pinRequired: Boolean(pin) }));
  });

  app.get('/api/commissioner/posts', async (req, reply) => {
    const q = req.query as Record<string, unknown> | undefined;
    const leagueId = typeof q?.leagueId === 'string' && q.leagueId.trim() ? q.leagueId.trim() : undefined;
    const limit = typeof q?.limit === 'string' ? Number.parseInt(q.limit, 10) : 30;
    const posts = store.list(leagueId, Number.isFinite(limit) ? limit : 30);
    return reply.send({ posts, pinRequired: Boolean(pin) });
  });

  app.post('/api/commissioner/posts', async (req, reply) => {
    const b = (req.body ?? {}) as Record<string, unknown>;
    if (!checkPin(req, b.pin)) return reply.code(403).send({ error: 'Invalid Commissioner PIN' });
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
    if (!checkPin(req, b.pin)) return reply.code(403).send({ error: 'Invalid Commissioner PIN' });
    const { id } = req.params as { id: string };
    const updated = store.setPinned(id, Boolean(b.pinned));
    if (!updated) return reply.code(404).send({ error: 'Post not found' });
    return reply.send({ ok: true });
  });

  app.delete('/api/commissioner/posts/:id', async (req, reply) => {
    if (!checkPin(req)) return reply.code(403).send({ error: 'Invalid Commissioner PIN' });
    const { id } = req.params as { id: string };
    const removed = store.remove(id);
    if (!removed) return reply.code(404).send({ error: 'Post not found' });
    return reply.send({ ok: true });
  });

  app.get('/api/commissioner/polls', async (req, reply) => {
    const q = req.query as Record<string, unknown> | undefined;
    const leagueId = typeof q?.leagueId === 'string' && q.leagueId.trim() ? q.leagueId.trim() : undefined;
    return reply.send({ polls: store.listPolls(leagueId) });
  });

  app.post('/api/commissioner/polls', async (req, reply) => {
    const b = (req.body ?? {}) as Record<string, unknown>;
    if (!checkPin(req, b.pin)) return reply.code(403).send({ error: 'Invalid Commissioner PIN' });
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
    const optionIdx = typeof b.optionIdx === 'number' ? b.optionIdx : Number(b.optionIdx);
    const voterId = typeof b.voterId === 'string' && b.voterId.trim() ? b.voterId.trim() : req.ip || 'web-voter';
    const poll = store.votePoll(id, voterId, optionIdx);
    if (!poll) return reply.code(400).send({ error: 'Invalid poll or option' });
    return reply.send({ poll });
  });

  app.delete('/api/commissioner/polls/:id', async (req, reply) => {
    if (!checkPin(req)) return reply.code(403).send({ error: 'Invalid Commissioner PIN' });
    const { id } = req.params as { id: string };
    const removed = store.removePoll(id);
    if (!removed) return reply.code(404).send({ error: 'Poll not found' });
    return reply.send({ ok: true });
  });

  app.get('/api/commissioner/bets', async (req, reply) => {
    const q = req.query as Record<string, unknown> | undefined;
    const leagueId = typeof q?.leagueId === 'string' && q.leagueId.trim() ? q.leagueId.trim() : undefined;
    return reply.send({ bets: store.listBets(leagueId) });
  });

  app.post('/api/commissioner/bets', async (req, reply) => {
    const b = (req.body ?? {}) as Record<string, unknown>;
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
    if (!checkPin(req)) return reply.code(403).send({ error: 'Invalid Commissioner PIN' });
    const { id } = req.params as { id: string };
    const removed = store.removeBet(id);
    if (!removed) return reply.code(404).send({ error: 'Side bet not found' });
    return reply.send({ ok: true });
  });
}
