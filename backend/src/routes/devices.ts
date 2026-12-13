import type { FastifyInstance, FastifyPluginAsync, FastifyReply } from 'fastify';

import {
  forgetDevice,
  listDevices,
  listVersion,
  lookupTracks,
  renameDevice,
  reportDevice,
  sendCommand,
  waitForCommands,
  waitForDevices,
} from '../lib/devices.js';

/**
 * Aborts when the client goes away, so a long-poll stops waiting for nobody.
 * The response's close, not the request's: a request "closes" as soon as it
 * has been read, which would end every wait at once.
 */
function closedSignal(reply: FastifyReply): AbortSignal {
  const controller = new AbortController();
  reply.raw.once('close', () => {
    if (!reply.raw.writableFinished) controller.abort();
  });
  return controller.signal;
}

/** Remote control between a member's own devices (lib/devices.ts). */
export const deviceRoutes: FastifyPluginAsync = async (app: FastifyInstance) => {
  // A device checking in, and collecting the commands waiting for it.
  app.put('/devices/self', async (request) => reportDevice(request.user!.id, request.body));

  // A device's long-poll: answers the moment a command for it arrives.
  app.get('/devices/self/commands', async (request, reply) =>
    waitForCommands(request.user!.id, (request.query as { deviceId?: unknown }).deviceId, closedSignal(reply)),
  );

  // The member's devices. With ?since=<version>, waits until the list changes (a remote's long-poll).
  app.get('/devices', async (request, reply) => {
    const since = (request.query as { since?: unknown }).since;
    if (since !== undefined) return waitForDevices(request.user!.id, since, closedSignal(reply));
    return { devices: await listDevices(request.user!.id), version: listVersion(request.user!.id) };
  });

  app.post('/devices/:id/commands', async (request, reply) => {
    const id = await sendCommand(request.user!.id, (request.params as { id: string }).id, request.body);
    return reply.code(202).send({ ok: true, id });
  });

  // Track ids → tracks, for taking over a queue another device was playing.
  app.post('/devices/tracks', async (request) => ({ tracks: lookupTracks(request.body) }));

  app.patch('/devices/:id', async (request) => ({
    device: await renameDevice(request.user!.id, (request.params as { id: string }).id, request.body),
  }));

  app.delete('/devices/:id', async (request) => {
    await forgetDevice(request.user!.id, (request.params as { id: string }).id);
    return { ok: true };
  });
};
