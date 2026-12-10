import { pool } from '../db/pool.js';
import { AuthError } from './auth.js';
import { library } from './library.js';
import type { Album, Track } from '../types.js';

/**
 * The member's own arrangement of Home and Library, and the two Home sections
 * that need the server to work out (Rediscover, On this day).
 *
 * The layout is one small JSON document on the account (user_layouts), so
 * the site and the app show the same Home wherever it was arranged. It is
 * always passed through `normalizeLayout` on the way in and on the way out:
 * the document is member input, a newer client may know section types an
 * older server doesn't, and a stored layout from before a section existed
 * should still pick up sensible defaults. Unknown keys and types are dropped,
 * never echoed back.
 *
 * Pins keep their name and subtitle beside the id, like playlists and
 * favourites do, so a pin still reads sensibly if the album it points at is
 * renamed or rescanned away.
 */

export const SECTION_TYPES = [
  'resume',
  'tiles',
  'pinned',
  'friends',
  'recent',
  'jump',
  'wrapped',
  'rediscover',
  'onthisday',
  'top',
  'genre',
  'random',
  'artists',
  'radio',
] as const;
export type SectionType = (typeof SECTION_TYPES)[number];

export const PIN_KINDS = ['album', 'playlist', 'artist', 'liked', 'downloads', 'radio', 'recap', 'genre'] as const;
export type PinKind = (typeof PIN_KINDS)[number];

export const LIBRARY_TABS = ['all', 'playlists', 'liked', 'downloads', 'albums', 'artists', 'generated'] as const;
export type LibraryTab = (typeof LIBRARY_TABS)[number];

const VIEWS = ['row', 'grid', 'list'] as const;
const SIZES = ['s', 'm', 'l'] as const;
const TAB_VIEWS = ['grid', 'list', 'compact'] as const;
const TAB_SORTS = ['recent', 'name', 'played', 'added', 'year'] as const;

export interface Pin {
  kind: PinKind;
  /** Album/playlist/artist/station id, or the genre name; empty for liked, downloads, recap. */
  id: string;
  name: string;
  subtitle: string;
}

export interface HomeSection {
  id: string;
  type: SectionType;
  visible: boolean;
  view: (typeof VIEWS)[number];
  size: (typeof SIZES)[number];
  count: number;
  /** Only for the genre spotlight. */
  genre: string;
}

export interface TabSettings {
  view: (typeof TAB_VIEWS)[number];
  sort: (typeof TAB_SORTS)[number];
  hiRes: boolean;
  downloaded: boolean;
  genre: string;
}

export interface Layout {
  v: 1;
  home: { greeting: boolean; tiles: Pin[]; sections: HomeSection[] };
  library: {
    tabs: { key: LibraryTab; visible: boolean }[];
    open: LibraryTab;
    settings: Partial<Record<LibraryTab, TabSettings>>;
    coverSize: number;
    pinnedFirst: boolean;
  };
  pins: Pin[];
}

const MAX_SECTIONS = 30;
const MAX_TILES = 8;
const MAX_PINS = 60;
const MAX_COUNT = 40;
/** A layout is a few KB; anything near this is not a layout. */
const MAX_BYTES = 64 * 1024;

const section = (type: SectionType, view: HomeSection['view'], size: HomeSection['size'], count: number, visible = true): HomeSection => ({
  id: type,
  type,
  visible,
  view,
  size,
  count,
  genre: '',
});

/** What a member sees before arranging anything: today's Home, in today's order. */
export function defaultLayout(): Layout {
  return {
    v: 1,
    home: {
      greeting: true,
      tiles: [
        { kind: 'liked', id: '', name: 'Liked songs', subtitle: '' },
        { kind: 'downloads', id: '', name: 'Downloads', subtitle: '' },
        { kind: 'recap', id: '', name: 'Your listening', subtitle: '' },
        { kind: 'radio', id: '', name: 'Radio', subtitle: '' },
      ],
      sections: [
        section('resume', 'row', 'm', 1),
        section('tiles', 'grid', 'm', 4),
        section('pinned', 'row', 'l', 10),
        section('friends', 'row', 'm', 10),
        section('recent', 'row', 'm', 12),
        section('wrapped', 'row', 'm', 6),
        section('jump', 'list', 'm', 8),
        section('rediscover', 'grid', 's', 8, false),
        section('onthisday', 'list', 'm', 5, false),
        section('top', 'row', 'm', 10, false),
        section('random', 'row', 'm', 12, false),
        section('artists', 'row', 'm', 12, false),
        section('radio', 'row', 'm', 8, false),
      ],
    },
    library: {
      tabs: LIBRARY_TABS.map((key) => ({ key, visible: true })),
      open: 'all',
      settings: {},
      coverSize: 1,
      pinnedFirst: true,
    },
    pins: [],
  };
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return !!v && typeof v === 'object' && !Array.isArray(v);
}

