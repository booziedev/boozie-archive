import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';

import { devicesApi as api } from '../lib/api';
import { getDeviceId } from '../lib/deviceId';
import type { Device, DeviceCommand, DeviceCommandName, DeviceKind, DeviceState, Track } from '../lib/types';
import { useAuth } from './AuthContext';
import { PlayerOverrideProvider, useLocalPlayer } from './PlayerContext';
import type { PlayerContextValue } from './PlayerContext';

/**
 * Remote control between a member's own devices (backend lib/devices.ts).
 *
 * Two jobs, on long-polling (no sockets, as everywhere else here):
 *
 *  1. Being a device. This browser (or the Windows app) keeps one request
 *     open that the server answers the moment a command arrives, carries it
 *     out, and reports its state straight back. It also checks in every 15 s
 *     and right after anything changes here.
 *
 *  2. Being a remote. Pick another device and the whole interface drives it:
 *     this provider hands every `usePlayer()` a stand-in whose state comes
 *     from that device and whose actions become commands. Each action shows
 *     at once as a prediction, which stays until the device reports that it
 *     has carried that command out. The device list is long-polled too, so
 *     its reports arrive as soon as they're made.
 */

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
  const queryClient = useQueryClient();
  const local = useLocalPlayer();
  const localRef = useRef(local);
  localRef.current = local;

  const id = useMemo(getDeviceId, []);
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

  /*
   * A queue restored from last time isn't "playing" anything until it's
   * started here: reporting it made every idle device show its last song.
   */
  const startedRef = useRef(false);
  if (local.isPlaying) startedRef.current = true;
  /** The last command carried out here, reported so the remote can drop its prediction. */
  const ackRef = useRef<string | null>(null);

  const buildState = useCallback((): Omit<DeviceState, 'reportedAt'> | null => {
    const p = localRef.current;
    if (!p.current || !startedRef.current) return null;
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
      ack: ackRef.current,
    };
  }, []);

  /** The tracks a command carries (sent along by the server), or looked up if it didn't. */
  const tracksOf = async (args: Record<string, unknown>): Promise<Track[]> => {
    if (Array.isArray(args.tracks)) return args.tracks as Track[];
    return (await api.lookupTracks((args.trackIds as string[] | undefined) ?? [])).tracks;
  };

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
        const tracks = await tracksOf(args);
        if (tracks.length === 0) break;
        const wanted = ids[number('index')];
        const start = Math.max(0, tracks.findIndex((t) => t.id === wanted));
        startedRef.current = true;
        p().playTracks(tracks, start, number('positionMs') / 1000);
        break;
      }
      case 'queueAdd':
        p().enqueue(await tracksOf(args), args.next === true ? 'next' : 'end');
        break;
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

  const timerRef = useRef<number | null>(null);
  const reportRef = useRef<(delay: number) => void>(() => undefined);

  /** Carries out commands in order, then reports straight back. */
  const runAll = useCallback(
    async (commands: DeviceCommand[]) => {
      for (const command of commands) {
        try {
          await runCommand(command);
        } catch {
          // One command failing (a track gone from the library) mustn't stop the rest.
        }
        ackRef.current = command.id;
      }
      // React has to apply the change before the report can describe it.
      if (commands.length > 0) reportRef.current(120);
    },
    [runCommand],
  );

  // Check-ins: state for remotes, and the fallback route for commands.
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
      if (inFlight) return schedule(200);
      inFlight = true;
      let commands: DeviceCommand[] = [];
      try {
        const result = await api.reportDevice({
          deviceId: id,
          name: defaultName(kind),
          kind,
          controllable,
          state: controllable ? buildState() : null,
        });
        setDeviceName(result.name);
        commands = result.commands;
      } catch {
        // Offline or signed out: try again later.
      } finally {
        inFlight = false;
      }
      if (commands.length > 0) await runAll(commands);
      else schedule(15_000);
    };

    reportRef.current = (delay: number) => schedule(delay);
    schedule(800);
    return () => {
      stopped = true;
      if (timerRef.current) window.clearTimeout(timerRef.current);
    };
  }, [user, id, kind, controllable, buildState, runAll]);

  // The command long-poll: the server answers it the moment a command arrives.
  useEffect(() => {
    if (!user || !controllable) return;
    const abort = new AbortController();
    let stopped = false;
    void (async () => {
      // Let the first check-in register this device before waiting on it.
      await new Promise((resolve) => window.setTimeout(resolve, 1500));
      let backoff = 1000;
      while (!stopped) {
        try {
          const { commands } = await api.waitCommands(id, abort.signal);
          backoff = 1000;
          if (!stopped && commands.length > 0) await runAll(commands);
        } catch {
          if (stopped) break;
          await new Promise((resolve) => window.setTimeout(resolve, backoff));
          backoff = Math.min(15_000, backoff * 2);
        }
      }
    })();
    return () => {
      stopped = true;
      abort.abort();
    };
  }, [user, controllable, id, runAll]);

  // Something changed here: tell the server now, rather than at the next slow check-in.
  useEffect(() => {
    reportRef.current(150);
  }, [local.current?.id, local.isPlaying, local.volume, local.shuffle, local.repeat, local.position, local.order.length, local.seekNonce]);

  // ------------------------------------------------------------ 2. being a remote

  const watchDevices = useCallback((on: boolean) => setWatchers((n) => Math.max(0, n + (on ? 1 : -1))), []);

  const devicesQuery = useQuery({
    queryKey: ['devices'],
    queryFn: async () => (await api.devices()).devices,
    enabled: !!user,
    staleTime: 1000,
  });
  const devices = useMemo(() => devicesQuery.data ?? [], [devicesQuery.data]);

  // While a remote or the list is showing, the list is long-polled: each report lands at once.
  const listening = !!user && (controllingId !== null || watchers > 0);
  useEffect(() => {
    if (!listening) return;
    const abort = new AbortController();
    let stopped = false;
    void (async () => {
      let version: number | undefined;
      while (!stopped) {
        try {
          const result = await api.devicesWait(version, abort.signal);
          version = result.version;
          queryClient.setQueryData(['devices'], result.devices);
        } catch {
          if (stopped) break;
          version = undefined;
          await new Promise((resolve) => window.setTimeout(resolve, 2000));
        }
      }
    })();
    return () => {
      stopped = true;
      abort.abort();
    };
  }, [listening, queryClient]);

  const controlling = useMemo(
    () => (controllingId ? devices.find((d) => d.id === controllingId && d.id !== id) ?? null : null),
    [controllingId, devices, id],
  );

  // When a fresh report arrives, note our own clock: the position runs on from there.
  const receivedRef = useRef<{ reportedAt: string; at: number } | null>(null);
  const reported = controlling?.state ?? null;
  if (reported && receivedRef.current?.reportedAt !== reported.reportedAt) {
    receivedRef.current = { reportedAt: reported.reportedAt, at: Date.now() };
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
    setPrediction(null);
    if (target && target !== id) {
      // This device goes quiet while it's a remote.
      if (localRef.current.isPlaying) localRef.current.pause();
      setControllingId(target);
    } else {
      setControllingId(null);
    }
  }, [id]);

  // The other device's queue as real tracks, for the queue list and for taking over.
  const queueIds = useMemo(() => reported?.queue.map((q) => q.id) ?? [], [reported?.queue]);
  const queueKey = queueIds.join(',');
  const tracksQuery = useQuery({
    queryKey: ['device-tracks', queueKey],
    queryFn: async () => (await api.lookupTracks(queueIds)).tracks,
    enabled: !!controlling && queueIds.length > 0,
    staleTime: 10 * 60_000,
  });
  const trackMap = useMemo(() => new Map((tracksQuery.data ?? []).map((t) => [t.id, t])), [tracksQuery.data]);

  /*
   * What the remote shows right after an action: the device as it will be once
   * the command lands. It stays until the device reports that command (or a
   * later one) carried out, so a report sent just before can't snap it back.
   */
  const [prediction, setPrediction] = useState<{ state: DeviceState; at: number; commandId: string | null } | null>(null);
  const predictionRef = useRef(prediction);
  predictionRef.current = prediction;
  useEffect(() => {
    if (!prediction || !reported) return;
    const landed =
      prediction.commandId !== null && reported.ack !== null && Number(reported.ack) >= Number(prediction.commandId);
    if (landed || Date.now() - prediction.at > 6000) setPrediction(null);
  }, [prediction, reported]);

  const [tick, setTick] = useState(0);
  useEffect(() => {
    if (!controlling) return;
    const timer = window.setInterval(() => setTick((n) => n + 1), 500);
    return () => window.clearInterval(timer);
  }, [controlling]);

  /** The device's state as shown now: the prediction if one is pending, else its last report. */
  const shownState = useCallback((): { state: DeviceState; since: number } | null => {
    const pending = predictionRef.current;
    if (pending) return { state: pending.state, since: pending.at };
    const report = controlling?.state;
    if (!report) return null;
    return { state: report, since: receivedRef.current?.at ?? Date.now() };
  }, [controlling]);

  const send = useCallback(
    (command: DeviceCommandName, args?: Record<string, unknown>, predict?: (now: DeviceState) => DeviceState) => {
      if (!controllingId) return;
      const shown = shownState();
      let token: { at: number } | null = null;
      if (predict && shown) {
        const now = { ...shown.state, positionMs: Math.round(positionNow(shown.state, shown.since) * 1000) };
        const next = predict(now);
        token = { at: Date.now() };
        setPrediction({ state: next, at: token.at, commandId: null });
      }
      api
        .sendDeviceCommand(controllingId, command, args)
        .then(({ id: commandId }) => {
          // Attach the id, so the prediction stays until this command is reported done.
          if (token) setPrediction((p) => (p && p.at === token!.at ? { ...p, commandId } : p));
        })
        .catch((error: Error) => {
          setLastError(error.message);
          setPrediction(null);
        });
    },
    [controllingId, shownState],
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
      setPrediction(null);
      startedRef.current = true;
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
    if (!controlling) return null;
    const shown = shownState();
    const known = (tid: string) => trackMap.get(tid);
    if (!shown || !shown.state.trackId) {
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
        ...remoteActions(send, () => 0, shown?.state ?? null, local, known),
      };
    }
    const s = shown.state;
    const seconds = () => positionNow(s, shown.since);
    const queue = s.queue.map((item) => known(item.id) ?? stubTrack(item));
    const current: Track =
      (s.trackId ? known(s.trackId) : undefined) ??
      stubTrack(
        { id: s.trackId!, title: s.title, artist: s.artist, coverId: s.coverId },
        { album: s.album, albumId: s.albumId ?? '', duration: s.durationMs / 1000 },
      );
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
      duration: s.durationMs / 1000 || (current.duration ?? 0),
      volume: s.volume,
      muted: s.volume === 0,
      shuffle: s.shuffle,
      repeat: s.repeat,
      error: null,
      getPosition: seconds,
      ...remoteActions(send, seconds, s, local, known),
    };
    // `tick` re-runs this twice a second, so the position keeps moving.
  }, [controlling, shownState, prediction, trackMap, local, send, tick]);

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

