import fs from 'node:fs';
import fsp from 'node:fs/promises';
import path from 'node:path';
import type { FastifyInstance, FastifyPluginAsync, FastifyReply } from 'fastify';

import type { Track } from '../types.js';

import { MIME_TYPES, config } from '../config.js';
import {
  archiveName,
  beginArchive,
  createArchive,
  endArchive,
  planEntries,
} from '../lib/archive.js';
import { library } from '../lib/library.js';
import { holdFor } from '../lib/moderation.js';
import { fetchOnline, isLocalTrack, saveSidecar } from '../lib/lyrics.js';
import { listEntries, getPlaylist } from '../lib/playlists.js';
import { normalizeSize, resolveCover } from '../lib/covers.js';
import { contentDisposition, safeJoin } from '../lib/paths.js';

interface ByteRange {
  start: number;
  end: number;
}

/**
 * Parses a single-range `Range: bytes=...` header.
 * Returns `null` when the header is absent/unparseable (serve the whole file)
 * and `'unsatisfiable'` when it points outside the file (respond 416).
 */
export function parseRange(header: string | undefined, size: number): ByteRange | null | 'unsatisfiable' {
  if (!header) return null;
  const match = /^bytes=(\d*)-(\d*)$/.exec(header.trim());
  if (!match) return null;

  const [, rawStart, rawEnd] = match;
  const hasStart = rawStart !== '';
  const hasEnd = rawEnd !== '';
  if (!hasStart && !hasEnd) return null;

  let start: number;
  let end: number;

  if (!hasStart) {
    // Suffix range: "bytes=-500" means the last 500 bytes.
    const suffix = Number.parseInt(rawEnd!, 10);
    if (!Number.isFinite(suffix) || suffix <= 0) return 'unsatisfiable';
    start = Math.max(0, size - suffix);
    end = size - 1;
  } else {
    start = Number.parseInt(rawStart!, 10);
    end = hasEnd ? Number.parseInt(rawEnd!, 10) : size - 1;
    if (!Number.isFinite(start) || !Number.isFinite(end)) return null;
    if (end > size - 1) end = size - 1;
  }

  if (start > end || start >= size || start < 0) return 'unsatisfiable';
  return { start, end };
}

function mimeFor(ext: string): string {
  return MIME_TYPES[ext] ?? 'application/octet-stream';
}

