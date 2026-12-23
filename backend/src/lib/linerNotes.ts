import { config } from '../config.js';
import { pool } from '../db/pool.js';
import type {
  Credits,
  LinerNotes,
  LinerNotesSource,
  RelationKind,
  SongRelation,
  Track,
} from '../types.js';
import { AuthError } from './auth.js';
import { InFlight, TtlCache } from './cache.js';
import { fetchGenius, geniusEnabled, type GeniusResult } from './genius.js';
import { resolveLyrics } from './lyrics.js';
import { fetchMusicBrainz, musicbrainzEnabled, type MusicBrainzResult } from './musicbrainz.js';
import { matchNotes } from './noteMatch.js';

/**
 * Liner notes: what a record sleeve would have told you.
 *
 * The file's own tags come first, field by field, and online sources only fill
 * what they leave empty. Nothing found here is written to the audio files or
 * the library index, so it can all be thrown away and asked for again.
 *
 * Genius's notes are stored as it sends them, still attached to a snippet of
 * lyrics, and matched to the timed lines on every request. A replaced .lrc
 * then can't leave notes under the wrong words.
 */

type Online = 'genius' | 'musicbrainz';

interface Found {
  /** Which sources answered. One switched on since then means asking again. */
  asked: Online[];
  genius: GeniusResult | null;
  musicbrainz: MusicBrainzResult | null;
}

const DAY_MS = 24 * 60 * 60 * 1000;
/** Songs nobody has notes for are asked about again after this: notes get written. */
const MISS_TTL_DAYS = 7;

/** For LINER_NOTES_TTL_DAYS=0, where nothing may touch the database. */
const memory = new TtlCache<Found>(60 * 60 * 1000, 300);
/**
 * Answers missing a source that couldn't be reached. Kept a few minutes so an
 * outage isn't hammered by everybody pressing play, and never stored, so it
 * isn't mistaken for "there are no notes" once the source is back.
 */
const partial = new TtlCache<Found>(5 * 60 * 1000, 300);
const inFlight = new InFlight<Found>();

/**
 * How long a reply waits for the slowest source. MusicBrainz can take ten
 * seconds on a busy evening, and the notes, which come from Genius, shouldn't
 * miss the first verse over it. The lookup carries on after the reply.
 */
const PATIENCE_MS = 2500;
/** What a lookup still running has found so far. */
const soFar = new Map<string, Found>();

function enabledSources(): Online[] {
  const sources: Online[] = [];
  if (geniusEnabled()) sources.push('genius');
  if (musicbrainzEnabled()) sources.push('musicbrainz');
  return sources;
}

const isEmpty = (found: Found) => {
  const has = (part: GeniusResult | MusicBrainzResult | null) =>
    part !== null &&
    (part.relations.length > 0 || Object.values(part.credits).some((names) => names && names.length > 0));
  return !has(found.genius) && !has(found.musicbrainz) && !found.genius?.snippets.length;
};

interface Row {
  title: string;
  artist: string;
  payload: Found;
  status: 'ok' | 'none';
  fetched_at: Date;
}

/** The stored answer for a track as it is tagged today, and whether it's due another look. */
async function readStored(track: Track): Promise<{ found: Found; fresh: boolean } | null> {
  const { rows } = await pool.query<Row>(
    'SELECT title, artist, payload, status, fetched_at FROM liner_notes WHERE track_id = $1',
    [track.id],
  );
  const row = rows[0];
  // Retagged since: what's stored may be about a different song altogether.
  if (!row || row.title !== track.title || row.artist !== track.artist) return null;

  const days = row.status === 'none' ? Math.min(MISS_TTL_DAYS, config.linerNotesTtlDays) : config.linerNotesTtlDays;
  const fresh =
    Date.now() - row.fetched_at.getTime() < days * DAY_MS &&
    enabledSources().every((source) => row.payload.asked.includes(source));
  return { found: row.payload, fresh };
}

async function store(track: Track, found: Found): Promise<void> {
  await pool.query(
    `INSERT INTO liner_notes (track_id, title, artist, payload, status, fetched_at)
     VALUES ($1, $2, $3, $4, $5, now())
     ON CONFLICT (track_id) DO UPDATE
       SET title = EXCLUDED.title, artist = EXCLUDED.artist, payload = EXCLUDED.payload,
           status = EXCLUDED.status, fetched_at = EXCLUDED.fetched_at`,
    [track.id, track.title, track.artist, JSON.stringify(found), isEmpty(found) ? 'none' : 'ok'],
  );
}

/** Asks every source at once; one being down doesn't lose the other's answer. */
async function askOnline(track: Track, progress: Found): Promise<Found> {
  const [genius, musicbrainz] = await Promise.allSettled([
    geniusEnabled() ? fetchGenius(track).then((found) => (progress.genius = found)) : null,
    musicbrainzEnabled() ? fetchMusicBrainz(track).then((found) => (progress.musicbrainz = found)) : null,
  ]);
  const asked = enabledSources().filter(
    (source) => (source === 'genius' ? genius : musicbrainz).status === 'fulfilled',
  );
  return {
    asked,
    genius: genius.status === 'fulfilled' ? genius.value : null,
    musicbrainz: musicbrainz.status === 'fulfilled' ? musicbrainz.value : null,
  };
}

