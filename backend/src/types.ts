/**
 * Shared data model for the library index.
 *
 * The index is intentionally flat (three arrays + lookup maps) so it can be
 * serialised to a single JSON file, loaded in one read on boot, and queried
 * in memory without a database round trip. For 100k+ tracks this stays in the
 * low hundreds of MB of JSON on disk and loads in a couple of seconds.
 */

/** Where the cover art for an album/artist comes from. */
export type CoverSource =
  /** Picture embedded in the tags of a specific track. */
  | { kind: 'embedded'; trackId: string }
  /** Image file sitting next to the audio (cover.jpg, folder.png, ...). */
  | { kind: 'file'; path: string };

export interface Track {
  id: string;
  /** Path relative to MUSIC_ROOT. Always POSIX separators. */
  path: string;
  title: string;
  /** Every artist, shown together ("¥$ • Kanye West • Ty Dolla $ign"). */
  artist: string;
  /** The same artists one by one; the first is the main artist. */
  artists: string[];
  artistId: string;
  albumArtist: string;
  album: string;
  albumId: string;
  trackNo: number | null;
  discNo: number | null;
  year: number | null;
  genres: string[];
  /** Seconds. */
  duration: number | null;
  /** Bits per second. */
  bitrate: number | null;
  /** Hz, e.g. 44100. */
  sampleRate: number | null;
  bitsPerSample: number | null;
  channels: number | null;
  codec: string | null;
  container: string | null;
  lossless: boolean;
  /** File extension without the dot, lowercased. */
  ext: string;
  /** Bytes. */
  size: number;
  /** File mtime in ms — used for incremental rescans and "recently added". */
  mtimeMs: number;
  hasEmbeddedCover: boolean;
  /** Which entity owns the artwork used for this track (usually its album). */
  coverId: string | null;

  /**
   * Everything the tags carry beyond the basics.
   *
   * Optional on purpose: most files have none of it, and an index of 100k
   * tracks should not carry 100k empty objects. Absent means "the file didn't
   * say", never "we didn't look".
   */
  credits?: Credits;
  /** Beats per minute, where the file states one. */
  bpm?: number;
  /** Musical key as written in the tag, e.g. "Am" or "8A". */
  key?: string;
  mood?: string;
  isrc?: string;
  /** Loudness normalisation, in dB relative to the reference level. */
  replayGain?: ReplayGain;
  /** Plain lyrics from the tags, or the path to an .lrc file beside the audio. */
  lyrics?: string;
  lyricsFile?: string;
  /** Classical releases: the work and movement this track belongs to. */
  work?: string;
  movement?: string;
}

/** Liner notes, as far as the file records them. */
export interface Credits {
  composer?: string[];
  conductor?: string[];
  lyricist?: string[];
  writer?: string[];
  remixer?: string[];
  engineer?: string[];
  producer?: string[];
  label?: string[];
  catalogNumber?: string[];
}

/**
 * ReplayGain values, in dB, with the peak as a 0..1 ratio.
 *
 * The peak is what stops levelling from clipping: applying a positive gain to
 * a track that already peaks near full scale would distort it.
 */
export interface ReplayGain {
  trackGainDb?: number;
  trackPeak?: number;
  albumGainDb?: number;
}

export interface Album {
  id: string;
  name: string;
  artistId: string;
  artistName: string;
  year: number | null;
  genres: string[];
  trackCount: number;
  /** Sum of track durations in seconds. */
  duration: number;
  /** Distinct file extensions in the album, e.g. ["flac", "mp3"]. */
  formats: string[];
  /** True when every track in the album is a lossless format. */
  lossless: boolean;
  /**
   * The album's best bit depth and sample rate (Hz) among its lossless
   * tracks, worked out when the library loads (never stored). Null for a
   * lossy album or one whose files don't say.
   */
  bitDepth?: number | null;
  sampleRate?: number | null;
  /** Newest track mtime — powers the "recently added" rail. */
  addedAt: number;
  /** Album folder relative to MUSIC_ROOT (best-effort, for display/debug). */
  folder: string;
  hasCover: boolean;
  /**
   * Digital booklets found in the album folder, relative to MUSIC_ROOT.
   * Omitted when there are none, which is most releases.
   */
  booklets?: string[];
}

export interface Artist {
  id: string;
  name: string;
  albumCount: number;
  trackCount: number;
  duration: number;
  genres: string[];
  addedAt: number;
  hasCover: boolean;
}

export interface LibraryIndex {
  /** Bumped when the shape below changes so stale caches are discarded. */
  version: number;
  root: string;
  scannedAt: string;
  /** How long the last full scan took, in ms. */
  scanDurationMs: number;
  artists: Artist[];
  albums: Album[];
  tracks: Track[];
  /** Cover art sources keyed by album/artist id. Not exposed over the API. */
  covers: Record<string, CoverSource>;
}

export interface LibraryStats {
  artists: number;
  albums: number;
  tracks: number;
  /** Total playtime in seconds. */
  duration: number;
  /** Total size on disk in bytes. */
  size: number;
  formats: { ext: string; count: number }[];
  genres: number;
  scannedAt: string | null;
  scanning: boolean;
}

/** A note from Genius, pinned to the timed lyrics it explains. */
export interface LyricNote {
  /** The small number shown beside the lyric. A repeated passage repeats it. */
  n: number;
  /** `at` of the first lyric line it covers. */
  startAt: number;
  /** `at` of the line the note opens under. */
  anchorAt: number;
  /** `at` of the first line after it; null at the end of the song. */
  endAt: number | null;
  /** Plain text. Never render it as HTML. */
  text: string;
  /** The note on genius.com. */
  url: string;
}

export type RelationKind =
  | 'samples'
  | 'interpolates'
  | 'sampledIn'
  | 'coverOf'
  | 'coveredBy'
  | 'remixOf'
  | 'remixedBy';

/** Another song this one is tied to. */
export interface SongRelation {
  kind: RelationKind;
  title: string;
  /** Empty when the source doesn't say. */
  artist: string;
}

export type LinerNotesSource = 'tags' | 'musicbrainz' | 'genius';

export interface LinerNotes {
  notes: LyricNote[];
  /** Only the fields the file's own tags leave empty. */
  credits: Credits;
  relations: SongRelation[];
  /** Where the credits and relations came from, only those actually used. */
  sources: LinerNotesSource[];
  /** A slow source is still being asked; asking again in a few seconds gets the rest. */
  pending: boolean;
}
