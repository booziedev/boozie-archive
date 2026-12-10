import type { FastifyInstance, FastifyPluginAsync } from 'fastify';

import { getLayout, onThisDay, rediscover, resetLayout, saveLayout } from '../lib/home.js';

/** The member's Home/Library layout and the Home sections the server works out (lib/home.ts). */
export const homeRoutes: FastifyPluginAsync = async (app: FastifyInstance) => {
  const limitOf = (q: unknown, fallback: number) => {
    const n = Number((q as { limit?: unknown } | undefined)?.limit);
    return Number.isFinite(n) ? Math.min(40, Math.max(1, Math.round(n))) : fallback;
  };

  app.get('/home/layout', async (request) => ({ layout: await getLayout(request.user!.id) }));

  app.put('/home/layout', async (request) => ({ layout: await saveLayout(request.user!.id, request.body) }));

  app.delete('/home/layout', async (request) => ({ layout: await resetLayout(request.user!.id) }));

  app.get('/home/rediscover', async (request) => ({
    albums: await rediscover(request.user!.id, limitOf(request.query, 12)),
  }));

  app.get('/home/on-this-day', async (request) => ({
    plays: await onThisDay(request.user!.id, limitOf(request.query, 8)),
  }));
};
