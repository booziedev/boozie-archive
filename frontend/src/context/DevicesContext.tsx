import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';

import { devicesApi as api } from '../lib/api';
import type { Device, DeviceCommand, DeviceCommandName, DeviceKind, DeviceState, Track } from '../lib/types';
import { useAuth } from './AuthContext';
import { PlayerOverrideProvider, useLocalPlayer } from './PlayerContext';
import type { PlayerContextValue } from './PlayerContext';

/**
 * Remote control between a member's own devices (backend lib/devices.ts).
 *
 * Two jobs, both polling (no sockets, as everywhere else here):
 *
 *  1. Being a device. This browser (or the Windows app) reports itself and
 *     what it's playing, and carries out commands another device sent. It
 *     checks in every 15 s, or every second while somebody is controlling it.
 *
 *  2. Being a remote. Pick another device and the whole interface drives it:
 *     this provider hands every `usePlayer()` a stand-in whose state comes
 *     from that device and whose actions become commands. This device's own
 *     audio is paused and left alone meanwhile.
 */

const ID_KEY = 'boozie.device.id';
const CONTROLLABLE_KEY = 'boozie.device.controllable';
const QUEUE_WINDOW = 300;
const QUEUE_BEHIND = 50;

function readStorage(key: string): string | null {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function writeStorage(key: string, value: string) {
  try {
    localStorage.setItem(key, value);
  } catch {
    // Not remembered; works for this visit.
  }
}

function makeId(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

function deviceId(): string {
  const saved = readStorage(ID_KEY);
  if (saved && /^[A-Za-z0-9_-]{12,64}$/.test(saved)) return saved;
  const fresh = makeId();
  writeStorage(ID_KEY, fresh);
  return fresh;
}

/** The Windows app marks its pages (desktop/src-tauri); anything else is a browser. */
function deviceKind(): DeviceKind {
  return (window as { __BOOZIE_DESKTOP__?: boolean }).__BOOZIE_DESKTOP__ ? 'windows' : 'web';
}

/** "Firefox on Mac", "Safari on iPhone"…: only a first guess, renamable in Settings. */
function defaultName(kind: DeviceKind): string {
  if (kind === 'windows') return 'Windows app';
  const ua = navigator.userAgent;
  const browser = /Edg\//.test(ua)
    ? 'Edge'
    : /Firefox\//.test(ua)
      ? 'Firefox'
      : /OPR\//.test(ua)
        ? 'Opera'
        : /Chrome\//.test(ua)
          ? 'Chrome'
          : /Safari\//.test(ua)
            ? 'Safari'
            : 'Browser';
  const os = /iPhone/.test(ua)
    ? 'iPhone'
    : /iPad/.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1)
      ? 'iPad'
      : /Android/.test(ua)
        ? 'Android'
        : /Windows/.test(ua)
          ? 'Windows'
          : /Mac OS X/.test(ua)
            ? 'Mac'
            : /Linux/.test(ua)
              ? 'Linux'
              : '';
  return os ? `${browser} on ${os}` : browser;
}

/**
 * A queue entry known only by what the other device reported: enough to draw a
 * row. Every field is filled, so nothing that reads a track trips over it.
 */
function stubTrack(item: { id: string; title: string; artist: string; coverId: string | null }, extra?: Partial<Track>): Track {
  return {
    id: item.id,
    path: '',
    title: item.title || 'Untitled',
    artist: item.artist,
    artists: item.artist ? [item.artist] : [],
    artistId: '',
    albumArtist: item.artist,
    album: '',
    albumId: '',
    trackNo: null,
    discNo: null,
    year: null,
    genres: [],
    duration: null,
    bitrate: null,
    sampleRate: null,
    bitsPerSample: null,
    channels: null,
    codec: null,
    container: null,
    lossless: false,
    ext: '',
    size: 0,
    mtimeMs: 0,
    hasEmbeddedCover: false,
    coverId: item.coverId,
    ...extra,
  };
}

/** Where the other device's song is now, from its last report. */
function positionNow(state: DeviceState, receivedAt: number): number {
  const elapsed = state.playing ? Date.now() - receivedAt : 0;
  const ms = state.positionMs + elapsed;
  return Math.max(0, state.durationMs > 0 ? Math.min(ms, state.durationMs) : ms) / 1000;
}

interface DevicesValue {
  deviceId: string;
  deviceName: string;
  kind: DeviceKind;
  controllable: boolean;
  setControllable: (on: boolean) => void;
  /** The member's devices seen recently, this one included. */
  devices: Device[];
  /** Keeps the device list fresh while something is showing it. */
  watchDevices: (on: boolean) => void;
  /** The device being remote-controlled, or null when this one plays. */
  controlling: Device | null;
  control: (id: string | null) => void;
  /** Continue the other device's queue here, from the same spot, and stop it there. */
  playHere: (device: Device) => Promise<void>;
  rename: (id: string, name: string) => Promise<void>;
  forget: (id: string) => Promise<void>;
  lastError: string | null;
}

const DevicesContext = createContext<DevicesValue | null>(null);

export function useDevices(): DevicesValue {
  const context = useContext(DevicesContext);
  if (!context) throw new Error('useDevices must be used inside <DevicesProvider>');
  return context;
}

export function DevicesProvider({ children }: { children: ReactNode }) {
  const { user } = useAuth();
  const local = useLocalPlayer();
  const localRef = useRef(local);
  localRef.current = local;

  const id = useMemo(deviceId, []);
  const kind = useMemo(deviceKind, []);
  const [deviceName, setDeviceName] = useState(() => defaultName(kind));
  const [controllable, setControllableState] = useState(() => readStorage(CONTROLLABLE_KEY) !== 'false');
  const [controllingId, setControllingId] = useState<string | null>(null);
  const [watchers, setWatchers] = useState(0);
  const [lastError, setLastError] = useState<string | null>(null);

  const setControllable = useCallback((on: boolean) => {
    setControllableState(on);
    writeStorage(CONTROLLABLE_KEY, on ? 'true' : 'false');
  }, []);

  // ------------------------------------------------------------ 1. being a device

  const buildState = useCallback((): Omit<DeviceState, 'reportedAt'> | null => {
    const p = localRef.current;
    if (!p.current) return null;
    const ordered = p.order.map((index) => p.queue[index]).filter((t): t is Track => !!t);
    const offset = Math.max(0, p.position - QUEUE_BEHIND);
    return {
      trackId: p.current.id,
      title: p.current.title ?? '',
      artist: p.current.artist ?? '',
      album: p.current.album ?? '',
      albumId: p.current.albumId || null,
      coverId: p.current.coverId ?? p.current.albumId ?? null,
      durationMs: Math.round((p.duration || p.current.duration || 0) * 1000),
      positionMs: Math.round(p.getPosition() * 1000),
      playing: p.isPlaying,
      volume: p.volume,
      shuffle: p.shuffle,
      repeat: p.repeat,
      queue: ordered.slice(offset, offset + QUEUE_WINDOW).map((t) => ({
        id: t.id,
        title: t.title ?? '',
        artist: t.artist ?? '',
        coverId: t.coverId ?? t.albumId ?? null,
      })),
      offset,
      index: p.position - offset,
    };
  }, []);

  const runCommand = useCallback(async (command: DeviceCommand) => {
    const args = command.args ?? {};
    const p = () => localRef.current;
    const number = (key: string) => Number(args[key] ?? 0);
    switch (command.command) {
      case 'play':
        if (!p().isPlaying) p().toggle();
        break;
      case 'pause':
        if (p().isPlaying) p().pause();
        break;
      case 'toggle':
        p().toggle();
        break;
      case 'next':
        p().next();
        break;
      case 'previous':
        p().previous();
        break;
      case 'seek':
        p().seek(number('positionMs') / 1000);
        break;
      case 'volume':
        p().setVolume(number('value'));
        break;
      case 'shuffle':
        if (p().shuffle !== (args.on === true)) p().toggleShuffle();
        break;
      case 'repeat': {
        const modes = ['off', 'all', 'one'] as const;
        const steps = (modes.indexOf(args.mode as (typeof modes)[number]) - modes.indexOf(p().repeat) + 3) % 3;
        for (let i = 0; i < steps; i++) p().cycleRepeat();
        break;
      }
      case 'playTracks': {
        const ids = (args.trackIds as string[] | undefined) ?? [];
        const { tracks } = await api.lookupTracks(ids);
        if (tracks.length === 0) return;
        const wanted = ids[number('index')];
        const start = Math.max(0, tracks.findIndex((t) => t.id === wanted));
        p().playTracks(tracks, start, number('positionMs') / 1000);
        break;
      }
      case 'queueAdd': {
        const { tracks } = await api.lookupTracks((args.trackIds as string[] | undefined) ?? []);
        p().enqueue(tracks, args.next === true ? 'next' : 'end');
        break;
      }
      case 'queueRemove':
        p().removeAt(number('index'));
        break;
      case 'jump':
        p().jumpTo(number('index'));
        break;
      case 'queueMove':
        p().moveAt(number('from'), number('to'));
        break;
    }
  }, []);

  const controlledRef = useRef(false);
  const timerRef = useRef<number | null>(null);
  const reportRef = useRef<() => void>(() => undefined);

  useEffect(() => {
    if (!user) return;
    let stopped = false;
    let inFlight = false;

    const schedule = (ms: number) => {
      if (stopped) return;
      if (timerRef.current) window.clearTimeout(timerRef.current);
      timerRef.current = window.setTimeout(report, ms);
    };

    const report = async () => {
      if (stopped) return;
      if (inFlight) return schedule(500);
      inFlight = true;
      try {
        const result = await api.reportDevice({
          deviceId: id,
          name: defaultName(kind),
          kind,
          controllable,
          state: controllable ? buildState() : null,
        });
        setDeviceName(result.name);
        controlledRef.current = result.controlled;
        for (const command of result.commands) {
          try {
            await runCommand(command);
          } catch {
            // One command failing (a track gone from the library) mustn't stop the rest.
          }
        }
        // Report straight back after acting, so the remote sees the result quickly.
        if (result.commands.length > 0) {
          inFlight = false;
          return schedule(250);
        }
      } catch {
        // Offline or signed out: try again later.
      } finally {
        inFlight = false;
      }
      schedule(controlledRef.current ? 1000 : 15_000);
    };

    reportRef.current = () => schedule(400);
    schedule(1500);
    return () => {
      stopped = true;
      if (timerRef.current) window.clearTimeout(timerRef.current);
    };
  }, [user, id, kind, controllable, buildState, runCommand]);

  // Something changed here: tell the server soon, rather than at the next slow check-in.
  useEffect(() => {
    reportRef.current();
  }, [local.current?.id, local.isPlaying, local.volume, local.shuffle, local.repeat, local.position, local.order.length]);

  // ------------------------------------------------------------ 2. being a remote

  const watchDevices = useCallback((on: boolean) => setWatchers((n) => Math.max(0, n + (on ? 1 : -1))), []);

  const devicesQuery = useQuery({
    queryKey: ['devices'],
    queryFn: async () => (await api.devices()).devices,
    enabled: !!user,
    refetchInterval: controllingId ? 1000 : watchers > 0 ? 3000 : false,
    staleTime: 1000,
  });
  const devices = useMemo(() => devicesQuery.data ?? [], [devicesQuery.data]);
  const controlling = useMemo(
    () => (controllingId ? devices.find((d) => d.id === controllingId && d.id !== id) ?? null : null),
    [controllingId, devices, id],
  );

  // When a fresh report arrives, note our own clock: the position runs on from there.
  const receivedRef = useRef<{ reportedAt: string; at: number } | null>(null);
  const state = controlling?.state ?? null;
  if (state && receivedRef.current?.reportedAt !== state.reportedAt) {
    receivedRef.current = { reportedAt: state.reportedAt, at: Date.now() };
  }

  // A device that stops checking in for a while has gone (closed, asleep).
  const goneSince = useRef<number | null>(null);
  useEffect(() => {
    if (!controllingId || devicesQuery.isLoading) return;
    if (controlling) {
      goneSince.current = null;
      return;
    }
    goneSince.current ??= Date.now();
    if (Date.now() - goneSince.current > 8000) {
      setControllingId(null);
      setLastError('That device went away, so you’re back on this one.');
    }
  }, [controllingId, controlling, devicesQuery.isLoading, devicesQuery.dataUpdatedAt]);

  const control = useCallback((target: string | null) => {
    setLastError(null);
    if (target && target !== id) {
      // This device goes quiet while it's a remote.
      if (localRef.current.isPlaying) localRef.current.pause();
      setControllingId(target);
    } else {
      setControllingId(null);
    }
  }, [id]);

  // The other device's queue as real tracks, for the queue list and for taking over.
  const queueIds = useMemo(() => state?.queue.map((q) => q.id) ?? [], [state?.queue]);
  const queueKey = queueIds.join(',');
  const tracksQuery = useQuery({
    queryKey: ['device-tracks', queueKey],
    queryFn: async () => (await api.lookupTracks(queueIds)).tracks,
    enabled: !!controlling && queueIds.length > 0,
    staleTime: 10 * 60_000,
  });
  const trackMap = useMemo(() => new Map((tracksQuery.data ?? []).map((t) => [t.id, t])), [tracksQuery.data]);

  // Changes made from here show at once, until the device's next report confirms them.
  const [patch, setPatch] = useState<{ at: number; values: Partial<DeviceState> } | null>(null);
  const [tick, setTick] = useState(0);
  useEffect(() => {
    if (!controlling) return;
    const timer = window.setInterval(() => setTick((n) => n + 1), 500);
    return () => window.clearInterval(timer);
  }, [controlling]);

  const send = useCallback(
    (command: DeviceCommandName, args?: Record<string, unknown>, optimistic?: Partial<DeviceState>) => {
      if (!controllingId) return;
      if (optimistic) setPatch({ at: Date.now(), values: optimistic });
      api.sendDeviceCommand(controllingId, command, args).catch((error: Error) => setLastError(error.message));
    },
    [controllingId],
  );

  const playHere = useCallback(
    async (device: Device) => {
      const s = device.state;
      if (!s?.trackId || s.queue.length === 0) return;
      const at = device.id === controllingId && receivedRef.current ? receivedRef.current.at : Date.parse(s.reportedAt);
      const seconds = positionNow(s, at);
      const ids = s.queue.map((q) => q.id);
      const known = ids.map((tid) => trackMap.get(tid));
      const tracks = known.every(Boolean) ? (known as Track[]) : (await api.lookupTracks(ids)).tracks;
      if (tracks.length === 0) return;
      const start = Math.max(0, tracks.findIndex((t) => t.id === s.trackId));
      setControllingId(null);
      localRef.current.playTracks(tracks, start, seconds);
      api.sendDeviceCommand(device.id, 'pause').catch(() => undefined);
    },
    [controllingId, trackMap],
  );

  const rename = useCallback(
    async (target: string, name: string) => {
      const { device } = await api.renameDevice(target, name);
      if (target === id) setDeviceName(device.name);
      await devicesQuery.refetch();
    },
    [devicesQuery, id],
  );

  const forget = useCallback(
    async (target: string) => {
      await api.forgetDevice(target);
      if (target === controllingId) setControllingId(null);
      await devicesQuery.refetch();
    },
    [controllingId, devicesQuery],
  );

  // The stand-in player every component sees while this device is a remote.
  const remotePlayer = useMemo<PlayerContextValue | null>(() => {
    if (!controlling || !state) {
      if (!controlling) return null;
      // Controlling an idle device: an empty player whose "play" starts music there.
      return {
        ...local,
        queue: [],
        order: [],
        position: 0,
        current: null,
        loadedTrackId: null,
        isPlaying: false,
        isLoading: false,
        currentTime: 0,
        duration: 0,
        error: null,
        getPosition: () => 0,
        ...remoteActions(send, () => 0, null, local),
      };
    }
    const fresh = patch && Date.now() - patch.at < 2500 ? patch.values : {};
    const s: DeviceState = { ...state, ...fresh };
    const received = fresh.positionMs !== undefined && patch ? patch.at : receivedRef.current?.at ?? Date.now();
    const seconds = () => positionNow(s, received);
    const queue = s.queue.map((item) => trackMap.get(item.id) ?? stubTrack(item));
    const current: Track | null =
      (s.trackId ? trackMap.get(s.trackId) : undefined) ??
      (s.trackId
        ? stubTrack(
            { id: s.trackId, title: s.title, artist: s.artist, coverId: s.coverId },
            { album: s.album, albumId: s.albumId ?? '', duration: s.durationMs / 1000 },
          )
        : null);
    return {
      ...local,
      queue,
      order: queue.map((_, index) => index),
      position: Math.max(0, s.index),
      current,
      loadedTrackId: s.trackId,
      isPlaying: s.playing,
      isLoading: false,
      currentTime: seconds(),
      duration: s.durationMs / 1000,
      volume: s.volume,
      muted: s.volume === 0,
      shuffle: s.shuffle,
      repeat: s.repeat,
      error: null,
      getPosition: seconds,
      ...remoteActions(send, seconds, s, local),
    };
    // `tick` re-runs this twice a second, so the position keeps moving.
  }, [controlling, state, patch, trackMap, local, send, tick]);

  const value = useMemo<DevicesValue>(
    () => ({
      deviceId: id,
      deviceName,
      kind,
      controllable,
      setControllable,
      devices,
      watchDevices,
      controlling,
      control,
      playHere,
      rename,
      forget,
      lastError,
    }),
    [id, deviceName, kind, controllable, setControllable, devices, watchDevices, controlling, control, playHere, rename, forget, lastError],
  );

  return (
    <DevicesContext.Provider value={value}>
      <PlayerOverrideProvider value={remotePlayer}>{children}</PlayerOverrideProvider>
    </DevicesContext.Provider>
  );
}

/** The player actions, turned into commands for the device being controlled. */
function remoteActions(
  send: (command: DeviceCommandName, args?: Record<string, unknown>, optimistic?: Partial<DeviceState>) => void,
  seconds: () => number,
  s: DeviceState | null,
  local: PlayerContextValue,
): Partial<PlayerContextValue> {
  const playTracks = (tracks: Track[], startIndex = 0, startAt = 0) => {
    if (tracks.length === 0) return;
    // At most 500 per command: keep the chosen track inside the slice.
    const from = Math.max(0, Math.min(startIndex - 100, tracks.length - 500));
    const slice = tracks.slice(from, from + 500);
    send('playTracks', {
      trackIds: slice.map((t) => t.id),
      index: startIndex - from,
      positionMs: Math.round(startAt * 1000),
    });
  };
  const offset = s?.offset ?? 0;
  return {
    playTracks,
    playNow: (track: Track) => playTracks([track], 0),
    playAt: (track: Track, at: number) => playTracks([track], 0, at),
    toggle: () => send('toggle', undefined, s ? { playing: !s.playing, positionMs: Math.round(seconds() * 1000) } : undefined),
    pause: () => send('pause', undefined, s ? { playing: false, positionMs: Math.round(seconds() * 1000) } : undefined),
    next: () => send('next'),
    previous: () => send('previous'),
    seek: (at: number) => send('seek', { positionMs: Math.round(at * 1000) }, { positionMs: Math.round(at * 1000) }),
    skipBy: (by: number) => {
      const at = Math.max(0, seconds() + by);
      send('seek', { positionMs: Math.round(at * 1000) }, { positionMs: Math.round(at * 1000) });
    },
    setVolume: (value: number) => send('volume', { value }, { volume: value }),
    toggleMute: () => {
      const value = s && s.volume > 0 ? 0 : Math.max(0.5, local.volume);
      send('volume', { value }, { volume: value });
    },
    toggleShuffle: () => send('shuffle', { on: !s?.shuffle }, { shuffle: !s?.shuffle }),
    cycleRepeat: () => {
      const mode = s?.repeat === 'off' ? 'all' : s?.repeat === 'all' ? 'one' : 'off';
      send('repeat', { mode }, { repeat: mode });
    },
    // Positions in the stand-in queue are within the reported window; the device counts from the start.
    jumpTo: (position: number) => send('jump', { index: position + offset }),
    enqueue: (tracks: Track[], mode: 'next' | 'end' = 'end') =>
      send('queueAdd', { trackIds: tracks.slice(0, 500).map((t) => t.id), next: mode === 'next' }),
    removeAt: (position: number) => send('queueRemove', { index: position + offset }),
    moveAt: (from: number, to: number) => send('queueMove', { from: from + offset, to: to + offset }),
    clearQueue: () => send('pause'),
  };
}
