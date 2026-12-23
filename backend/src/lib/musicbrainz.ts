import { config } from '../config.js';
import type { Credits, SongRelation, Track } from '../types.js';
import { mainName, sameArtist, sameTitle, songTitle } from './noteMatch.js';

/**
 * Credits from MusicBrainz: an open, keyless music encyclopaedia, and the best
 * source there is for who composed, engineered or conducted something.
 *
 * Its one rule is one request a second from each server, and it blocks those
 * that ignore it. Everything therefore goes through a single queue, however
 * many members open however many songs at once.
 */

const FETCH_TIMEOUT_MS = 10_000;
/** A little over the second they ask for, so clock jitter never lands us inside it. */
const SPACING_MS = 1100;
/** Past this many waiting, give up now rather than answer a minute late. */
const MAX_WAITING = 20;
/** How far a recording's length may differ from the file's, in seconds. */
const DURATION_TOLERANCE = 8;
const MAX_PER_KIND = 8;

export interface MusicBrainzResult {
  credits: Credits;
  relations: SongRelation[];
}

export const musicbrainzEnabled = () => config.musicbrainzEnabled;

type Json = Record<string, unknown>;
const object = (value: unknown): Json => (value && typeof value === 'object' ? (value as Json) : {});
const list = (value: unknown): Json[] => (Array.isArray(value) ? value.map(object) : []);
const text = (value: unknown): string => (typeof value === 'string' ? value.replace(/\u0000/g, '').trim() : '');

const pause = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));
let queue: Promise<void> = Promise.resolve();
let waiting = 0;
let lastAskedAt = 0;

/** Waits for this request's turn. */
async function turn(): Promise<void> {
  if (waiting >= MAX_WAITING) throw new Error('musicbrainz queue is full');
  waiting++;
  const mine = queue.then(async () => {
    await pause(Math.max(0, lastAskedAt + SPACING_MS - Date.now()));
    lastAskedAt = Date.now();
  });
  queue = mine;
  try {
    await mine;
  } finally {
    waiting--;
  }
}

/** Null is "they don't have it"; a throw is "we couldn't ask". Same split as lib/lyrics.ts. */
async function ask(pathname: string, params: Record<string, string>): Promise<Json | null> {
  await turn();
  const url = new URL(`${config.musicbrainzApiBase.replace(/\/$/, '')}/ws/2${pathname}`);
  url.search = new URLSearchParams({ ...params, fmt: 'json' }).toString();

  const response = await fetch(url, {
    headers: {
      'User-Agent': `BoozieArchive/1.0 ( ${config.musicbrainzContact} )`,
      Accept: 'application/json',
    },
    signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
    redirect: 'error',
  });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`musicbrainz responded ${response.status}`);
  return object(await response.json());
}

function creditedArtist(recording: Json): string {
  return list(recording['artist-credit'])
    .map((entry) => `${text(entry.name)}${typeof entry.joinphrase === 'string' ? entry.joinphrase : ''}`)
    .join('')
    .trim();
}

/** Whether a recording is this track, going by its title, artist and length. */
function isTrack(recording: Json, track: Track): boolean {
  if (!sameTitle(text(recording.title), track.title)) return false;

  const artist = track.artists?.[0] ?? track.artist;
  const names = [creditedArtist(recording), text(list(recording['artist-credit'])[0]?.name)];
  if (!names.some((name) => name && (sameArtist(name, artist) || sameArtist(name, track.artist)))) return false;

  // A concert take has the studio title, with "live, 1999-07-24" kept aside.
  const aside = text(recording.disambiguation);
  const other = /\b(live|demo|remix|mix|acoustic|instrumental|karaoke|rehearsal)\b/i.exec(aside);
  if (other && !track.title.toLowerCase().includes(other[0].toLowerCase())) return false;

  const length = typeof recording.length === 'number' ? recording.length / 1000 : null;
  return !length || !track.duration || Math.abs(length - track.duration) <= DURATION_TOLERANCE;
}

