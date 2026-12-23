import 'dotenv/config';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';

function str(name: string, fallback: string): string {
  const v = process.env[name];
  return v === undefined || v === '' ? fallback : v;
}

function int(name: string, fallback: number): number {
  const v = process.env[name];
  if (v === undefined || v === '') return fallback;
  const n = Number.parseInt(v, 10);
  return Number.isFinite(n) ? n : fallback;
}

function bool(name: string, fallback: boolean): boolean {
  const v = process.env[name];
  if (v === undefined || v === '') return fallback;
  return ['1', 'true', 'yes', 'on'].includes(v.toLowerCase());
}

function list(name: string, fallback: string[]): string[] {
  const v = process.env[name];
  if (v === undefined || v === '') return fallback;
  return v
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);
}

const dataDir = path.resolve(str('DATA_DIR', path.join(process.cwd(), 'data')));

/**
 * `import.meta.url` points at backend/src/config.ts in development and
 * backend/dist/config.js in production — one level below the backend root
 * either way.
 */
const backendRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const repoRoot = path.resolve(backendRoot, '..');

const FRONTEND_DIST_CANDIDATES: string[] = (() => {
  const explicit = str('FRONTEND_DIST', '');
  if (explicit) return [path.resolve(explicit)];
  return [
    // Normal checkout: <repo>/frontend/dist next to <repo>/backend.
    path.join(repoRoot, 'frontend', 'dist'),
    // A build copied in beside the server.
    path.join(backendRoot, 'frontend', 'dist'),
    path.join(backendRoot, 'public'),
    // Fall back to the working directory for unusual layouts.
    path.join(process.cwd(), '..', 'frontend', 'dist'),
    path.join(process.cwd(), 'frontend', 'dist'),
  ].filter((value, index, all) => all.indexOf(value) === index);
})();

