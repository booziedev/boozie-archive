import type { FastifyInstance, FastifyPluginAsync } from 'fastify';

import { forgetDevice, listDevices, lookupTracks, renameDevice, reportDevice, sendCommand } from '../lib/devices.js';

/** Remote control between a member's own devices (lib/devices.ts). */
export const deviceRoutes: FastifyPluginAsync = async (app: FastifyInstance) => {
  // A device checking in, and collecting the commands waiting for it.
  app.put('/devices/self', async (request) => reportDevice(request.user!.id, request.body));

  app.get('/devices', async (request) => ({ devices: await listDevices(request.user!.id) }));

  app.post('/devices/:id/commands', async (request, reply) => {
    await sendCommand(request.user!.id, (request.params as { id: string }).id, request.body);
    return reply.code(202).send({ ok: true });
  });

  // Track ids → tracks, for starting or taking over a queue that another device sent.
  app.post('/devices/tracks', async (request) => ({ tracks: lookupTracks(request.body) }));

  app.patch('/devices/:id', async (request) => ({
    device: await renameDevice(request.user!.id, (request.params as { id: string }).id, request.body),
  }));

  app.delete('/devices/:id', async (request) => {
    await forgetDevice(request.user!.id, (request.params as { id: string }).id);
    return { ok: true };
  });
};
