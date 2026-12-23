import { pool } from '../db/pool.js';
import { AuthError } from './auth.js';
import { library } from './library.js';
import type { Track } from '../types.js';

/**
 * Remote control between one member's own devices: the Android app, the
 * Windows app and any signed-in browser.
 *
 * Every device reports itself (an id it made up, a name, what it's playing)
 * with PUT /api/devices/self, and the same request hands back any commands
 * waiting for it. Another device of the *same account* lists them and queues
 * commands; nothing here ever crosses accounts, and the device id alone grants
 * nothing, because every query is also scoped by the signed-in user.
 *
 * There are no sockets (iOS kills them in the background). Instead a device
 * keeps one long-poll open (GET /api/devices/self/commands): the request waits
 * here until a command for it arrives, or ~20 s pass, and the device asks
 * again. A remote does the same for the device list (GET /api/devices?since=).
 * Both wake through the in-memory notifiers below, which is safe because the
 * server is exactly one process. Plain check-ins (PUT /api/devices/self) still
 * report state and still hand over any commands, as the fallback.
 */

export const DEVICE_KINDS = ['android', 'windows', 'web'] as const;
export type DeviceKind = (typeof DEVICE_KINDS)[number];

export const DEVICE_COMMANDS = [
  'play',
  'pause',
  'toggle',
  'next',
  'previous',
  'seek',
  'volume',
  'shuffle',
  'repeat',
  'playTracks',
  'queueAdd',
  'queueRemove',
  'queueMove',
  'jump',
] as const;
export type DeviceCommandName = (typeof DEVICE_COMMANDS)[number];

/** One queue entry as a device reports it; enough to draw the remote's list. */
export interface DeviceQueueItem {
  id: string;
  title: string;
  artist: string;
  coverId: string | null;
}

/** What a device says it's doing. Everything is optional: an idle device sends little. */
export interface DeviceState {
  trackId: string | null;
  title: string;
  artist: string;
  album: string;
  albumId: string | null;
  coverId: string | null;
  durationMs: number;
  positionMs: number;
  playing: boolean;
  volume: number;
  shuffle: boolean;
  repeat: 'off' | 'all' | 'one';
  /** A window of the queue (at most 300 entries), starting `offset` entries in. */
  queue: DeviceQueueItem[];
  offset: number;
  index: number;
  /** The last command this device carried out, so a remote knows its change has landed. */
  ack: string | null;
  /** Server time when the position above was true; a remote extrapolates from it. */
  reportedAt: string;
}

export interface Device {
  id: string;
  name: string;
  kind: DeviceKind;
  controllable: boolean;
  /** Null when the device is hidden from remotes or hasn't played anything. */
  state: DeviceState | null;
  seenAt: string;
}

export interface DeviceCommand {
  id: string;
  command: DeviceCommandName;
  args: Record<string, unknown> | null;
}

/** A device is listed while it has checked in this recently. */
const LIVE_SECONDS = 75;
/** After a command, the target checks in every second for this long. */
const WARM_SECONDS = 60;
/** Unclaimed commands older than this are stale: the remote has moved on. */
const COMMAND_TTL_SECONDS = 30;
const MAX_QUEUE = 300;
const MAX_TRACKS_PER_COMMAND = 500;

const ID_PATTERN = /^[A-Za-z0-9_-]{12,64}$/;

/** How long a long-poll waits before answering empty-handed. Under proxy idle limits. */
export const WAIT_MS = 20_000;

/*
 * Who's waiting. One open command wait per device (a newer one replaces it),
 * and a list version per account that any change bumps, so a remote waiting on
 * the list hears about it at once.
 */
const commandWaiters = new Map<string, () => void>();
const listWaiters = new Map<string, Set<() => void>>();
const listVersions = new Map<string, number>();
const MAX_LIST_WAITERS = 12;

const waitKey = (userId: string, deviceId: string) => `${userId}:${deviceId}`;

function wakeCommands(userId: string, deviceId: string) {
  const wake = commandWaiters.get(waitKey(userId, deviceId));
  if (wake) wake();
}

function bumpList(userId: string) {
  listVersions.set(userId, (listVersions.get(userId) ?? 0) + 1);
  const waiting = listWaiters.get(userId);
  if (waiting) for (const wake of [...waiting]) wake();
}

export function listVersion(userId: string): number {
  return listVersions.get(userId) ?? 0;
}

/** Resolves when woken or after `ms`; `onAbort` lets a closed request stop waiting early. */
function sleepUntilWoken(register: (wake: () => void) => () => void, ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve) => {
    let done = false;
    const finish = () => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      unregister();
      resolve();
    };
    const timer = setTimeout(finish, ms);
    const unregister = register(finish);
    signal?.addEventListener('abort', finish, { once: true });
  });
}

