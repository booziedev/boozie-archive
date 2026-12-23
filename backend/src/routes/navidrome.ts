import type { FastifyInstance, FastifyPluginAsync } from 'fastify';

import { importNavidromePlaylists, listNavidromePlaylists, navidromeEnabled } from '../lib/navidrome.js';

/**
 * Importing playlists from Navidrome (lib/navidrome.ts).
 *
 * Listing uses POST rather than GET because the member's Navidrome password
 * travels in the body: it must never end up in a URL, a log line or a cache.
 */
export const navidromeRoutes: FastifyPluginAsync = async (app: FastifyInstance) => {
  /** Whether the admin has set NAVIDROME_URL; the button is hidden otherwise. */
  app.get('/navidrome', async () => ({ enabled: navidromeEnabled() }));

  app.post('/navidrome/playlists', async (request) => {
    const body = (request.body ?? {}) as Record<string, unknown>;
    return { playlists: await listNavidromePlaylists(request.user!.id, body) };
  });

  app.post('/navidrome/import', async (request) => {
    const body = (request.body ?? {}) as Record<string, unknown>;
    return importNavidromePlaylists(request.user!.id, body);
  });
};
