import { pool } from '../db/pool.js';
import { config } from '../config.js';
import { AuthError } from './auth.js';
import { library } from './library.js';
import { addTracks, createPlaylist, getPlaylist, updatePlaylist } from './playlists.js';
import { foldForSearch } from './text.js';
import type { Track } from '../types.js';

/**
 * Importing a member's Navidrome playlists into their Boozie account.
 *
 * Navidrome runs on the same Pi and reads the same music folder, and a Boozie
 * track id is a hash of the file's path relative to MUSIC_ROOT (lib/ids.ts).
 * So the real path Navidrome reports for each song turns straight into the
 * Boozie id — an exact match, no guessing. Navidrome's native API is used
 * rather than Subsonic because Subsonic reports made-up paths by default.
 *
 * The member's Navidrome username and password arrive with each request, are
 * used to sign in to Navidrome for that request only, and are never stored or
 * logged; Navidrome's session token never leaves this module. The server only
 * talks to the admin-configured NAVIDROME_URL (see config.ts).
 */

const TIMEOUT_MS = 20_000;
/** Mirrors MAX_TRACKS in playlists.ts: the most one playlist holds. */
const MAX_PLAYLIST_TRACKS = 2000;
/** addTracks takes at most this many ids per call. */
const ADD_CHUNK = 500;
const MAX_IMPORT_AT_ONCE = 50;
/** Each list or import signs in to Navidrome once, so this also stops password guessing through us. */
const REQUESTS_PER_WINDOW = 20;
const WINDOW_MS = 10 * 60 * 1000;

const recent = new Map<string, number[]>();

export function navidromeEnabled(): boolean {
  return config.navidromeUrl !== '';
}

function throttle(userId: string) {
  const now = Date.now();
  const hits = (recent.get(userId) ?? []).filter((t) => now - t < WINDOW_MS);
  if (hits.length >= REQUESTS_PER_WINDOW) {
    throw new AuthError('Too many Navidrome requests just now — try again in a few minutes.', 429, 'rate_limited');
  }
  hits.push(now);
  recent.set(userId, hits);
  // Keep the map from growing with people who tried once months ago.
  if (recent.size > 500) {
    for (const [id, times] of recent) if (times.every((t) => now - t >= WINDOW_MS)) recent.delete(id);
  }
}

interface Credentials {
  username: string;
  password: string;
}

function credentials(body: Record<string, unknown>): Credentials {
  const username = typeof body.username === 'string' ? body.username.trim() : '';
  const password = typeof body.password === 'string' ? body.password : '';
  if (!username || !password || username.length > 200 || password.length > 500) {
    throw new AuthError('Enter your Navidrome username and password.', 400, 'invalid_credentials');
  }
  return { username, password };
}

function assertEnabled() {
  if (!navidromeEnabled()) {
    throw new AuthError('Navidrome import isn’t set up on this archive.', 404, 'not_enabled');
  }
}

async function nd(path: string, init: RequestInit = {}, token?: string): Promise<unknown> {
  let response: Response;
  try {
    response = await fetch(`${config.navidromeUrl}${path}`, {
      ...init,
      redirect: 'error',
      signal: AbortSignal.timeout(TIMEOUT_MS),
      headers: {
        Accept: 'application/json',
        ...(init.body ? { 'Content-Type': 'application/json' } : {}),
        ...(token ? { 'X-ND-Authorization': `Bearer ${token}` } : {}),
      },
    });
  } catch {
    throw new AuthError('Couldn’t reach Navidrome. Check that it’s running.', 502, 'navidrome_unreachable');
  }
  if (response.status === 401 || response.status === 403) {
    throw new AuthError('Navidrome didn’t accept that username and password.', 400, 'navidrome_auth');
  }
  if (response.status === 404) {
    throw new AuthError('Navidrome couldn’t find that playlist.', 404, 'not_found');
  }
  if (!response.ok) {
    throw new AuthError(`Navidrome answered with an error (${response.status}).`, 502, 'navidrome_error');
  }
  try {
    return await response.json();
  } catch {
    throw new AuthError('Navidrome sent something that wasn’t JSON.', 502, 'navidrome_error');
  }
}

async function login(creds: Credentials): Promise<string> {
  const body = (await nd('/auth/login', { method: 'POST', body: JSON.stringify(creds) })) as { token?: unknown };
  if (typeof body?.token !== 'string' || !body.token) {
    throw new AuthError('Navidrome didn’t accept that username and password.', 400, 'navidrome_auth');
  }
  return body.token;
}

const str = (v: unknown, max = 300): string => (typeof v === 'string' ? v.slice(0, max) : '');
const num = (v: unknown): number => (typeof v === 'number' && Number.isFinite(v) ? v : 0);