function text(value: unknown, max: number): string {
  return typeof value === 'string' ? value.replace(/[\u0000-\u001f\u007f]/g, ' ').trim().slice(0, max) : '';
}

function optionalId(value: unknown): string | null {
  const s = text(value, 200);
  return s ? s : null;
}

function num(value: unknown, min: number, max: number, fallback: number): number {
  const n = Number(value);
  return Number.isFinite(n) ? Math.min(max, Math.max(min, n)) : fallback;
}

export function checkDeviceId(value: unknown): string {
  if (typeof value !== 'string' || !ID_PATTERN.test(value)) {
    throw new AuthError('That device id is not valid.', 400, 'bad_device');
  }
  return value;
}

/** Keeps only the fields we know, in the sizes we allow: tags are arbitrary text. */
function cleanState(raw: unknown): DeviceState | null {
  if (!raw || typeof raw !== 'object') return null;
  const r = raw as Record<string, unknown>;
  const queue = Array.isArray(r.queue)
    ? r.queue.slice(0, MAX_QUEUE).flatMap((item): DeviceQueueItem[] => {
        if (!item || typeof item !== 'object') return [];
        const q = item as Record<string, unknown>;
        const id = optionalId(q.id);
        return id ? [{ id, title: text(q.title, 300), artist: text(q.artist, 300), coverId: optionalId(q.coverId) }] : [];
      })
    : [];
  const repeat = r.repeat === 'all' || r.repeat === 'one' ? r.repeat : 'off';
  return {
    trackId: optionalId(r.trackId),
    title: text(r.title, 300),
    artist: text(r.artist, 300),
    album: text(r.album, 300),
    albumId: optionalId(r.albumId),
    coverId: optionalId(r.coverId),
    durationMs: Math.round(num(r.durationMs, 0, 24 * 3600_000, 0)),
    positionMs: Math.round(num(r.positionMs, 0, 24 * 3600_000, 0)),
    playing: r.playing === true,
    volume: num(r.volume, 0, 1, 1),
    shuffle: r.shuffle === true,
    repeat,
    queue,
    offset: Math.round(num(r.offset, 0, 100_000, 0)),
    index: Math.round(num(r.index, -1, MAX_QUEUE, -1)),
    ack: typeof r.ack === 'string' && /^\d{1,20}$/.test(r.ack) ? r.ack : null,
    reportedAt: new Date().toISOString(),
  };
}

function cleanArgs(command: DeviceCommandName, raw: unknown): Record<string, unknown> | null {
  const r = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : {};
  const ids = (value: unknown) =>
    Array.isArray(value) ? value.slice(0, MAX_TRACKS_PER_COMMAND).map((v) => optionalId(v)).filter((v): v is string => !!v) : [];
  switch (command) {
    case 'seek':
      return { positionMs: Math.round(num(r.positionMs, 0, 24 * 3600_000, 0)) };
    case 'volume':
      return { value: num(r.value, 0, 1, 1) };
    case 'shuffle':
      return { on: r.on === true };
    case 'repeat':
      return { mode: r.mode === 'all' || r.mode === 'one' ? r.mode : 'off' };
    case 'playTracks': {
      const trackIds = ids(r.trackIds);
      if (trackIds.length === 0) throw new AuthError('Nothing to play.', 400, 'bad_command');
      return {
        trackIds,
        index: Math.round(num(r.index, 0, trackIds.length - 1, 0)),
        positionMs: Math.round(num(r.positionMs, 0, 24 * 3600_000, 0)),
        shuffle: r.shuffle === true,
      };
    }
    case 'queueAdd': {
      const trackIds = ids(r.trackIds);
      if (trackIds.length === 0) throw new AuthError('Nothing to add.', 400, 'bad_command');
      return { trackIds, next: r.next === true };
    }
    // Positions count from the start of the whole queue, not the reported window.
    case 'queueRemove':
    case 'jump':
      return { index: Math.round(num(r.index, 0, 100_000, 0)) };
    case 'queueMove':
      return { from: Math.round(num(r.from, 0, 100_000, 0)), to: Math.round(num(r.to, 0, 100_000, 0)) };
    default:
      return null;
  }
}

/*
 * A remote fires commands as fast as someone can tap or drag a slider, so
 * each account gets a small allowance: a burst, refilled every second.
 */
const BURST = 20;
const PER_SECOND = 8;
const buckets = new Map<string, { tokens: number; at: number }>();

function allow(userId: string): boolean {
  const now = Date.now();
  const bucket = buckets.get(userId) ?? { tokens: BURST, at: now };
  bucket.tokens = Math.min(BURST, bucket.tokens + ((now - bucket.at) / 1000) * PER_SECOND);
  bucket.at = now;
  buckets.set(userId, bucket);
  if (bucket.tokens < 1) return false;
  bucket.tokens -= 1;
  return true;
}