/** Filename offered to the browser when downloading a track. */
function downloadName(track: { title: string; artist: string; trackNo: number | null; ext: string }): string {
  const prefix = track.trackNo ? `${String(track.trackNo).padStart(2, '0')} - ` : '';
  const base = `${prefix}${track.artist} - ${track.title}`
    .replace(/[/\\?%*:|"<>]/g, '-')
    .replace(/\s+/g, ' ')
    .trim();
  return `${base}.${track.ext}`;
}

/**
 * Streams a file with full HTTP range support.
 *
 * This is what makes seeking work: Safari (especially the iOS PWA) issues a
 * `bytes=0-1` probe, then jumps around with further range requests, and refuses
 * to seek at all unless the server answers 206 with a correct Content-Range.
 */
async function sendFile(
  reply: FastifyReply,
  abs: string,
  options: { contentType: string; disposition: string; rangeHeader?: string; cacheControl: string },
) {
  let stat: fs.Stats;
  try {
    stat = await fsp.stat(abs);
  } catch {
    return reply.code(404).send({ error: 'File not found on disk' });
  }
  if (!stat.isFile()) return reply.code(404).send({ error: 'Not a file' });

  const size = stat.size;
  const etag = `"${stat.size.toString(16)}-${Math.round(stat.mtimeMs).toString(16)}"`;

  reply
    .header('Accept-Ranges', 'bytes')
    .header('Content-Type', options.contentType)
    .header('Content-Disposition', options.disposition)
    .header('Cache-Control', options.cacheControl)
    .header('Last-Modified', stat.mtime.toUTCString())
    .header('ETag', etag);

  const range = parseRange(options.rangeHeader, size);

  if (range === 'unsatisfiable') {
    return reply.code(416).header('Content-Range', `bytes */${size}`).send();
  }

  if (range) {
    const length = range.end - range.start + 1;
    return reply
      .code(206)
      .header('Content-Range', `bytes ${range.start}-${range.end}/${size}`)
      .header('Content-Length', length)
      .send(fs.createReadStream(abs, { start: range.start, end: range.end }));
  }

  return reply.code(200).header('Content-Length', size).send(fs.createReadStream(abs));
}

/**
 * Streams a set of tracks as one archive.
 *
 * The per-account guard is released on every path a request can end — finished,
 * aborted, errored — because a lock that outlives its download would leave
 * somebody unable to download anything until the server restarted.
 */
async function sendArchive(
  request: { user?: { id: string } | null; raw: NodeJS.EventEmitter },
  reply: FastifyReply,
  tracks: Track[],
  label: string,
  numbered: boolean,
) {
  const userId = request.user?.id ?? 'anonymous';
  if (!beginArchive(userId)) {
    return reply.code(429).send({
      error: 'One download at a time — let the current one finish first.',
      code: 'download_in_progress',
    });
  }

  const { entries, skipped } = planEntries(tracks, { numbered });
  if (entries.length === 0) {
    endArchive(userId);
    return reply.code(404).send({ error: 'None of those files are on disk any more' });
  }

  const stream = createArchive(entries);
  const release = () => endArchive(userId);
  stream.on('end', release);
  stream.on('error', release);
  request.raw.on('close', release);

  return reply
    .header('Content-Type', 'application/zip')
    .header('Content-Disposition', contentDisposition(archiveName(label), 'attachment'))
    .header('Cache-Control', 'no-store')
    .header('X-Content-Type-Options', 'nosniff')
    .header('X-Archive-Tracks', String(entries.length))
    .header('X-Archive-Skipped', String(skipped))
    .send(stream);
}

/** Audio streaming, downloads and cover art. */

/**
 * Parses an .lrc file into timed lines.
 *
 * The format puts one or more `[mm:ss.xx]` stamps in front of each line, and
 * a header block of `[ti:]`/`[ar:]` tags that carry no timing. Anything that
 * doesn't parse is still returned as plain text, so a malformed file degrades
 * to readable lyrics rather than to nothing.
 */
export function parseLrc(text: string): { lines: { at: number; text: string }[]; plain: string } {
  const lines: { at: number; text: string }[] = [];
  const plain: string[] = [];

  for (const raw of text.split(/\r?\n/)) {
    const stamps = [...raw.matchAll(/\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]/g)];
    const body = raw.replace(/\[[^\]]*\]/g, '').trim();
    if (!body) continue;
    plain.push(body);
    for (const stamp of stamps) {
      const minutes = Number.parseInt(stamp[1]!, 10);
      const seconds = Number.parseInt(stamp[2]!, 10);
      // A two-digit fraction is centiseconds, three is milliseconds.
      const fraction = stamp[3] ? Number.parseInt(stamp[3].padEnd(3, '0'), 10) / 1000 : 0;
      lines.push({ at: minutes * 60 + seconds + fraction, text: body });
    }
  }

  lines.sort((a, b) => a.at - b.at);
  return { lines, plain: plain.join('\n') };
}

/**
 * Refuses audio while an admin is holding this account, or null to carry on.
 *
 * A hold has to be enforced here and not only in the player, or it is merely a
 * polite request: a tab left open on a stale build, or a client someone has
 * poked at, would keep pulling audio regardless. Refusing the bytes is what
 * makes it actually stop.
 *
 * Signed-out listeners are not held — there is no account to hold — which is
 * reachable here because streaming follows the library's rules rather than
 * needing one (see ACCOUNT_ONLY_PREFIXES in index.ts).
 *
 * The shape matters as much as the status: the player reads `code` to say the
 * hold is why, rather than reporting a missing file.
 */
async function holdRefusal(
  request: { user?: { id: string } | null },
): Promise<{ error: string; code: 'playback_held'; until: string } | null> {
  const userId = request.user?.id;
  if (!userId) return null;

  const held = await holdFor(userId);
  if (!held) return null;

  return {
    error: held.reason || 'An admin has paused your playback.',
    code: 'playback_held',
    until: held.until,
  };
}

