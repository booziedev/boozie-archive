import fs from 'node:fs';

import { config } from '../config.js';
import { library } from './library.js';

/**
 * Rescans the library shortly after anything in MUSIC_ROOT changes: a new
 * album copied in, retagged files, an .lrc dropped beside a track, a cover
 * swapped. Before this, changes only showed up at boot or on the six-hourly
 * timer, which kept that timer as a safety net.
 *
 * The scan it starts is the normal incremental one (unchanged files are
 * reused by path, size and mtime), so a burst of changes costs one cheap
 * pass rather than a full re-parse. Events are debounced: copying an album
 * fires hundreds, and scanning a half-written file would only mean reading
 * it again a moment later. The scan waits for a quiet spell, but never
 * longer than MAX_WAIT_MS once something has changed, so a long copy still
 * shows its first albums while the rest arrive.
 *
 * Uses the OS's own change notifications (inotify on the Pi) through
 * `fs.watch({ recursive: true })`, supported on Linux since Node 19.1. If
 * the watch can't be set up (for example the inotify watch limit), it logs
 * why and the periodic rescan carries on as before.
 */

const QUIET_MS = 15_000;
const MAX_WAIT_MS = 120_000;
/*
 * One more pass this long after a change-triggered scan. A big copy can still
 * be finishing files the first pass saw half-written, and older Node releases
 * have missed events inside folders created after the watch began; this
 * catches both without waiting for the six-hourly timer.
 */
const SETTLE_MS = 3 * 60_000;

/** Names that never matter to the library, but change constantly. */
function ignored(name: string): boolean {
  const base = name.slice(name.lastIndexOf('/') + 1).toLowerCase();
  return (
    base.startsWith('.') ||
    base.endsWith('~') ||
    base.endsWith('.part') ||
    base.endsWith('.tmp') ||
    base.endsWith('.crdownload') ||
    name.toLowerCase().includes('@eadir')
  );
}

type Logger = { info: (m: string) => void; warn: (m: string) => void };

export function startLibraryWatcher(logger: Logger): () => void {
  let watcher: fs.FSWatcher | null = null;
  let quietTimer: NodeJS.Timeout | null = null;
  let firstChangeAt = 0;
  let pendingWhileScanning = false;
  let stopped = false;
  let settleTimer: NodeJS.Timeout | null = null;

  const scan = () => {
    quietTimer = null;
    firstChangeAt = 0;
    if (library.progress.scanning) {
      // A scan already running may have walked past the change; go again after it.
      pendingWhileScanning = true;
      return;
    }
    logger.info('Music folder changed — rescanning');
    library
      .rescan(logger)
      .catch((error: Error) => logger.warn(`Rescan after a change failed: ${error.message}`))
      .finally(() => {
        if (stopped) return;
        if (pendingWhileScanning) {
          pendingWhileScanning = false;
          schedule();
          return;
        }
        if (settleTimer) clearTimeout(settleTimer);
        settleTimer = setTimeout(() => {
          settleTimer = null;
          if (!quietTimer && !library.progress.scanning) {
            library.rescan(logger).catch(() => undefined);
          }
        }, SETTLE_MS);
        settleTimer.unref();
      });
  };

  const schedule = () => {
    const now = Date.now();
    if (firstChangeAt === 0) firstChangeAt = now;
    if (quietTimer) clearTimeout(quietTimer);
    const wait = Math.max(0, Math.min(QUIET_MS, firstChangeAt + MAX_WAIT_MS - now));
    quietTimer = setTimeout(scan, wait);
    quietTimer.unref();
  };

  try {
    watcher = fs.watch(config.musicRoot, { recursive: true, persistent: false }, (_event, filename) => {
      const name = filename ? filename.toString() : '';
      if (name && ignored(name)) return;
      schedule();
    });
    watcher.on('error', (error) => {
      logger.warn(`Stopped watching the music folder (${error.message}); the periodic rescan still runs.`);
      watcher?.close();
      watcher = null;
    });
    logger.info('Watching the music folder for changes');
  } catch (error) {
    const reason = (error as NodeJS.ErrnoException).code === 'ENOSPC'
      ? 'the system limit on watched folders was reached (raise fs.inotify.max_user_watches)'
      : (error as Error).message;
    logger.warn(`Can't watch the music folder: ${reason}. The periodic rescan still runs.`);
  }

  return () => {
    stopped = true;
    if (quietTimer) clearTimeout(quietTimer);
    if (settleTimer) clearTimeout(settleTimer);
    watcher?.close();
  };
}