interface Row {
  device_id: string;
  name: string;
  kind: DeviceKind;
  controllable: boolean;
  state: DeviceState | null;
  seen_at: Date;
}

function toDevice(row: Row): Device {
  return {
    id: row.device_id,
    name: row.name,
    kind: row.kind,
    controllable: row.controllable,
    state: row.controllable ? row.state : null,
    seenAt: row.seen_at.toISOString(),
  };
}

/**
 * A device checking in. Returns its waiting commands (claimed in the same
 * statement, so each runs once) and whether a remote is active, which sets how
 * soon it should check in again.
 */
export async function reportDevice(
  userId: string,
  body: unknown,
): Promise<{ commands: DeviceCommand[]; controlled: boolean; name: string }> {
  const b = body && typeof body === 'object' ? (body as Record<string, unknown>) : {};
  const deviceId = checkDeviceId(b.deviceId);
  const kind: DeviceKind = DEVICE_KINDS.includes(b.kind as DeviceKind) ? (b.kind as DeviceKind) : 'web';
  const suggestedName = text(b.name, 60) || 'Device';
  const controllable = b.controllable !== false;
  const state = cleanState(b.state);

  // The name is only the device's own suggestion the first time; a rename wins after that.
  const { rows } = await pool.query<{ name: string; controlled: boolean }>(
    `INSERT INTO user_devices (user_id, device_id, name, kind, controllable, state, seen_at)
     VALUES ($1, $2, $3, $4, $5, $6, now())
     ON CONFLICT (user_id, device_id) DO UPDATE
       SET kind = EXCLUDED.kind, controllable = EXCLUDED.controllable, state = EXCLUDED.state, seen_at = now()
     RETURNING name, coalesce(controlled_until > now(), false) AS controlled`,
    [userId, deviceId, suggestedName, kind, controllable, state ? JSON.stringify(state) : null],
  );

  bumpList(userId);
  return {
    commands: controllable ? await claimCommands(userId, deviceId) : [],
    controlled: rows[0]?.controlled ?? false,
    name: rows[0]?.name ?? suggestedName,
  };
}

/**
 * Takes the device's waiting commands (each is handed over once). "Play" and
 * "add" carry the full tracks, so the device can start straight away instead
 * of asking the server what the ids are first.
 */
async function claimCommands(userId: string, deviceId: string): Promise<DeviceCommand[]> {
  const { rows } = await pool.query<{ id: string; command: DeviceCommandName; args: Record<string, unknown> | null }>(
    `DELETE FROM device_commands
      WHERE user_id = $1 AND device_id = $2 AND created_at > now() - make_interval(secs => $3)
      RETURNING id, command, args`,
    [userId, deviceId, COMMAND_TTL_SECONDS],
  );
  return rows
    .sort((a, b) => Number(a.id) - Number(b.id))
    .map((r) => {
      let args = r.args;
      if ((r.command === 'playTracks' || r.command === 'queueAdd') && args && Array.isArray(args.trackIds)) {
        args = { ...args, tracks: lookupTracks({ ids: args.trackIds }) };
      }
      return { id: String(r.id), command: r.command, args };
    });
}

/**
 * A device's long-poll: answers as soon as a command for it is waiting, or
 * empty after WAIT_MS. Only a device that has checked in and allows control
 * receives anything.
 */
export async function waitForCommands(userId: string, rawDeviceId: unknown, signal?: AbortSignal): Promise<{ commands: DeviceCommand[] }> {
  const deviceId = checkDeviceId(rawDeviceId);
  const allowed = async () => {
    const { rows } = await pool.query<{ controllable: boolean }>(
      'SELECT controllable FROM user_devices WHERE user_id = $1 AND device_id = $2',
      [userId, deviceId],
    );
    return rows[0]?.controllable === true;
  };
  if (!(await allowed())) {
    await sleepUntilWoken(() => () => undefined, WAIT_MS, signal);
    return { commands: [] };
  }
  const now = await claimCommands(userId, deviceId);
  if (now.length > 0 || signal?.aborted) return { commands: now };

  const key = waitKey(userId, deviceId);
  await sleepUntilWoken(
    (wake) => {
      // A newer wait from the same device replaces this one.
      commandWaiters.get(key)?.();
      commandWaiters.set(key, wake);
      return () => {
        if (commandWaiters.get(key) === wake) commandWaiters.delete(key);
      };
    },
    WAIT_MS,
    signal,
  );
  return { commands: signal?.aborted ? [] : await claimCommands(userId, deviceId) };
}