function oneOf<T extends string>(options: readonly T[], value: unknown, fallback: T): T {
  return typeof value === 'string' && (options as readonly string[]).includes(value) ? (value as T) : fallback;
}

const text = (v: unknown, max = 200) => (typeof v === 'string' ? v.trim().slice(0, max) : '');
const bool = (v: unknown, fallback: boolean) => (typeof v === 'boolean' ? v : fallback);

function int(v: unknown, fallback: number, min: number, max: number): number {
  return typeof v === 'number' && Number.isFinite(v) ? Math.min(max, Math.max(min, Math.round(v))) : fallback;
}

function pin(raw: unknown): Pin | null {
  if (!isRecord(raw)) return null;
  const kind = oneOf(PIN_KINDS, raw.kind, 'album');
  if (raw.kind !== kind) return null;
  const id = text(raw.id, 128);
  // These point at something; without an id there's nothing to open.
  if ((kind === 'album' || kind === 'playlist' || kind === 'artist' || kind === 'genre') && !id) return null;
  return { kind, id, name: text(raw.name) || 'Untitled', subtitle: text(raw.subtitle) };
}

function pins(raw: unknown, max: number): Pin[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: Pin[] = [];
  for (const item of raw) {
    const p = pin(item);
    if (!p) continue;
    const key = `${p.kind}:${p.id}`;
    if (seen.has(key)) continue;
    seen.add(key);
    out.push(p);
    if (out.length >= max) break;
  }
  return out;
}

function tabSettings(raw: unknown): TabSettings | null {
  if (!isRecord(raw)) return null;
  return {
    view: oneOf(TAB_VIEWS, raw.view, 'grid'),
    sort: oneOf(TAB_SORTS, raw.sort, 'recent'),
    hiRes: bool(raw.hiRes, false),
    downloaded: bool(raw.downloaded, false),
    genre: text(raw.genre, 80),
  };
}

/** Member input in, a complete well-formed layout out. */
export function normalizeLayout(raw: unknown): Layout {
  const base = defaultLayout();
  if (!isRecord(raw)) return base;

  const home = isRecord(raw.home) ? raw.home : {};
  const defaults = new Map(base.home.sections.map((s) => [s.type, s]));
  const sections: HomeSection[] = [];
  const ids = new Set<string>();
  if (Array.isArray(home.sections)) {
    for (const item of home.sections) {
      if (!isRecord(item) || sections.length >= MAX_SECTIONS) continue;
      const type = oneOf(SECTION_TYPES, item.type, 'recent');
      if (item.type !== type) continue;
      const fallback = defaults.get(type) ?? section(type, 'row', 'm', 10);
      // Most sections appear once; only the genre spotlight can repeat.
      let id = text(item.id, 40) || type;
      if (type !== 'genre' && ids.has(type)) continue;
      if (ids.has(id)) id = `${type}-${sections.length}`;
      ids.add(id);
      ids.add(type);
      sections.push({
        id,
        type,
        visible: bool(item.visible, true),
        view: oneOf(VIEWS, item.view, fallback.view),
        size: oneOf(SIZES, item.size, fallback.size),
        count: int(item.count, fallback.count, 1, MAX_COUNT),
        genre: type === 'genre' ? text(item.genre, 80) : '',
      });
    }
    // Section types this layout predates are added, hidden, at the end, so a
    // new kind of section shows up in "Add a section" rather than nowhere.
    for (const s of base.home.sections) {
      if (!ids.has(s.type)) sections.push({ ...s, visible: false });
    }
  }

  const lib = isRecord(raw.library) ? raw.library : {};
  const tabs: Layout['library']['tabs'] = [];
  if (Array.isArray(lib.tabs)) {
    for (const t of lib.tabs) {
      if (!isRecord(t)) continue;
      const key = oneOf(LIBRARY_TABS, t.key, 'all');
      if (t.key !== key || tabs.some((x) => x.key === key)) continue;
      tabs.push({ key, visible: bool(t.visible, true) });
    }
  }
  for (const key of LIBRARY_TABS) if (!tabs.some((t) => t.key === key)) tabs.push({ key, visible: true });

  const settings: Layout['library']['settings'] = {};
  if (isRecord(lib.settings)) {
    for (const key of LIBRARY_TABS) {
      const s = tabSettings(lib.settings[key]);
      if (s) settings[key] = s;
    }
  }

  return {
    v: 1,
    home: {
      greeting: bool(home.greeting, true),
      tiles: Array.isArray(home.tiles) ? pins(home.tiles, MAX_TILES) : base.home.tiles,
      sections: sections.length ? sections : base.home.sections,
    },
    library: {
      tabs,
      open: oneOf(LIBRARY_TABS, lib.open, 'all'),
      settings,
      coverSize: int(lib.coverSize, 1, 0, 2),
      pinnedFirst: bool(lib.pinnedFirst, true),
    },
    pins: pins(raw.pins, MAX_PINS),
  };
}