export interface NavidromePlaylist {
  id: string;
  name: string;
  comment: string;
  songCount: number;
  duration: number;
  ownerName: string;
  smart: boolean;
  /** Already imported into this account once (importing again updates it). */
  imported: boolean;
}

async function importedKeys(userId: string): Promise<Set<string>> {
  const { rows } = await pool.query<{ import_key: string }>(
    `SELECT import_key FROM playlists
      WHERE owner_id = $1 AND import_source = 'navidrome' AND import_key IS NOT NULL`,
    [userId],
  );
  return new Set(rows.map((r) => r.import_key));
}

/** The member's Navidrome playlists (their own, plus any shared with them). */
export async function listNavidromePlaylists(userId: string, body: Record<string, unknown>): Promise<NavidromePlaylist[]> {
  assertEnabled();
  throttle(userId);
  const token = await login(credentials(body));
  const raw = await nd('/api/playlist?_start=0&_end=1000&_sort=name&_order=ASC', {}, token);
  const done = await importedKeys(userId);
  return (Array.isArray(raw) ? raw : [])
    .filter((p): p is Record<string, unknown> => !!p && typeof p === 'object' && typeof (p as { id?: unknown }).id === 'string')
    .map((p) => ({
      id: str(p.id, 64),
      name: str(p.name, 200) || 'Untitled',
      comment: str(p.comment, 300),
      songCount: num(p.songCount),
      duration: num(p.duration),
      ownerName: str(p.ownerName, 100),
      smart: !!p.rules && typeof p.rules === 'object' && Object.keys(p.rules as object).length > 0,
      imported: done.has(str(p.id, 64)),
    }));
}

// ------------------------------------------------------------------ matching

interface MatchIndex {
  byPath: Map<string, string>;
  byPathLower: Map<string, string>;
  byMeta: Map<string, Track[]>;
}

const firstArtist = (value: string) =>
  value.split(/\s*(?:•|,|;|&|\/|\bfeat\.?|\bft\.?|\bfeaturing\b|\bx\b)\s*/i)[0]?.trim() ?? value;

const metaKey = (title: string, artist: string) =>
  `${foldForSearch(title).replace(/\s+/g, ' ').trim()}|${foldForSearch(firstArtist(artist)).trim()}`;

function buildIndex(): MatchIndex {
  const byPath = new Map<string, string>();
  const byPathLower = new Map<string, string>();
  const byMeta = new Map<string, Track[]>();
  for (const track of library.snapshot.tracks) {
    const rel = track.path.normalize('NFC');
    byPath.set(rel, track.id);
    byPathLower.set(rel.toLowerCase(), track.id);
    const key = metaKey(track.title, track.artists?.[0] ?? track.artist);
    const list = byMeta.get(key);
    if (list) list.push(track);
    else byMeta.set(key, [track]);
  }
  return { byPath, byPathLower, byMeta };
}

/**
 * The Boozie id for one Navidrome song, or null.
 *
 * Path first. Navidrome may report the path absolute (older versions), or
 * relative to its library root (newer ones), or rooted somewhere else entirely
 * when it runs in a container with the folder mounted at /music — so the path
 * is tried as-is, with MUSIC_ROOT stripped, and then with leading folders
 * peeled off one at a time until a suffix lands on a real library file.
 *
 * Only if that fails (a file renamed since Navidrome last scanned, say) does
 * it fall back to title + first artist, preferring the same album and a
 * length within three seconds.
 */
function matchSong(song: Record<string, unknown>, index: MatchIndex): string | null {
  const path = str(song.path, 2000).replace(/\\/g, '/').normalize('NFC');
  if (path) {
    const root = config.musicRoot.replace(/\/+$/, '');
    const candidates: string[] = [];
    if (path.startsWith(`${root}/`)) candidates.push(path.slice(root.length + 1));
    const parts = path.split('/').filter(Boolean);
    for (let i = 0; i < parts.length; i += 1) candidates.push(parts.slice(i).join('/'));
    for (const c of candidates) {
      const hit = index.byPath.get(c) ?? index.byPathLower.get(c.toLowerCase());
      if (hit) return hit;
    }
  }

  const title = str(song.title);
  const artist = str(song.artist);
  if (!title || !artist) return null;
  const options = index.byMeta.get(metaKey(title, artist));
  if (!options?.length) return null;
  const album = foldForSearch(str(song.album));
  const duration = num(song.duration);
  const scored = options
    .map((t) => ({
      t,
      score:
        (album && foldForSearch(t.album) === album ? 2 : 0) +
        (duration && t.duration && Math.abs(t.duration - duration) <= 3 ? 1 : 0),
    }))
    .sort((a, b) => b.score - a.score);
  const best = scored[0]!;
  // With several candidates and nothing to tell them apart, don't guess.
  if (scored.length > 1 && best.score === 0) return null;
  return best.t.id;
}