type Send = (command: DeviceCommandName, args?: Record<string, unknown>, predict?: (now: DeviceState) => DeviceState) => void;

/** The queue entry `index` places along, as the shown state's current track. */
function moveTo(now: DeviceState, index: number, known: (id: string) => Track | undefined): DeviceState {
  const item = now.queue[index];
  if (!item) return now;
  const track = known(item.id);
  return {
    ...now,
    index,
    trackId: item.id,
    title: item.title,
    artist: item.artist,
    album: track?.album ?? '',
    albumId: track?.albumId ?? null,
    coverId: item.coverId,
    durationMs: Math.round((track?.duration ?? 0) * 1000),
    positionMs: 0,
    playing: true,
  };
}

const asItem = (t: Track) => ({ id: t.id, title: t.title ?? '', artist: t.artist ?? '', coverId: t.coverId ?? t.albumId ?? null });

/**
 * The player actions, turned into commands for the device being controlled.
 * Each comes with a prediction of what the device will look like once it's
 * done, which the remote shows straight away.
 */
function remoteActions(
  send: Send,
  seconds: () => number,
  s: DeviceState | null,
  local: PlayerContextValue,
  known: (id: string) => Track | undefined,
): Partial<PlayerContextValue> {
  const playTracks = (tracks: Track[], startIndex = 0, startAt = 0) => {
    if (tracks.length === 0) return;
    // At most 500 per command: keep the chosen track inside the slice.
    const from = Math.max(0, Math.min(startIndex - 100, tracks.length - 500));
    const slice = tracks.slice(from, from + 500);
    const index = startIndex - from;
    const chosen = slice[index];
    send(
      'playTracks',
      { trackIds: slice.map((t) => t.id), index, positionMs: Math.round(startAt * 1000) },
      (now) => ({
        ...now,
        queue: slice.slice(0, 300).map(asItem),
        offset: 0,
        index,
        trackId: chosen?.id ?? null,
        title: chosen?.title ?? '',
        artist: chosen?.artist ?? '',
        album: chosen?.album ?? '',
        albumId: chosen?.albumId ?? null,
        coverId: chosen?.coverId ?? chosen?.albumId ?? null,
        durationMs: Math.round((chosen?.duration ?? 0) * 1000),
        positionMs: Math.round(startAt * 1000),
        playing: true,
      }),
    );
  };
  const offset = s?.offset ?? 0;
  const seekTo = (at: number) => {
    const ms = Math.round(Math.max(0, at) * 1000);
    send('seek', { positionMs: ms }, (now) => ({ ...now, positionMs: ms }));
  };
  return {
    playTracks,
    playNow: (track: Track) => playTracks([track], 0),
    playAt: (track: Track, at: number) => playTracks([track], 0, at),
    toggle: () => send('toggle', undefined, (now) => ({ ...now, playing: !now.playing })),
    pause: () => send('pause', undefined, (now) => ({ ...now, playing: false })),
    next: () => send('next', undefined, (now) => (now.index + 1 < now.queue.length ? moveTo(now, now.index + 1, known) : now)),
    previous: () =>
      send('previous', undefined, (now) =>
        // Like every player: back restarts the song after three seconds.
        now.positionMs > 3000 || now.index <= 0 ? { ...now, positionMs: 0 } : moveTo(now, now.index - 1, known),
      ),
    seek: seekTo,
    skipBy: (by: number) => seekTo(seconds() + by),
    setVolume: (value: number) => send('volume', { value }, (now) => ({ ...now, volume: value })),
    toggleMute: () => {
      const value = s && s.volume > 0 ? 0 : Math.max(0.5, local.volume);
      send('volume', { value }, (now) => ({ ...now, volume: value }));
    },
    toggleShuffle: () => send('shuffle', { on: !s?.shuffle }, (now) => ({ ...now, shuffle: !now.shuffle })),
    cycleRepeat: () => {
      const mode = s?.repeat === 'off' ? 'all' : s?.repeat === 'all' ? 'one' : 'off';
      send('repeat', { mode }, (now) => ({ ...now, repeat: mode }));
    },
    // Positions in the stand-in queue are within the reported window; the device counts from the start.
    jumpTo: (position: number) => send('jump', { index: position + offset }, (now) => moveTo(now, position, known)),
    enqueue: (tracks: Track[], mode: 'next' | 'end' = 'end') => {
      const added = tracks.slice(0, 500);
      send('queueAdd', { trackIds: added.map((t) => t.id), next: mode === 'next' }, (now) => {
        const items = added.map(asItem);
        const queue = mode === 'next'
          ? [...now.queue.slice(0, now.index + 1), ...items, ...now.queue.slice(now.index + 1)]
          : [...now.queue, ...items];
        return { ...now, queue };
      });
    },
    removeAt: (position: number) =>
      send('queueRemove', { index: position + offset }, (now) => ({
        ...now,
        queue: now.queue.filter((_, i) => i !== position),
        index: position < now.index ? now.index - 1 : now.index,
      })),
    moveAt: (from: number, to: number) =>
      send('queueMove', { from: from + offset, to: to + offset }, (now) => {
        const queue = [...now.queue];
        const [moved] = queue.splice(from, 1);
        if (moved) queue.splice(to, 0, moved);
        let index = now.index;
        if (from === now.index) index = to;
        else if (from < now.index && to >= now.index) index -= 1;
        else if (from > now.index && to <= now.index) index += 1;
        return { ...now, queue, index };
      }),
    clearQueue: () => send('pause', undefined, (now) => ({ ...now, playing: false })),
  };
}