export const config = {
  /** Absolute path to the root of the music collection. */
  musicRoot: path.resolve(str('MUSIC_ROOT', '/home/admin/ssd/mediausb/music/')),

  host: str('HOST', '0.0.0.0'),
  port: int('PORT', 1981),

  /** Where the JSON index and the cover cache live. */
  dataDir,
  indexFile: path.join(dataDir, 'library-index.json'),
  coverCacheDir: path.join(dataDir, 'covers'),
  /** Uploaded profile pictures live here, served back via /api/avatar/:file. */
  avatarDir: path.join(dataDir, 'avatars'),
  /** Largest profile picture accepted, in bytes. Animated GIFs get sizeable. */
  avatarMaxBytes: int('AVATAR_MAX_BYTES', 5 * 1024 * 1024),
  /** Uploaded playlist covers, served back via /api/playlist-cover/:file. */
  playlistCoverDir: path.join(dataDir, 'playlist-covers'),
  /** Uploaded radio station art, served back via /api/station-cover/:file. */
  stationCoverDir: path.join(dataDir, 'station-covers'),
  /** Artwork somebody uploaded for a featured item, via /api/featured-art/:file. */
  featuredArtDir: path.join(dataDir, 'featured-art'),
  /**
   * Catalogue artwork this server has fetched and kept.
   *
   * Separate from the uploads above because the two have different lifetimes:
   * an upload is somebody's own file and is deleted deliberately, while this
   * is a disposable cache that can be emptied at any time and refills itself.
   */
  externalArtDir: path.join(dataDir, 'external-art'),
  /**
   * How many catalogue images to keep before evicting the least recently
   * used. Unlike the album-cover cache, which is bounded by the size of the
   * collection, this one grows with every search anybody runs — on an SD card
   * that needs a ceiling.
   */
  externalArtCacheMax: int('EXTERNAL_ART_CACHE_MAX', 2000),
  /**
   * Suggested audio waits here — deliberately outside MUSIC_ROOT, so a file
   * nobody has reviewed is never indexed, streamed or downloadable.
   */
  suggestionDir: path.join(dataDir, 'suggestions'),
  /** Largest suggested audio file, in bytes. A long lossless track is big. */
  suggestionMaxBytes: int('SUGGESTION_MAX_BYTES', 150 * 1024 * 1024),
  /** Uploads one member may submit per hour. */
  suggestionUploadsPerHour: int('SUGGESTION_UPLOADS_PER_HOUR', 10),
  /**
   * Folder inside MUSIC_ROOT that accepted files are filed under, so they are
   * easy to find and re-tag later.
   */
  suggestionInbox: str('SUGGESTION_INBOX', 'Suggested'),

  /**
   * Allowed browser origins. "*" allows any origin, which is what you want
   * for a public, read-only archive served from a static host.
   */
  corsOrigins: list('CORS_ORIGINS', ['*']),

  /** Scan the library once at boot. Disable for very large libraries + cron. */
  scanOnStart: bool('SCAN_ON_START', true),
  /** Periodic rescan interval in minutes. 0 disables the timer. */
  scanIntervalMinutes: int('SCAN_INTERVAL_MINUTES', 360),
  /**
   * Rescan shortly after anything in MUSIC_ROOT changes (new albums, retags,
   * an .lrc dropped in). See lib/watcher.ts. The interval above stays as a net.
   */
  watchMusicRoot: bool('WATCH_MUSIC_ROOT', true),
  /** Number of files parsed in parallel. Keep modest on a Pi's SD/SSD. */
  scanConcurrency: int('SCAN_CONCURRENCY', Math.max(2, Math.min(8, os.cpus().length))),

  /** Bearer token required by POST /api/rescan. Empty string disables the route. */
  adminToken: str('ADMIN_TOKEN', ''),

  /** Generated cover thumbnail sizes (px). Requests are snapped to these. */
  coverSizes: list('COVER_SIZES', ['128', '320', '640'])
    .map((s) => Number.parseInt(s, 10))
    .filter((n) => Number.isFinite(n) && n > 0)
    .sort((a, b) => a - b),

  /** Follow symlinks while walking the collection. */
  followSymlinks: bool('FOLLOW_SYMLINKS', false),

  /**
   * Where to find the frontend's built `dist/` folder. When one of these exists
   * the server also serves the web app, so the Pi needs one process, one port
   * and one tunnel — and the browser talks to `/api` on its own origin, which
   * sidesteps CORS entirely.
   *
   * Candidates are derived from this file's own location first, so the lookup
   * works no matter which directory the process was started from (`pm2
   * resurrect`, a systemd unit with a different WorkingDirectory, or
   * `node /path/to/backend/dist/index.js` from anywhere all behave the same).
   * Set FRONTEND_DIST to pin it explicitly, or SERVE_FRONTEND=false to disable.
   */
  frontendDistCandidates: FRONTEND_DIST_CANDIDATES,
  serveFrontend: bool('SERVE_FRONTEND', true),

  logLevel: str('LOG_LEVEL', 'info'),

  // --- accounts, sessions, invites ---------------------------------------

  /**
   * When enabled (the default) every API route except the auth endpoints
   * requires a signed-in account, and registration requires an invite code.
   * Set AUTH_ENABLED=false to run the archive wide open with no database.
   */
  authEnabled: bool('AUTH_ENABLED', true),

  /**
   * Let signed-out visitors browse and play without an account. Registration
   * still needs an invite; this only relaxes reading.
   */
  allowPublicBrowse: bool('ALLOW_PUBLIC_BROWSE', false),

  databaseUrl: str('DATABASE_URL', 'postgres://boozie:boozie@localhost:5432/boozie_archive'),
  databasePoolMax: int('DATABASE_POOL_MAX', 8),
  databaseSsl: bool('DATABASE_SSL', false),

  /** How long a login lasts before the browser has to sign in again. */
  sessionTtlDays: int('SESSION_TTL_DAYS', 30),
  cookieName: str('COOKIE_NAME', 'boozie_session'),
  /**
   * Leave these alone for a LAN / Tailscale setup over plain HTTP. When the
   * frontend is hosted on a different origin (Cloudflare Pages) over HTTPS,
   * set COOKIE_SAMESITE=none and COOKIE_SECURE=true so the cookie is allowed
   * to travel cross-site.
   */
  cookieSameSite: (() => {
    const value = str('COOKIE_SAMESITE', 'lax').toLowerCase();
    return (['lax', 'strict', 'none'].includes(value) ? value : 'lax') as 'lax' | 'strict' | 'none';
  })(),
  cookieSecure: bool('COOKIE_SECURE', str('COOKIE_SAMESITE', 'lax').toLowerCase() === 'none'),

  minPasswordLength: int('MIN_PASSWORD_LENGTH', 8),

  /** Failed logins allowed per username+IP inside the window below. */
  loginMaxAttempts: int('LOGIN_MAX_ATTEMPTS', 10),
  loginWindowMinutes: int('LOGIN_WINDOW_MINUTES', 15),

  /**
   * Which proxies may set X-Forwarded-For.
   *
   * `true` would trust the header from ANY client, letting anyone forge their
   * IP and slip past the login throttle. cloudflared and Tailscale Funnel both
   * connect over the loopback interface, so trusting only that is correct and
   * safe. Set TRUST_PROXY to a comma-separated list of CIDRs for other setups,
   * or to `false` when nothing sits in front of the server.
   */
  trustProxy: (() => {
    const value = str('TRUST_PROXY', 'loopback');
    if (value === 'false') return false;
    if (value === 'loopback') return '127.0.0.1, ::1';
    return value;
  })(),

  // --- social features ----------------------------------------------------

  /** Messages one account may send per minute. */
  messageRatePerMinute: int('MESSAGE_RATE_PER_MINUTE', 30),
  /** Maximum characters in a direct message. */
  messageMaxLength: int('MESSAGE_MAX_LENGTH', 2000),
  /** Friend requests one account may send per hour. */
  friendRequestsPerHour: int('FRIEND_REQUESTS_PER_HOUR', 30),

  /**
   * How long a "listening now" status stays live without a heartbeat.
   *
   * The client beats every 20s while playing, so this leaves room for one
   * missed beat plus a slow request before a closed tab goes quiet.
   */
  presenceTtlSeconds: int('PRESENCE_TTL_SECONDS', 70),
  /**
   * How long a listen-along session survives without the host checking in.
   * Longer than the presence TTL: a host who is paused still beats, but a
   * backgrounded phone throttles timers hard, and dropping the party out from
   * under everyone is worse than holding it open a little longer.
   */
  partyTtlSeconds: int('PARTY_TTL_SECONDS', 150),

  /**
   * GIF / emoji search keys. Searches are proxied through this server so the
   * keys never reach the browser and the provider never sees a visitor's IP.
   * Without a key the picker simply reports that search is unavailable.
   */
  giphyApiKey: str('GIPHY_API_KEY', ''),
  tenorApiKey: str('TENOR_API_KEY', ''),
  /** emoji.gg needs no key; set to false to hide that tab. */
  emojiGgEnabled: bool('EMOJI_GG_ENABLED', true),

  // --- the music catalogue, for profile showcases --------------------------

  /**
   * Where to look up music this archive does not hold.
   *
   * Deezer's public search needs no key, no account and no OAuth, and unlike
   * Last.fm it still serves real artist photographs — Last.fm replaced theirs
   * with a placeholder star years ago over image rights, which rules it out
   * for a feature whose whole point is showing faces and covers.
   *
   * Overridable so the search can be pointed at a stub in testing.
   */
  catalogueApiBase: str('CATALOGUE_API_BASE', 'https://api.deezer.com'),
  /** Turn the catalogue off entirely; picks from the archive still work. */
  catalogueEnabled: bool('CATALOGUE_ENABLED', true),
  /** Catalogue searches one account may run per minute. */
  catalogueSearchesPerMinute: int('CATALOGUE_SEARCHES_PER_MINUTE', 60),

  // --- listening from outside the archive ---------------------------------

  /**
   * Last.fm API key, for the scrobble bridge.
   *
   * Reading somebody's recent tracks needs a key and nothing else — no OAuth,
   * no secret, no user session — so this one value is the whole dependency.
   * Create one at last.fm/api/account/create. Without it the Connections
   * section says so and the poller never runs.
   */
  /**
   * Navidrome, for importing members' playlists (lib/navidrome.ts).
   *
   * Set by the admin, never by a member: the server only ever talks to this
   * one address, so the import can't be turned into a way to make the Pi
   * fetch arbitrary URLs — which is also why it may point at a LAN or tailnet
   * address that assertSafeUrl would refuse for user input. Empty = the
   * feature is off and its button hidden.
   */
  navidromeUrl: str('NAVIDROME_URL', '').trim().replace(/\/+$/, ''),
  lastfmApiKey: str('LASTFM_API_KEY', ''),
  /** Overridable so the poller can be pointed at a local stub in tests. */
  lastfmApiBase: str('LASTFM_API_BASE', 'https://ws.audioscrobbler.com/2.0/'),
  /**
   * How often every connected account is checked, in seconds.
   *
   * One request per account per minute is far inside Last.fm's rate limit and
   * is as fresh as a polled status can sensibly be.
   */
  scrobblePollSeconds: int('SCROBBLE_POLL_SECONDS', 60),

  // --- lyrics --------------------------------------------------------------

  /**
   * Look lyrics up online when a track has neither a sidecar nor tags.
   *
   * LRCLIB is an open, keyless lyrics database whose synced lyrics come back in
   * plain LRC, so a fetched song scrolls exactly like one somebody ripped a
   * `.lrc` for by hand. Genius — the obvious other candidate — cannot do this:
   * its API returns metadata and a link, and the words live only in the page
   * HTML, which their terms forbid scraping.
   */
  lyricsOnlineEnabled: bool('LYRICS_ONLINE_ENABLED', true),
  /** Overridable so the lookup can be pointed at a stub in testing. */
  lrclibApiBase: str('LRCLIB_API_BASE', 'https://lrclib.net'),
  /**
   * Write fetched lyrics as a real `.lrc` beside the audio file.
   *
   * This is the only thing in the app that writes into MUSIC_ROOT, so it gets
   * its own switch. It never overwrites an existing file and only ever saves
   * time-synced lyrics — a plain block in a `.lrc` would be a lie about what
   * the file contains. The payoff is that a track needs the network once, and
   * the words survive a reinstall because they live with the music.
   */
  lyricsSaveSidecar: bool('LYRICS_SAVE_SIDECAR', true),

  // --- liner notes ---------------------------------------------------------

  /**
   * Genius client access token, for notes about the lyrics, samples and covers
   * (lib/genius.ts). Create an API client at genius.com/api-clients. Empty =
   * nothing is ever asked of Genius, and the book button never appears.
   */
  geniusAccessToken: str('GENIUS_ACCESS_TOKEN', '').trim(),
  /** Overridable so the lookup can be pointed at a stub in testing. */
  geniusApiBase: str('GENIUS_API_BASE', 'https://api.genius.com'),
  /** Fill credits the file's tags leave empty from MusicBrainz, which is keyless. */
  musicbrainzEnabled: bool('MUSICBRAINZ_ENABLED', true),
  musicbrainzApiBase: str('MUSICBRAINZ_API_BASE', 'https://musicbrainz.org'),
  /**
   * How MusicBrainz can reach whoever runs this server: they ask every client
   * for an address and block the ones without. A project page is enough.
   */
  musicbrainzContact: str('MUSICBRAINZ_CONTACT', 'https://github.com/booziedev/boozie-archive'),
  /**
   * How long a lookup is kept in the database, in days. 0 keeps nothing there:
   * results then live in memory for an hour, for anyone whose reading of the
   * Genius terms is that they shouldn't be stored.
   */
  linerNotesTtlDays: Math.max(0, int('LINER_NOTES_TTL_DAYS', 30)),
} as const;