export async function getLayout(userId: string): Promise<Layout> {
  const { rows } = await pool.query<{ layout: unknown }>('SELECT layout FROM user_layouts WHERE user_id = $1', [userId]);
  return normalizeLayout(rows[0]?.layout ?? null);
}

/**
 * Clients save a second or so after the last change, so a few dozen saves in
 * ten minutes is a busy rearrange; hundreds is a loop or a script.
 */
const SAVES_PER_WINDOW = 120;
const SAVE_WINDOW_MS = 10 * 60 * 1000;
const saves = new Map<string, number[]>();

function throttleSave(userId: string) {
  const now = Date.now();
  const recent = (saves.get(userId) ?? []).filter((t) => now - t < SAVE_WINDOW_MS);
  if (recent.length >= SAVES_PER_WINDOW) {
    throw new AuthError('Too many layout changes just now — try again in a few minutes.', 429, 'rate_limited');
  }
  recent.push(now);
  saves.set(userId, recent);
  if (saves.size > 500) {
    for (const [id, times] of saves) if (times.every((t) => now - t >= SAVE_WINDOW_MS)) saves.delete(id);
  }
}

export async function saveLayout(userId: string, raw: unknown): Promise<Layout> {
  throttleSave(userId);
  const layout = normalizeLayout(isRecord(raw) && 'layout' in raw ? raw.layout : raw);
  const json = JSON.stringify(layout);
  if (json.length > MAX_BYTES) return getLayout(userId);
  await pool.query(
    `INSERT INTO user_layouts (user_id, layout, updated_at) VALUES ($1, $2::jsonb, now())
     ON CONFLICT (user_id) DO UPDATE SET layout = excluded.layout, updated_at = now()`,
    [userId, json],
  );
  return layout;
}

export async function resetLayout(userId: string): Promise<Layout> {
  await pool.query('DELETE FROM user_layouts WHERE user_id = $1', [userId]);
  return defaultLayout();
}

// ------------------------------------------------------------------ sections

/**
 * Albums the member played a lot, but not for a while: at least three plays,
 * none in the last two months. Only albums still in the archive are returned.
 */
export async function rediscover(userId: string, limit: number): Promise<Album[]> {
  const { rows } = await pool.query<{ album_id: string }>(
    `SELECT album_id
       FROM play_history
      WHERE user_id = $1 AND album_id IS NOT NULL
      GROUP BY album_id
     HAVING count(*) >= 3 AND max(played_at) < now() - interval '60 days'
      ORDER BY count(*) DESC
      LIMIT $2`,
    [userId, Math.min(100, limit * 2)],
  );
  return rows
    .map((r) => library.getAlbum(r.album_id))
    .filter((a): a is Album => !!a)
    .slice(0, limit);
}

/** What the member was playing this day a year ago (a day either side). */
export async function onThisDay(userId: string, limit: number): Promise<{ track: Track; playedAt: string }[]> {
  const { rows } = await pool.query<{ track_id: string; played_at: Date }>(
    `SELECT track_id, min(played_at) AS played_at
       FROM play_history
      WHERE user_id = $1
        AND played_at BETWEEN now() - interval '1 year' - interval '1 day'
                          AND now() - interval '1 year' + interval '1 day'
      GROUP BY track_id
      ORDER BY count(*) DESC, min(played_at)
      LIMIT $2`,
    [userId, Math.min(100, limit * 2)],
  );
  const out: { track: Track; playedAt: string }[] = [];
  for (const r of rows) {
    const track = library.getTrack(r.track_id);
    if (track) out.push({ track, playedAt: new Date(r.played_at).toISOString() });
    if (out.length >= limit) break;
  }
  return out;
}
