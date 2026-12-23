import type { LyricNote } from '../types.js';

/**
 * Working out which song, and which line, something online is about.
 *
 * Pure functions only: no network, no database. Genius hands back a note and
 * the snippet of lyrics it was written on, as typed by whoever transcribed the
 * song. The archive has its own lyrics, with timings, typed by somebody else.
 * Lining the two up is all this file does, and everywhere it has to guess it
 * prefers dropping a note to putting it under the wrong words.
 */

/** Shared words needed before a snippet counts as found, out of 1. */
const ACCEPT = 0.8;
/** Passages longer than this open under their first line instead of their last. */
const MAX_PASSAGE_LINES = 4;
/** Snippets this short turn up by accident, so they must match exactly and unambiguously. */
const SHORT_SNIPPET = 3;
/** A longer snippet is cut, not refused: it opens under its first line anyway. */
const MAX_SNIPPET_WORDS = 120;
/**
 * Ceiling on the alignment work for one song, in table cells. An ordinary song
 * uses a fraction of it. It is there so that a freak one loses a few notes
 * instead of holding up everybody else's music: this runs on the only thread.
 */
const MAX_CELLS = 15_000_000;

/** Scripts written without spaces: every character is treated as a word. */
const UNSPACED = /[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Thai}]/gu;

/** Unicode folded, lower case, no accents or punctuation, single spaces. */
export function normaliseText(value: string): string {
  return value
    .normalize('NFKD')
    .replace(/\p{M}+/gu, '')
    .toLowerCase()
    // Dropped rather than spaced, so "don't", "don’t" and "dont" agree.
    .replace(/['’‘`´ʼ]/g, '')
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim();
}

function words(value: string): string[] {
  const text = normaliseText(
    value
      // Section headers — [Chorus: Somebody] — are Genius's, not the song's.
      .replace(/\[[^\]]*\]/g, ' ')
      // Word-by-word stamps in "enhanced" .lrc files.
      .replace(/<\d+:\d+(?:[.:]\d+)?>/g, ' '),
  );
  return text.replace(UNSPACED, ' $& ').split(/\s+/).filter(Boolean);
}

// --------------------------------------------------------------- songs

const FEATURED = /\s*[([]\s*(?:feat|ft|featuring|with)\b\.?[^)\]]*[)\]]|\s+(?:feat|ft|featuring)\b\.?\s.*$/giu;
const REMASTER_WORDS =
  '(?:(?:19|20)\\d{2}\\s+)?(?:digital(?:ly)?\\s+)?remaster(?:ed)?(?:\\s+(?:version|edition|(?:19|20)\\d{2}))*';
const REMASTER = new RegExp(`\\s*[([]\\s*${REMASTER_WORDS}\\s*[)\\]]|\\s+[-–—]\\s+${REMASTER_WORDS}\\s*$`, 'giu');

/**
 * A title without what says nothing about which recording it is: featured
 * guests and remaster notices. "Remix" and "Live" stay, because those *are*
 * different songs as far as notes and credits go.
 */
export function songTitle(value: string): string {
  return value.replace(FEATURED, '').replace(REMASTER, '').replace(/\s+/g, ' ').trim() || value.trim();
}

/** An artist's name without guests: "Drake (Ft. Rihanna)" is Drake. */
export function mainName(value: string): string {
  return value.replace(FEATURED, '').trim() || value.trim();
}

/** Two names for the same thing. "¥$" has no letters at all, so it is compared as written. */
function same(a: string, b: string): boolean {
  const x = normaliseText(a);
  const y = normaliseText(b);
  if (!x || !y) return a.trim().toLowerCase() === b.trim().toLowerCase() && a.trim() !== '';
  return x === y || x.replace(/^the /, '') === y.replace(/^the /, '');
}

export const sameTitle = (a: string, b: string) => same(songTitle(a), songTitle(b));
export const sameArtist = (a: string, b: string) => same(mainName(a), mainName(b));

// --------------------------------------------------------------- lines

export interface TimedLine {
  at: number;
  text: string;
}

/** A note as Genius has it: the snippet it was written on, not yet a place in the song. */
export interface Snippet {
  fragment: string;
  text: string;
  url: string;
}

/** Where a snippet was found: inclusive line indexes. */
interface Place {
  first: number;
  last: number;
}

/** The song's lyrics as one run of words, each remembering its line. */
interface Stream {
  words: string[];
  line: number[];
}

/**
 * The longest run of `a` that appears in order inside `b[from, to)`, as the
 * number of words and the first and last positions used in `b`.
 *
 * In order, because a bag of shared words alone would match "you and I" to
 * "I and you", and would stretch a passage back to a stray "the" on the line
 * before it.
 */
function align(a: string[], b: string[], from: number, to: number) {
  const width = to - from;
  const table = Array.from({ length: a.length + 1 }, () => new Uint16Array(width + 1));
  for (let i = a.length - 1; i >= 0; i--) {
    for (let j = width - 1; j >= 0; j--) {
      table[i]![j] =
        a[i] === b[from + j]
          ? table[i + 1]![j + 1]! + 1
          : Math.max(table[i + 1]![j]!, table[i]![j + 1]!);
    }
  }

  let first = -1;
  let last = -1;
  for (let i = 0, j = 0; i < a.length && j < width; ) {
    if (a[i] === b[from + j]) {
      if (first < 0) first = from + j;
      last = from + j;
      i++;
      j++;
    } else if (table[i + 1]![j]! >= table[i]![j + 1]!) i++;
    else j++;
  }
  return { shared: table[0]![0]!, first, last };
}