// ------------------------------------------------------------------ import

export interface ImportResult {
  navidromeId: string;
  name: string;
  playlistId: string | null;
  updated: boolean;
  matched: number;
  total: number;
  missing: { title: string; artist: string }[];
  missingCount: number;
  truncated: boolean;
  error: string | null;
}

async function importOne(userId: string, token: string, navidromeId: string, index: MatchIndex): Promise<ImportResult> {
  const meta = (await nd(`/api/playlist/${encodeURIComponent(navidromeId)}`, {}, token)) as Record<string, unknown>;
  const songs = await nd(
    `/api/playlist/${encodeURIComponent(navidromeId)}/tracks?_start=0&_end=10000&_sort=id&_order=ASC`,
    {},
    token,
  );
  const list = (Array.isArray(songs) ? songs : []).filter((s): s is Record<string, unknown> => !!s && typeof s === 'object');

  const ids: string[] = [];
  const seen = new Set<string>();
  const missing: { title: string; artist: string }[] = [];
  for (const song of list) {
    const id = matchSong(song, index);
    if (!id) {
      missing.push({ title: str(song.title, 200) || 'Unknown title', artist: str(song.artist, 200) });
      continue;
    }
    // A playlist holds each track once; Navidrome allows repeats.
    if (!seen.has(id)) {
      seen.add(id);
      ids.push(id);
    }
  }
  const truncated = ids.length > MAX_PLAYLIST_TRACKS;
  const kept = ids.slice(0, MAX_PLAYLIST_TRACKS);
  const name = str(meta.name, 80).trim() || 'Imported playlist';
  const description = str(meta.comment, 300).trim();

  const { rows } = await pool.query<{ id: string }>(
    `SELECT id FROM playlists
      WHERE owner_id = $1 AND import_source = 'navidrome' AND import_key = $2`,
    [userId, navidromeId],
  );
  let playlistId = rows[0]?.id ?? null;
  const updated = playlistId !== null;

  if (playlistId) {
    // Re-import: same playlist, refreshed contents in Navidrome's order. The
    // owner check is the WHERE above; this row is theirs.
    await updatePlaylist(userId, playlistId, { name, description });
    await pool.query('DELETE FROM playlist_tracks WHERE playlist_id = $1', [playlistId]);
  } else {
    const created = await createPlaylist(userId, { name, description, visibility: 'private' });
    playlistId = created.id;
    await pool.query(
      `UPDATE playlists SET import_source = 'navidrome', import_key = $3
        WHERE id = $1 AND owner_id = $2`,
      [playlistId, userId, navidromeId],
    );
  }

  for (let i = 0; i < kept.length; i += ADD_CHUNK) {
    await addTracks(userId, playlistId, kept.slice(i, i + ADD_CHUNK));
  }

  return {
    navidromeId,
    name,
    playlistId,
    updated,
    matched: kept.length,
    total: list.length,
    missing: missing.slice(0, 200),
    missingCount: missing.length,
    truncated,
    error: null,
  };
}

/** Imports the chosen playlists; one failing doesn't stop the rest. */
export async function importNavidromePlaylists(userId: string, body: Record<string, unknown>) {
  assertEnabled();
  throttle(userId);
  const chosen = (Array.isArray(body.playlistIds) ? body.playlistIds : [])
    .filter((id): id is string => typeof id === 'string' && /^[A-Za-z0-9_-]{1,64}$/.test(id))
    .slice(0, MAX_IMPORT_AT_ONCE);
  if (chosen.length === 0) throw new AuthError('Pick at least one playlist.', 400, 'invalid_playlists');

  const token = await login(credentials(body));
  const index = buildIndex();
  const results: ImportResult[] = [];
  for (const id of chosen) {
    try {
      results.push(await importOne(userId, token, id, index));
    } catch (e) {
      results.push({
        navidromeId: id, name: id, playlistId: null, updated: false, matched: 0, total: 0,
        missing: [], missingCount: 0, truncated: false,
        error: e instanceof AuthError ? e.message : 'Something went wrong importing this one.',
      });
    }
  }
  const playlists = await Promise.all(
    results.filter((r) => r.playlistId).map((r) => getPlaylist(userId, r.playlistId!).catch(() => null)),
  );
  return { results, playlists: playlists.filter((p) => p !== null) };
}