/** Inside double quotes only these two mean anything to their search. */
const quoted = (value: string) => `"${value.replace(/["\\]/g, '\\$&')}"`;

async function findRecording(track: Track): Promise<string | null> {
  // The code printed on the recording itself, when the file carries one. Still
  // checked against the title: tags get copied between versions of a song.
  const isrc = track.isrc?.replace(/[^A-Za-z0-9]/g, '').toUpperCase();
  if (isrc && /^[A-Z]{2}[A-Z0-9]{3}\d{7}$/.test(isrc)) {
    const answer = await ask(`/isrc/${isrc}`, { inc: 'artist-credits' });
    const match = list(answer?.recordings).find((recording) => isTrack(recording, track));
    if (match) return text(match.id) || null;
  }

  const artist = mainName(track.artists?.[0] ?? track.artist);
  const answer = await ask('/recording', {
    query: `recording:${quoted(songTitle(track.title))} AND artist:${quoted(artist)}`,
    limit: '15',
  });
  const match = list(answer?.recordings).find((recording) => isTrack(recording, track));
  return match ? text(match.id) || null : null;
}

/** MusicBrainz's names for a role, and the field each belongs in here. */
const RECORDING_ROLES: Record<string, keyof Credits> = {
  producer: 'producer',
  engineer: 'engineer',
  recording: 'engineer',
  mix: 'engineer',
  remixer: 'remixer',
  conductor: 'conductor',
};
const WORK_ROLES: Record<string, keyof Credits> = {
  composer: 'composer',
  lyricist: 'lyricist',
  writer: 'writer',
};

function readRecording(recording: Json): MusicBrainzResult {
  const people = new Map<keyof Credits, Set<string>>();
  const credit = (field: keyof Credits | undefined, relation: Json) => {
    const name = text(object(relation.artist).name).slice(0, 200);
    if (!field || !name) return;
    // An executive producer paid for the record; "Producer" would mislead.
    if (Array.isArray(relation.attributes) && relation.attributes.includes('executive')) return;
    people.set(field, (people.get(field) ?? new Set()).add(name));
  };

  const relations: SongRelation[] = [];
  const relate = (kind: SongRelation['kind'], other: Json) => {
    const title = text(other.title).slice(0, 200);
    if (!title || relations.filter((entry) => entry.kind === kind).length >= MAX_PER_KIND) return;
    relations.push({ kind, title, artist: creditedArtist(other).slice(0, 200) });
  };

  for (const relation of list(recording.relations)) {
    const type = text(relation.type);
    const forward = relation.direction !== 'backward';

    if (relation.artist) credit(RECORDING_ROLES[type], relation);
    if (relation.work && type === 'performance') {
      // Who wrote it belongs to the song itself, one step further away.
      for (const inner of list(object(relation.work).relations)) {
        if (inner.artist) credit(WORK_ROLES[text(inner.type)], inner);
      }
    }
    if (relation.recording) {
      const other = object(relation.recording);
      if (type === 'samples material') relate(forward ? 'samples' : 'sampledIn', other);
      if (type === 'remix') relate(forward ? 'remixOf' : 'remixedBy', other);
    }
  }

  const credits: Credits = {};
  for (const [field, names] of people) credits[field] = [...names].slice(0, 24);
  return { credits, relations };
}

/** Everything MusicBrainz has on a track, or null when it doesn't know it. Throws when it can't be asked. */
export async function fetchMusicBrainz(track: Track): Promise<MusicBrainzResult | null> {
  const id = await findRecording(track);
  if (!id || !/^[0-9a-f-]{36}$/i.test(id)) return null;
  const recording = await ask(`/recording/${id}`, {
    // Spaces, which go out as the "+" their list syntax wants; a literal "+" would be escaped.
    inc: 'artist-credits artist-rels recording-rels work-rels work-level-rels',
  });
  return recording ? readRecording(recording) : null;
}