export const mediaRoutes: FastifyPluginAsync = async (app: FastifyInstance) => {
  /** Inline playback — the URL the <audio> element points at. */
  app.get('/stream/:id', async (request, reply) => {
    const { id } = request.params as { id: string };

    const refusal = await holdRefusal(request);
    if (refusal) return reply.code(403).send(refusal);

    const track = library.getTrack(id);
    if (!track) return reply.code(404).send({ error: 'Track not found' });

    const abs = safeJoin(config.musicRoot, track.path);
    if (!abs) return reply.code(400).send({ error: 'Invalid track path' });

    return sendFile(reply, abs, {
      contentType: mimeFor(track.ext),
      disposition: contentDisposition(path.basename(track.path), 'inline'),
      rangeHeader: request.headers.range,
      cacheControl: 'public, max-age=86400',
    });
  });

  /** Same bytes, but forced as a download with a human-readable filename. */
  app.get('/download/:id', async (request, reply) => {
    const { id } = request.params as { id: string };
    const track = library.getTrack(id);
    if (!track) return reply.code(404).send({ error: 'Track not found' });

    const abs = safeJoin(config.musicRoot, track.path);
    if (!abs) return reply.code(400).send({ error: 'Invalid track path' });

    return sendFile(reply, abs, {
      contentType: 'application/octet-stream',
      disposition: contentDisposition(downloadName(track), 'attachment'),
      rangeHeader: request.headers.range,
      cacheControl: 'public, max-age=3600',
    });
  });

  /**
   * A whole album, as one .zip.
   *
   * Streamed rather than built first: nothing is written to the Pi's card and
   * memory stays flat however big the album is. There is no compression — the
   * files are already compressed — so this goes out at whatever speed the disk
   * and the network allow.
   *
   * No progress bar is possible: the length is unknown until the last entry is
   * written, so no Content-Length goes out and the browser shows an
   * indeterminate download. That is the cost of not staging a temporary file.
   */
  app.get('/download/album/:id', async (request, reply) => {
    const { id } = request.params as { id: string };
    const album = library.getAlbum(id);
    if (!album) return reply.code(404).send({ error: 'Album not found' });

    const tracks = library.tracksOfAlbum(id);
    if (tracks.length === 0) return reply.code(404).send({ error: 'That album has no tracks' });

    return sendArchive(request, reply, tracks, `${album.artistName} - ${album.name}`, false);
  });

  /**
   * A playlist, as one .zip, in playlist order.
   *
   * Anyone who can open the playlist can download it — which is what makes the
   * viewer role worth having rather than a label. `getPlaylist` throws the same
   * 404 a missing playlist would for anyone who cannot.
   */
  app.get('/download/playlist/:id', async (request, reply) => {
    const { id } = request.params as { id: string };
    const playlist = await getPlaylist(request.user!.id, id);
    const entries = await listEntries(request.user!.id, id);

    // Rows whose id no longer resolves are simply not in the archive; the
    // response header says how many were left out.
    const tracks = entries
      .map((entry) => entry.track)
      .filter((track): track is NonNullable<typeof track> => Boolean(track));
    if (tracks.length === 0) {
      return reply.code(404).send({ error: 'Nothing in that playlist can be downloaded' });
    }

    return sendArchive(request, reply, tracks, playlist.name, true);
  });

  /**
   * Cover art for an album, artist or track id.
   * `?size=` is snapped to a configured thumbnail size so the cache stays small.
   */
  app.get('/cover/:id', async (request, reply) => {
    const { id: rawId } = request.params as { id: string };
    const { size: rawSize } = request.query as { size?: string };

    // A track id with no artwork of its own resolves to whatever the scanner chose for it.
    let id = rawId;
    if (!library.coverSource(id)) {
      const track = library.getTrack(id);
      if (track?.coverId) id = track.coverId;
    }

    const size = normalizeSize(rawSize ? Number.parseInt(rawSize, 10) : undefined);
    const cover = await resolveCover(id, size);
    if (!cover) return reply.code(404).send({ error: 'No cover art available' });

    return sendFile(reply, cover.file, {
      contentType: cover.contentType,
      disposition: contentDisposition(`${id}.jpg`, 'inline'),
      rangeHeader: undefined,
      cacheControl: 'public, max-age=604800',
    });
  });

  /**
   * Looks beside the audio for an .lrc of the same name (any case), for one
   * added after the last scan. One directory read per lookup, and only for
   * tracks that don't already have one on record.
   */
  async function findSidecarLrc(track: Track): Promise<string | null> {
    const slash = track.path.lastIndexOf('/');
    const relDir = slash === -1 ? '' : track.path.slice(0, slash);
    const fileName = slash === -1 ? track.path : track.path.slice(slash + 1);
    const dot = fileName.lastIndexOf('.');
    const wanted = `${(dot === -1 ? fileName : fileName.slice(0, dot)).toLowerCase()}.lrc`;
    const dir = safeJoin(config.musicRoot, relDir || '.');
    if (!dir) return null;
    try {
      const names = await fsp.readdir(dir);
      const match = names.find((name) => name.toLowerCase() === wanted);
      return match ? (relDir ? `${relDir}/${match}` : match) : null;
    } catch {
      return null;
    }
  }

  /**
   * Lyrics for a track: an .lrc sitting beside the audio if there is one, then
   * whatever the tags carry, then the online database.
   *
   * The sidecar wins because it is the one a person put there deliberately.
   * Both it and a fetched result can be time-synced; tags essentially never
   * are, which is why the online lookup runs even when the file has a lyrics
   * tag that turned out to be a plain block.
   */
  app.get('/lyrics/:id', async (request, reply) => {
    const { id } = request.params as { id: string };
    const track = library.getTrack(id);
    if (!track) return reply.code(404).send({ error: 'Track not found' });

    // An .lrc added since the last scan is picked up straight away, as Navidrome does.
    if (!track.lyricsFile) {
      const found = await findSidecarLrc(track);
      if (found) track.lyricsFile = found;
    }

    if (track.lyricsFile) {
      const abs = safeJoin(config.musicRoot, track.lyricsFile);
      if (abs) {
        try {
          const text = await fsp.readFile(abs, 'utf8');
          const { lines, plain } = parseLrc(text);
          return { source: 'lrc', synced: lines, text: plain || text.slice(0, 20_000) };
        } catch {
          // Deleted since the scan — fall through to the embedded tags.
        }
      }
    }

    if (track.lyrics) return { source: 'tags', synced: [], text: track.lyrics };

    // Radio streams and scrobbled plays have no file behind them, so there is
    // nothing to look up against and nowhere to save a result.
    if (isLocalTrack(id)) {
      const online = await fetchOnline(track);
      if (online) {
        if (online.instrumental) {
          return { source: 'lrclib', synced: [], text: '', instrumental: true };
        }
        const parsed = online.synced ? parseLrc(online.synced) : null;
        if (online.synced) await saveSidecar(track, online.synced);
        return {
          source: 'lrclib',
          synced: parsed?.lines ?? [],
          text: online.plain || parsed?.plain || '',
          instrumental: false,
        };
      }
    }

    return reply.code(404).send({ error: 'No lyrics for this track' });
  });

  /**
   * A digital booklet from the album folder, addressed by its position in the
   * album's list rather than by path — a client never names a file on disk.
   */
  app.get('/booklet/:albumId/:index', async (request, reply) => {
    const { albumId, index } = request.params as { albumId: string; index: string };
    const album = library.getAlbum(albumId);
    const booklets = album?.booklets ?? [];
    const position = Number.parseInt(index, 10);
    const relative = Number.isFinite(position) ? booklets[position] : undefined;
    if (!relative) return reply.code(404).send({ error: 'No such booklet' });

    const abs = safeJoin(config.musicRoot, relative);
    if (!abs) return reply.code(400).send({ error: 'Invalid booklet path' });

    return sendFile(reply, abs, {
      contentType: 'application/pdf',
      disposition: contentDisposition(path.basename(relative), 'inline'),
      rangeHeader: request.headers.range,
      cacheControl: 'public, max-age=86400',
    });
  });
};