/**
 * Hosts that may be referenced by a message attachment or an avatar.
 *
 * Rendering a remote image leaks the viewer's IP to whoever serves it, so the
 * set is limited to the providers the picker actually searches. Anything else
 * is rejected at write time, which also stops someone pointing an avatar at an
 * internal address to probe the network from other people's browsers.
 */
export const ALLOWED_MEDIA_HOSTS = new Set([
  'media.giphy.com',
  'media0.giphy.com',
  'media1.giphy.com',
  'media2.giphy.com',
  'media3.giphy.com',
  'media4.giphy.com',
  'i.giphy.com',
  'media.tenor.com',
  'c.tenor.com',
  'emoji.gg',
  'cdn.emoji.gg',
  'cdn3.emoji.gg',
]);

/**
 * Hosts the catalogue serves artwork from.
 *
 * Only this server ever fetches these, and only by rebuilding the URL from a
 * fixed template — nothing in a request ever names a host. The set is here as
 * a second check on what the template can possibly resolve to.
 */
export const ALLOWED_ART_HOSTS = new Set(['cdn-images.dzcdn.net', 'e-cdns-images.dzcdn.net']);

/** True when a URL is an https link to one of the allowed media hosts. */
export function isAllowedMediaUrl(value: string): boolean {
  try {
    const url = new URL(value);
    return url.protocol === 'https:' && ALLOWED_MEDIA_HOSTS.has(url.hostname);
  } catch {
    return false;
  }
}