/**
 * A remote's long-poll on the device list: answers at once when the list has
 * changed since `since`, otherwise when it next changes or after WAIT_MS.
 */
export async function waitForDevices(
  userId: string,
  since: unknown,
  signal?: AbortSignal,
): Promise<{ devices: Device[]; version: number }> {
  const seen = Number(since);
  if (Number.isFinite(seen) && seen === listVersion(userId)) {
    const set = listWaiters.get(userId) ?? new Set<() => void>();
    listWaiters.set(userId, set);
    if (set.size < MAX_LIST_WAITERS) {
      await sleepUntilWoken(
        (wake) => {
          set.add(wake);
          return () => {
            set.delete(wake);
            if (set.size === 0) listWaiters.delete(userId);
          };
        },
        WAIT_MS,
        signal,
      );
    }
  }
  return { devices: await listDevices(userId), version: listVersion(userId) };
}

/** The member's devices that have checked in recently. */
export async function listDevices(userId: string): Promise<Device[]> {
  const { rows } = await pool.query<Row>(
    `SELECT device_id, name, kind, controllable, state, seen_at
       FROM user_devices
      WHERE user_id = $1 AND seen_at > now() - make_interval(secs => $2)
      ORDER BY seen_at DESC`,
    [userId, LIVE_SECONDS],
  );
  return rows.map(toDevice);
}

export async function sendCommand(userId: string, targetId: string, body: unknown): Promise<string> {
  const deviceId = checkDeviceId(targetId);
  const b = body && typeof body === 'object' ? (body as Record<string, unknown>) : {};
  const command = b.command as DeviceCommandName;
  if (!DEVICE_COMMANDS.includes(command)) throw new AuthError('That isn’t something a device can do.', 400, 'bad_command');
  if (!allow(userId)) throw new AuthError('Too many commands at once. Give it a second.', 429, 'slow_down');
  const args = cleanArgs(command, b.args);

  const target = await pool.query(
    `UPDATE user_devices SET controlled_until = now() + make_interval(secs => $3)
      WHERE user_id = $1 AND device_id = $2 AND controllable AND seen_at > now() - make_interval(secs => $4)
      RETURNING device_id`,
    [userId, deviceId, WARM_SECONDS, LIVE_SECONDS],
  );
  if (target.rowCount === 0) throw new AuthError('That device isn’t available right now.', 404, 'device_gone');

  const inserted = await pool.query<{ id: string }>(
    'INSERT INTO device_commands (user_id, device_id, command, args) VALUES ($1, $2, $3, $4) RETURNING id',
    [userId, deviceId, command, args ? JSON.stringify(args) : null],
  );
  wakeCommands(userId, deviceId);
  return String(inserted.rows[0]!.id);
}

export async function renameDevice(userId: string, targetId: string, body: unknown): Promise<Device> {
  const deviceId = checkDeviceId(targetId);
  const name = text((body as { name?: unknown } | null)?.name, 60);
  if (!name) throw new AuthError('Give the device a name.', 400, 'bad_name');
  const { rows } = await pool.query<Row>(
    `UPDATE user_devices SET name = $3 WHERE user_id = $1 AND device_id = $2
     RETURNING device_id, name, kind, controllable, state, seen_at`,
    [userId, deviceId, name],
  );
  if (!rows[0]) throw new AuthError('Device not found.', 404, 'not_found');
  bumpList(userId);
  return toDevice(rows[0]);
}

export async function forgetDevice(userId: string, targetId: string): Promise<void> {
  const deviceId = checkDeviceId(targetId);
  await pool.query('DELETE FROM device_commands WHERE user_id = $1 AND device_id = $2', [userId, deviceId]);
  await pool.query('DELETE FROM user_devices WHERE user_id = $1 AND device_id = $2', [userId, deviceId]);
  bumpList(userId);
}

/** The library's tracks for up to 500 ids, in the order given; unknown ids are skipped. */
export function lookupTracks(body: unknown): Track[] {
  const ids = (body as { ids?: unknown } | null)?.ids;
  if (!Array.isArray(ids)) return [];
  return ids
    .slice(0, MAX_TRACKS_PER_COMMAND)
    .map((id) => (typeof id === 'string' ? library.getTrack(id) : undefined))
    .filter((track): track is Track => !!track);
}

/** Housekeeping: stale commands, and devices not seen for a month. */
export async function pruneDevices(): Promise<void> {
  await pool.query(`DELETE FROM device_commands WHERE created_at < now() - interval '10 minutes'`);
  await pool.query(`DELETE FROM user_devices WHERE seen_at < now() - interval '30 days'`);
  const cutoff = Date.now() - 60_000;
  for (const [key, bucket] of buckets) if (bucket.at < cutoff) buckets.delete(key);
}
