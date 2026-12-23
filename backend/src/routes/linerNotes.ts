import type { FastifyInstance, FastifyPluginAsync } from 'fastify';

import { library } from '../lib/library.js';
import { checkRate, linerNotes } from '../lib/linerNotes.js';
import { isLocalTrack } from '../lib/lyrics.js';

/** Credits, related songs and lyric notes for a track (lib/linerNotes.ts). */
export const linerNoteRoutes: FastifyPluginAsync = async (app: FastifyInstance) => {
  app.get('/liner-notes/:id', async (request, reply) => {
    const { id } = request.params as { id: string };
    const track = isLocalTrack(id) ? library.getTrack(id) : undefined;
    if (!track) return reply.code(404).send({ error: 'Track not found' });

    checkRate(request.user!.id);
    return linerNotes(track);
  });
};