/**
 * Avatars are either uploaded here — a same-origin `/api/avatar/<file>` path —
 * or a URL from the allowlisted providers. Anything else is refused, so nobody
 * can point an avatar at an arbitrary host and log every viewer's IP.
 */
export function isAllowedAvatarUrl(value: string): boolean {
  if (/^\/api\/avatar\/[A-Za-z0-9_-]{1,80}\.(png|jpg|jpeg|gif|webp)$/.test(value)) return true;
  return isAllowedMediaUrl(value);
}

/** Audio extensions we index. Everything here is supported by music-metadata. */
export const AUDIO_EXTENSIONS = new Set([
  'mp3',
  'flac',
  'm4a',
  'm4b',
  'mp4',
  'aac',
  'opus',
  'ogg',
  'oga',
  'wav',
  'wave',
  'aiff',
  'aif',
  'aifc',
  'wma',
  'wv',
  'ape',
  'mpc',
  'dsf',
  'dff',
  'alac',
  'spx',
]);

/** Content types used for streaming and downloads. */
export const MIME_TYPES: Record<string, string> = {
  mp3: 'audio/mpeg',
  flac: 'audio/flac',
  m4a: 'audio/mp4',
  m4b: 'audio/mp4',
  mp4: 'audio/mp4',
  alac: 'audio/mp4',
  aac: 'audio/aac',
  opus: 'audio/ogg',
  ogg: 'audio/ogg',
  oga: 'audio/ogg',
  spx: 'audio/ogg',
  wav: 'audio/wav',
  wave: 'audio/wav',
  aiff: 'audio/aiff',
  aif: 'audio/aiff',
  aifc: 'audio/aiff',
  wma: 'audio/x-ms-wma',
  wv: 'audio/x-wavpack',
  ape: 'audio/x-monkeys-audio',
  mpc: 'audio/x-musepack',
  dsf: 'audio/x-dsf',
  dff: 'audio/x-dff',
};

/** Formats that are lossless (used for the "HI-RES / LOSSLESS" badges). */
export const LOSSLESS_EXTENSIONS = new Set([
  'flac',
  'wav',
  'wave',
  'aiff',
  'aif',
  'aifc',
  'alac',
  'wv',
  'ape',
  'dsf',
  'dff',
]);

/** Image filenames treated as album art, in priority order. */
export const COVER_FILENAMES = [
  'cover',
  'folder',
  'front',
  'albumart',
  'album',
  'artwork',
  'thumb',
  'scan',
];

export const COVER_EXTENSIONS = ['jpg', 'jpeg', 'png', 'webp', 'gif', 'bmp'];