const keyOf = (track: Track) => `${track.id}\u0000${track.title}\u0000${track.artist}`;

async function lookUp(track: Track): Promise<Found> {
  const sources = enabledSources();
  if (sources.length === 0 || !track.title || !track.artist) {
    return { asked: [], genius: null, musicbrainz: null };
  }

  const keep = config.linerNotesTtlDays > 0;
  const key = keyOf(track);

  return inFlight.run(key, async () => {
    const stored = keep ? await readStored(track) : null;
    if (stored?.fresh) return stored.found;
    const recent = partial.get(key) ?? (keep ? undefined : memory.get(key));
    if (recent) return recent;

    // An old answer is worth showing while the new one is fetched.
    const progress: Found = {
      asked: [],
      genius: stored?.found.genius ?? null,
      musicbrainz: stored?.found.musicbrainz ?? null,
    };
    soFar.set(key, progress);
    const found = await askOnline(track, progress).finally(() => soFar.delete(key));
    if (found.asked.length === sources.length) {
      if (keep) await store(track, found);
      else memory.set(key, found);
      return found;
    }
    // A source was down: an old answer, where there is one, beats a gap.
    const best: Found = {
      asked: found.asked,
      genius: found.genius ?? stored?.found.genius ?? null,
      musicbrainz: found.musicbrainz ?? stored?.found.musicbrainz ?? null,
    };
    partial.set(key, best);
    return best;
  });
}

const FIELDS = [
  'composer',
  'writer',
  'lyricist',
  'producer',
  'engineer',
  'conductor',
  'remixer',
  'label',
  'catalogNumber',
] as const satisfies readonly (keyof Credits)[];

const has = (names: string[] | undefined): names is string[] => (names?.length ?? 0) > 0;

/** Tags, then MusicBrainz, then Genius: the first to name anybody fills the whole field. */
function mergeCredits(track: Track, found: Found, used: Set<LinerNotesSource>): Credits {
  const credits: Credits = {};
  for (const field of FIELDS) {
    if (has(track.credits?.[field])) {
      used.add('tags');
      continue;
    }
    for (const source of ['musicbrainz', 'genius'] as const) {
      const names = found[source]?.credits[field];
      if (!has(names)) continue;
      credits[field] = names;
      used.add(source);
      break;
    }
  }
  return credits;
}

/** Genius first here, kind by kind: samples are what it is best at. */
function mergeRelations(found: Found, used: Set<LinerNotesSource>): SongRelation[] {
  const relations: SongRelation[] = [];
  const kinds = new Set<RelationKind>();
  for (const source of ['genius', 'musicbrainz'] as const) {
    const fresh = (found[source]?.relations ?? []).filter((relation) => !kinds.has(relation.kind));
    if (fresh.length === 0) continue;
    relations.push(...fresh);
    fresh.forEach((relation) => kinds.add(relation.kind));
    used.add(source);
  }
  return relations;
}

export async function linerNotes(track: Track): Promise<LinerNotes> {
  const lookup = lookUp(track);
  let timer: NodeJS.Timeout | undefined;
  const early = new Promise<null>((resolve) => {
    timer = setTimeout(() => resolve(null), PATIENCE_MS);
  });
  const settled = await Promise.race([lookup, early]).finally(() => clearTimeout(timer));
  // Nobody is waiting on it any more, so a late failure has nowhere to go.
  if (!settled) lookup.catch(() => undefined);
  const found = settled ?? { ...(soFar.get(keyOf(track)) ?? { asked: [], genius: null, musicbrainz: null }) };

  const used = new Set<LinerNotesSource>();
  const credits = mergeCredits(track, found, used);
  const relations = mergeRelations(found, used);

  // Without timings there is no line to open a note under, so there are none.
  const snippets = found.genius?.snippets ?? [];
  const lyrics = snippets.length > 0 ? await resolveLyrics(track) : null;

  return {
    notes: matchNotes(snippets, lyrics?.synced ?? []),
    credits,
    relations,
    sources: (['tags', 'musicbrainz', 'genius'] as const).filter((source) => used.has(source)),
    pending: settled === null,
  };
}

// --------------------------------------------------------------- limits

const WINDOW_MS = 60_000;
/** Far more songs than anybody opens in a minute, far fewer than a script would. */
const MAX_PER_WINDOW = 60;
const recentCalls = new Map<string, { count: number; resetAt: number }>();

/** Each new song costs calls to somebody else's server, so a member can't ask without end. */
export function checkRate(userId: string): void {
  const now = Date.now();
  if (recentCalls.size > 500) {
    for (const [id, entry] of recentCalls) if (entry.resetAt <= now) recentCalls.delete(id);
  }
  const entry = recentCalls.get(userId);
  if (!entry || entry.resetAt <= now) {
    recentCalls.set(userId, { count: 1, resetAt: now + WINDOW_MS });
    return;
  }
  if (++entry.count > MAX_PER_WINDOW) {
    throw new AuthError('Too many songs at once. Give it a minute.', 429, 'slow_down');
  }
}