/**
 * Every place a snippet appears.
 *
 * It slides over the song word by word rather than line by line, because the
 * two transcriptions break lines in different places and that shouldn't cost
 * a match. A cheap count of shared words finds the likely spots; only those
 * are aligned properly, which keeps a long song quick on the Pi.
 */
function findPlaces(snippet: string[], song: Stream, budget: { cells: number }): Place[] {
  const size = snippet.length;
  // A little slack for ad-libs one transcription has and the other doesn't.
  const window = size <= SHORT_SNIPPET ? size : size + Math.floor(size * 0.25);
  const wanted = Math.ceil(size * ACCEPT - 1e-9);

  const need = new Map<string, number>();
  for (const word of snippet) need.set(word, (need.get(word) ?? 0) + 1);

  const have = new Map<string, number>();
  let shared = 0;
  const enter = (word: string | undefined) => {
    if (word === undefined || !need.has(word)) return;
    const count = (have.get(word) ?? 0) + 1;
    have.set(word, count);
    if (count <= need.get(word)!) shared++;
  };
  const leave = (word: string) => {
    if (!need.has(word)) return;
    const count = have.get(word)!;
    have.set(word, count - 1);
    if (count <= need.get(word)!) shared--;
  };

  for (let i = 0; i < window; i++) enter(song.words[i]);

  /*
   * A match may miss a fifth of the words, so its first word is one of these.
   * Aligning is the costly part, and this skips it nearly everywhere: without
   * it, one long repetitive song could hold up the whole server for seconds.
   */
  const openers = new Set(snippet.slice(0, size - wanted + 1));

  const places: Place[] = [];
  let best: { shared: number; first: number; last: number } | null = null;
  const settle = () => {
    if (best) places.push({ first: song.line[best.first]!, last: song.line[best.last]! });
    best = null;
  };

  for (let start = 0; start < song.words.length; start++) {
    // Past the best find so far: whatever comes next is another occurrence.
    if (best && start > (best as { last: number }).last) settle();

    // Nothing beats a word-for-word find, so don't look again until it's behind us.
    const perfect = best !== null && (best as { shared: number }).shared === size;
    if (!perfect && budget.cells > 0 && shared >= wanted && openers.has(song.words[start]!)) {
      budget.cells -= size * window;
      const found = align(snippet, song.words, start, Math.min(start + window, song.words.length));
      if (found.shared >= wanted) {
        const span = found.last - found.first;
        if (
          !best ||
          found.shared > best.shared ||
          (found.shared === best.shared && span < best.last - best.first)
        ) {
          best = found;
        }
      }
    }
    leave(song.words[start]!);
    enter(song.words[start + window]);
  }
  settle();
  return places;
}

/**
 * Pins notes to the timed lines, numbered in the order they come up.
 *
 * - A repeated chorus gets the same note, and the same number, each time.
 * - A note covering up to four lines opens with the first and sits under the
 *   last, so it never splits the passage. A longer one sits under the first,
 *   for that line only.
 * - Where two notes want the same line, the shorter snippet wins: it is the
 *   more specific of the two.
 */
export function matchNotes(snippets: Snippet[], lines: TimedLine[]): LyricNote[] {
  if (snippets.length === 0 || lines.length === 0) return [];

  const song: Stream = { words: [], line: [] };
  const lineWords = lines.map((line, index) => {
    const own = words(line.text);
    for (const word of own) {
      song.words.push(word);
      song.line.push(index);
    }
    return own.join(' ');
  });

  const budget = { cells: MAX_CELLS };
  const candidates = snippets
    .map((snippet, order) => {
      const all = words(snippet.fragment);
      // Ad-libs in brackets are the first thing the other transcription drops.
      const main = words(snippet.fragment.replace(/\([^)]*\)/g, ' '));
      const tries = main.length > 0 && main.length < all.length ? [all, main] : [all];
      let places: Place[] = [];
      let size = 0;
      for (const attempt of tries) {
        const cut = attempt.slice(0, MAX_SNIPPET_WORDS);
        if (cut.length === 0) continue;
        places = findPlaces(cut, song, budget);
        size = cut.length;
        if (places.length > 0) break;
      }
      /*
       * "Bentley" or "for you" can turn up in several unrelated lines, and
       * nothing says which was meant. The same line sung again is fine.
       */
      if (size <= SHORT_SNIPPET) {
        const spots = new Set(places.map((place) => lineWords.slice(place.first, place.last + 1).join(' ')));
        if (spots.size > 1) places = [];
      }
      return { snippet, order, size, places };
    })
    .sort((a, b) => a.size - b.size || a.order - b.order);

  const taken = new Set<number>();
  const pinned: { order: number; first: number; anchor: number; snippet: Snippet }[] = [];
  for (const { snippet, order, places } of candidates) {
    for (const place of places) {
      const long = place.last - place.first + 1 > MAX_PASSAGE_LINES;
      const last = long ? place.first : place.last;
      const covered = Array.from({ length: last - place.first + 1 }, (_, i) => place.first + i);
      if (covered.some((line) => taken.has(line))) continue;
      covered.forEach((line) => taken.add(line));
      pinned.push({ order, first: place.first, anchor: last, snippet });
    }
  }
  pinned.sort((a, b) => a.first - b.first);

  const numbers = new Map<number, number>();
  return pinned.map(({ order, first, anchor, snippet }) => {
    if (!numbers.has(order)) numbers.set(order, numbers.size + 1);
    const anchorAt = lines[anchor]!.at;
    // Two voices can share a timestamp, so "after" means later, not merely next.
    const after = lines.slice(anchor + 1).find((line) => line.at > anchorAt);
    return {
      n: numbers.get(order)!,
      startAt: lines[first]!.at,
      anchorAt,
      endAt: after?.at ?? null,
      text: snippet.text,
      url: snippet.url,
    };
  });
}
