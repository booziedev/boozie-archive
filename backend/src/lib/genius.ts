import { config } from '../config.js';
import type { Credits, RelationKind, SongRelation, Track } from '../types.js';
import { mainName, sameArtist, sameTitle, songTitle, type Snippet } from './noteMatch.js';

/**
 * Notes, writers, samples and covers from Genius.
 *
 * Off without a token. The API gives metadata and the notes people wrote about
 * the lyrics, but never the lyrics: those live only in the page HTML, which
 * their terms forbid scraping, so nothing here goes near genius.com itself.
 */

const USER_AGENT = 'BoozieArchive/1.0 (+self-hosted personal music archive)';
const FETCH_TIMEOUT_MS = 8000;
const NOTES_PER_PAGE = 50;
const MAX_NOTE_PAGES = 4;
/** Longest note kept. The screen folds anything over three lines anyway. */
const MAX_NOTE_LENGTH = 3000;
const MAX_FRAGMENT_LENGTH = 4000;
/** A famous break is sampled in hundreds of songs; a sleeve would name a few. */
const MAX_PER_KIND = 8;

export interface GeniusResult {
  snippets: Snippet[];
  credits: Credits;
  relations: SongRelation[];
}

export const geniusEnabled = () => config.geniusAccessToken !== '';

type Json = Record<string, unknown>;
const object = (value: unknown): Json => (value && typeof value === 'object' ? (value as Json) : {});
const list = (value: unknown): Json[] => (Array.isArray(value) ? value.map(object) : []);
/** Zero-width spaces are all over Genius, and Postgres refuses NUL inside jsonb. */
const text = (value: unknown): string =>
  typeof value === 'string' ? value.replace(/[\u200b\u0000]/g, '').trim() : '';

/**
 * One request. Null means Genius answered and has no such thing; a throw means
 * we couldn't ask, which must never be remembered as "there are no notes".
 */
async function ask(pathname: string, params: Record<string, string> = {}): Promise<Json | null> {
  const url = new URL(`${config.geniusApiBase.replace(/\/$/, '')}${pathname}`);
  url.search = new URLSearchParams({ ...params, text_format: 'plain' }).toString();

  const response = await fetch(url, {
    headers: {
      Authorization: `Bearer ${config.geniusAccessToken}`,
      'User-Agent': USER_AGENT,
      Accept: 'application/json',
    },
    signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
    // The token goes to this host and nowhere a redirect might point.
    redirect: 'error',
  });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`genius responded ${response.status}`);
  return object(object(await response.json()).response);
}

/** The song's Genius id, only when both the title and the main artist agree. */
async function findSong(track: Track): Promise<number | null> {
  const artist = track.artists?.[0] ?? track.artist;
  const found = await ask('/search', { q: `${songTitle(track.title)} ${mainName(artist)}` });

  for (const hit of list(found?.hits)) {
    if (hit.type !== 'song') continue;
    const song = object(hit.result);
    if (typeof song.id !== 'number' || !sameTitle(text(song.title), track.title)) continue;
    // A duo is one artist on some songs and two on others, on either side.
    const names = [
      text(object(song.primary_artist).name),
      text(song.artist_names),
      ...list(song.primary_artists).map((entry) => text(entry.name)),
    ];
    if (names.some((name) => name && (sameArtist(name, artist) || sameArtist(name, track.artist)))) {
      return song.id;
    }
  }
  return null;
}

const KINDS: Record<string, RelationKind> = {
  samples: 'samples',
  interpolates: 'interpolates',
  sampled_in: 'sampledIn',
  cover_of: 'coverOf',
  covered_by: 'coveredBy',
  remix_of: 'remixOf',
  remixed_by: 'remixedBy',
};

function readRelations(song: Json): SongRelation[] {
  return list(song.song_relationships).flatMap((group) => {
    const kind = KINDS[text(group.relationship_type) || text(group.type)];
    if (!kind) return [];
    return list(group.songs)
      .map((entry) => ({
        kind,
        title: text(entry.title).slice(0, 200),
        artist: text(object(entry.primary_artist).name).slice(0, 200),
      }))
      .filter((relation) => relation.title)
      .slice(0, MAX_PER_KIND);
  });
}

function readCredits(song: Json): Credits {
  const names = (value: unknown) => {
    const found = [...new Set(list(value).map((entry) => text(entry.name).slice(0, 200)).filter(Boolean))];
    return found.length > 0 ? found.slice(0, 24) : undefined;
  };
  return { writer: names(song.writer_artists), producer: names(song.producer_artists) };
}

/** Only links to Genius itself are ever passed on to a member's browser. */
function noteUrl(value: unknown): string | null {
  const url = text(value);
  return url.startsWith('https://genius.com/') ? url.slice(0, 500) : null;
}

/**
 * The note worth showing on a snippet: written or approved by the artist
 * first, then one Genius's editors accepted. Unreviewed ones are left out —
 * anybody can type anything there.
 */
function readSnippet(referent: Json): Snippet | null {
  // The "about this song" text hangs off the title, not off any lyric.
  if (referent.is_description === true) return null;
  const fragment = text(referent.fragment).slice(0, MAX_FRAGMENT_LENGTH);
  const notes = list(referent.annotations);
  const note =
    notes.find((entry) => entry.verified === true || entry.state === 'verified') ??
    notes.find((entry) => entry.state === 'accepted');
  if (!fragment || !note) return null;

  const body = text(object(note.body).plain).replace(/\n{3,}/g, '\n\n');
  const url = noteUrl(note.url) ?? noteUrl(note.share_url) ?? noteUrl(referent.url);
  if (!body || !url) return null;
  return {
    fragment,
    text: body.length > MAX_NOTE_LENGTH ? `${body.slice(0, MAX_NOTE_LENGTH).trimEnd()}…` : body,
    url,
  };
}

async function fetchSnippets(songId: number): Promise<Snippet[]> {
  const snippets: Snippet[] = [];
  for (let page = 1; page <= MAX_NOTE_PAGES; page++) {
    const answer = await ask('/referents', {
      song_id: String(songId),
      per_page: String(NOTES_PER_PAGE),
      page: String(page),
    });
    const referents = list(answer?.referents);
    for (const referent of referents) {
      const snippet = readSnippet(referent);
      if (snippet) snippets.push(snippet);
    }
    if (referents.length < NOTES_PER_PAGE) break;
  }
  return snippets;
}

/** Everything Genius has on a track, or null when it doesn't know the song. Throws when it can't be asked. */
export async function fetchGenius(track: Track): Promise<GeniusResult | null> {
  const id = await findSong(track);
  if (id === null) return null;
  const [answer, snippets] = await Promise.all([ask(`/songs/${id}`), fetchSnippets(id)]);
  const song = object(answer?.song);
  return { snippets, credits: readCredits(song), relations: readRelations(song) };
}
