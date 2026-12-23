import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { MouseEvent, PointerEvent } from 'react';
import { Loader2, MicVocal } from 'lucide-react';

import { ApiError } from '../lib/api';
import { useNotesOn } from '../lib/lyricSettings';
import { useLyricNotes } from '../hooks/useLinerNotes';
import { useLyrics } from '../hooks/useLibrary';
import { usePlayer } from '../context/PlayerContext';
import type { LyricLine, LyricNote, Track } from '../lib/types';

/**
 * Lyrics for the playing track, scrolling along with it when they are timed.
 *
 * Shares the `['lyrics', id]` query with the track-details dialog, so opening
 * one after the other is a single request. A 404 is the server saying this
 * track has no words anywhere, which is an answer rather than an error — hence
 * a plain message instead of a failure state.
 *
 * With the book button on, notes from Genius open under the lines they are
 * about (hooks/useLinerNotes.ts). Holding or scrolling the words then keeps
 * them, and the open note, where they are until "Back to song" is pressed.
 */

/** A finger down this long is reading, not tapping a line to jump there. */
const HOLD_MS = 400;

const FADE =
  'linear-gradient(to bottom, transparent, black 12%, black calc(88% - var(--clear) / 2), transparent calc(100% - var(--clear)))';

/** The words kept still for somebody reading a note. */
interface Held {
  trackId: string;
  /** `anchorAt` of the note that was open, if there was one. */
  noteAt: number | null;
  /**
   * False while a finger is merely down: that already holds everything, or the
   * note could close in the moment before a touch turns out to be a hold. It
   * ends with the touch. True once held or scrolled, which only the button ends.
   */
  kept: boolean;
}

/** Where the playhead is, polled off the audio element rather than React. */
function usePosition(active: boolean): number {
  const { getPosition } = usePlayer();
  const [seconds, setSeconds] = useState(0);

  useEffect(() => {
    if (!active) return;

    let frame = 0;
    let last = -1;
    const tick = () => {
      const now = getPosition();
      // Only re-render when the answer changed by enough to move a line. The
      // element's position updates continuously; the lyrics do not.
      if (Math.abs(now - last) > 0.08) {
        last = now;
        setSeconds(now);
      }
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [active, getPosition]);

  return seconds;
}

/** Index of the last line whose timestamp has passed, or -1 before the first. */
function activeIndex(lines: { at: number }[], seconds: number): number {
  let low = 0;
  let high = lines.length - 1;
  let found = -1;
  while (low <= high) {
    const mid = (low + high) >> 1;
    if ((lines[mid]?.at ?? 0) <= seconds) {
      found = mid;
      low = mid + 1;
    } else {
      high = mid - 1;
    }
  }
  return found;
}

export function LyricsView({ track, active }: { track: Track; active: boolean }) {
  // Re-checked while the words are on screen, so an .lrc added to the
  // folder mid-song swaps the static text for synced lines without a reload.
  const query = useLyrics(track.id, active, active ? 20_000 : false);

  const { seek } = usePlayer();
  const seconds = usePosition(active && (query.data?.synced.length ?? 0) > 0);
  const lyrics = query.data;
  const synced = lyrics?.synced ?? [];
  const index = synced.length > 0 ? activeIndex(synced, seconds) : -1;

  const notesOn = useNotesOn();
  const allNotes = useLyricNotes(track, lyrics, active);
  const notes = notesOn ? allNotes : [];
  // A passage's note is up from its first line until the line after its last.
  const now = synced[index]?.at;
  const current =
    now === undefined
      ? undefined
      : notes.find((note) => now >= note.startAt && (note.endAt === null || now < note.endAt));

  // Only with notes on screen: without them the words simply follow the song.
  const [held, setHeld] = useState<Held | null>(null);
  const hasNotes = notes.length > 0;
  const still = hasNotes && held?.trackId === track.id ? held : null;
  const following = still === null;
  const open = still ? notes.find((note) => note.anchorAt === still.noteAt) : current;

  // Switching the book off lets go, so switching it on again starts afresh.
  useEffect(() => {
    if (!hasNotes) setHeld(null);
  }, [hasNotes]);

  const currentAt = current?.anchorAt ?? null;
  const hold = (kept: boolean) => {
    if (!hasNotes) return;
    setHeld((was) =>
      was?.trackId === track.id
        ? { ...was, kept: was.kept || kept }
        : { trackId: track.id, noteAt: currentAt, kept },
    );
  };

  /** Ends the watch on the finger that is down, if one is. */
  const endPress = useRef<(() => void) | null>(null);
  useEffect(() => () => endPress.current?.(), []);
  /** The click that follows a long press must not also jump the song. */
  const ignoreClickUntil = useRef(0);

  const onPointerDown = (event: PointerEvent) => {
    if (!hasNotes || event.button !== 0) return;
    endPress.current?.();
    hold(false);

    let long = false;
    const timer = window.setTimeout(() => {
      long = true;
      hold(true);
    }, HOLD_MS);
    const end = () => {
      window.clearTimeout(timer);
      window.removeEventListener('pointerup', up);
      window.removeEventListener('pointercancel', cancel);
      endPress.current = null;
      setHeld((was) => (was?.kept ? was : null));
    };
    const up = () => {
      if (long) ignoreClickUntil.current = performance.now() + 400;
      end();
    };
    // The browser takes a touch over the moment it turns into a scroll.
    const cancel = () => {
      hold(true);
      end();
    };
    window.addEventListener('pointerup', up);
    window.addEventListener('pointercancel', cancel);
    endPress.current = end;
  };

  const onClickCapture = (event: MouseEvent) => {
    if (performance.now() >= ignoreClickUntil.current) return;
    event.preventDefault();
    event.stopPropagation();
  };

  const scroller = useRef<HTMLDivElement>(null);
  const activeLine = useRef<HTMLButtonElement>(null);

  /**
   * Puts the current line in the middle of the panel.
   *
   * `scrollTop` directly rather than `scrollIntoView`, which would also scroll
   * the page sitting behind the overlay.
   */
  const centre = useCallback((behavior: ScrollBehavior) => {
    const box = scroller.current;
    const line = activeLine.current;
    if (!box || !line) return;
    box.scrollTo({
      top: line.offsetTop - box.clientHeight / 2 + line.clientHeight / 2,
      behavior,
    });
  }, []);

  /**
   * Holds the words still when a note above the current line closes.
   *
   * Everything under the box jumps up by its height at once, and the smooth
   * scroll below would then set off from the wrong place. Taking the same
   * height off `scrollTop` first cancels the jump exactly. Browsers with scroll
   * anchoring would do this as well, and Safari would not, so it is switched
   * off on the panel and done here for all of them.
   *
   * No dependencies on purpose: a box can also close because the book was
   * pressed, and a height left lying around would be applied to the next line.
   */
  const closed = useRef<{ anchorAt: number; height: number } | null>(null);
  const onNoteClosed = useCallback((anchorAt: number, height: number) => {
    closed.current = { anchorAt, height };
  }, []);
  useLayoutEffect(() => {
    const gone = closed.current;
    closed.current = null;
    const box = scroller.current;
    if (!gone || !box || now === undefined || gone.anchorAt >= now) return;

    const before = box.scrollTop;
    box.scrollTop = before - gone.height;
    // Early in a song there isn't that much scrolled away to give back. What's
    // left over is slid instead, so the words still never jump.
    const short = gone.height - (before - box.scrollTop);
    if (short > 1) {
      box.firstElementChild?.animate(
        [{ transform: `translateY(${short}px)` }, { transform: 'none' }],
        { duration: 400, easing: 'ease-out' },
      );
    }
  });

  // Layout effect rather than effect: the line is measured and scrolled in the
  // same frame it lights up, so seeking lands on the right line instead of
  // visibly crawling towards it.
  useLayoutEffect(() => {
    if (following) centre('smooth');
  }, [index, centre, following]);

  /**
   * Re-centre whenever the panel changes size.
   *
   * A scroll offset is only correct for the height it was worked out against.
   * Turn a phone on its side mid-song and every line reflows, so the offset
   * that had the current line in the middle now points somewhere else entirely
   * — and nothing corrects it until the next line fires, which on a slow verse
   * is a long time to stare at the wrong words. Instantly, not smoothly: a
   * rotation should not come with an animation chasing it.
   *
   * `synced.length` is in the deps because the panel does not exist during the
   * first render — the query is still in flight and this component returns a
   * spinner — so an effect that only ran on mount would find a null ref and
   * never look again.
   *
   * While the words are held, it is the note being read that goes back to the
   * middle, and only for a new width. A phone's toolbars change the height in
   * the middle of a scroll, which must not pull the words out from under it.
   */
  const stillRef = useRef(false);
  stillRef.current = !following;
  useLayoutEffect(() => {
    const box = scroller.current;
    if (!box) return;

    let frame = 0;
    let width = box.clientWidth;
    const recentre = () => {
      if (!stillRef.current) return centre('auto');
      const note = box.querySelector<HTMLElement>('[data-note]');
      if (note) box.scrollTop = note.offsetTop - box.clientHeight / 2 + note.clientHeight / 2;
    };
    const observer = new ResizeObserver(() => {
      const turned = box.clientWidth !== width;
      width = box.clientWidth;
      if (stillRef.current && !turned) return;
      recentre();
      // And again once the browser has finished re-wrapping. Fifty balanced
      // paragraphs do not all settle in the frame the observer fires in, and
      // measuring half-way through leaves the line short of centre by however
      // much the text above it grew — which is worst on a narrow screen, where
      // every line becomes two or three.
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(recentre);
    });
    observer.observe(box);

    return () => {
      cancelAnimationFrame(frame);
      observer.disconnect();
    };
  }, [centre, synced.length]);

  if (query.isLoading) {
    return (
      <div className="flex flex-1 items-center justify-center text-zinc-500">
        <Loader2 size={20} className="animate-spin" />
      </div>
    );
  }

  const missing =
    query.isError && query.error instanceof ApiError && query.error.status === 404;

  if (missing || (!lyrics && query.isError)) {
    return (
      <Message
        title="No lyrics for this one"
        body="Nothing beside the file, nothing in its tags, and the online database has not got it either."
      />
    );
  }

  if (lyrics?.instrumental) {
    return <Message title="Instrumental" body="This recording has no words." />;
  }

  if (!lyrics) return null;

  if (synced.length === 0) {
    return (
      <div className="scroll-touch min-h-0 flex-1 overflow-y-auto px-6 py-8">
        <p className="mx-auto max-w-xl whitespace-pre-wrap text-center text-base leading-relaxed text-zinc-300">
          {lyrics.text}
        </p>
        <Attribution source={lyrics.source} />
      </div>
    );
  }

  return (
    <div className="relative flex min-h-0 flex-1 flex-col">
      <div
        ref={scroller}
        onPointerDown={onPointerDown}
        onClickCapture={onClickCapture}
        onWheel={() => hold(true)}
        className={`scroll-touch no-scrollbar min-h-0 flex-1 overflow-y-auto px-6 [overflow-anchor:none] ${
          still?.kept
            ? '[--clear:2rem] [@media(orientation:landscape)_and_(max-height:500px)]:[--clear:0px]'
            : '[--clear:0px]'
        }`}
        // Lines fade out at the top and bottom rather than being sliced off by
        // the header and the transport. While "Back to song" is up they fade
        // out just above it, so it never sits on top of the words.
        style={{ maskImage: FADE, WebkitMaskImage: FADE }}
      >
        {/* Half a panel of padding top and bottom, so the first and last lines
            can still sit in the middle rather than pinned to an edge. */}
        <div className="mx-auto max-w-xl space-y-4 py-[40vh] text-center">
          {synced.map((line: LyricLine, i: number) => {
            // Two voices can share a timestamp; a note belongs under the last of them.
            const last = synced[i + 1]?.at !== line.at;
            const note = last ? notes.find((entry) => entry.anchorAt === line.at) : undefined;
            return (
              <div key={`${line.at}-${i}`}>
                {/* Each line is a button: clicking it jumps the song there, as in the app. */}
                <button
                  type="button"
                  ref={i === index ? activeLine : undefined}
                  aria-current={i === index ? 'true' : undefined}
                  onClick={() => {
                    setHeld(null);
                    seek(line.at);
                  }}
                  className={`block w-full cursor-pointer [-webkit-touch-callout:none] rounded-xl px-2 py-0.5 select-none text-balance text-xl font-semibold leading-snug transition-all duration-500 ease-vault sm:text-2xl ${
                    i === index
                      ? 'scale-[1.02] text-white'
                      : i < index
                        ? 'text-zinc-600 hover:text-zinc-300'
                        : 'text-zinc-500 hover:text-zinc-300'
                  }`}
                >
                  {line.text}
                  {note && (
                    <sup
                      className={`ml-1 text-xs leading-[0] ${i === index ? 'text-accent-300' : 'text-accent-400'}`}
                    >
                      {note.n}
                    </sup>
                  )}
                </button>
                {note && note === open && (
                  <NoteBox
                    key={note.anchorAt}
                    note={note}
                    onExpand={() => hold(true)}
                    onClosed={onNoteClosed}
                  />
                )}
              </div>
            );
          })}
          <Attribution source={lyrics.source} />
        </div>
      </div>
      {still?.kept && (
        // The padding is part of the button: small to look at, not to hit. A
        // phone on its side has no height to spare, but it does have a side.
        <button
          type="button"
          onClick={() => setHeld(null)}
          className="group absolute inset-x-0 bottom-0 mx-auto w-fit animate-fade-in px-3 py-2 [@media(orientation:landscape)_and_(max-height:500px)]:mr-3"
        >
          <span className="block rounded-full bg-white/[0.09] px-3 py-1 text-xs font-medium text-zinc-300 transition-colors group-hover:text-white">
            Back to song
          </span>
        </button>
      )}
    </div>
  );
}

/** Taller than this and a note is folded: the song shouldn't disappear behind it. */
const FOLDED = 'line-clamp-3';

/**
 * A note from Genius, open under the lyric it explains.
 *
 * Its text is written by strangers, so it is only ever rendered as text.
 */
function NoteBox({
  note,
  onExpand,
  onClosed,
}: {
  note: LyricNote;
  /** Unfolding a note is reading it, so it shouldn't close halfway through. */
  onExpand: () => void;
  onClosed: (anchorAt: number, height: number) => void;
}) {
  const box = useRef<HTMLDivElement>(null);
  const body = useRef<HTMLParagraphElement>(null);
  const [expanded, setExpanded] = useState(false);
  const [long, setLong] = useState(false);

  // Whether three lines are enough depends on the width, so it is measured,
  // and measured again when a phone is turned round.
  useLayoutEffect(() => {
    const element = body.current;
    if (!element || expanded) return;
    const measure = () => setLong(element.scrollHeight > element.clientHeight + 1);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [expanded]);

  // React runs this before taking the box off the page, which is the last
  // moment its height can still be read.
  useLayoutEffect(() => {
    const element = box.current;
    return () => {
      if (element) onClosed(note.anchorAt, element.offsetHeight);
    };
  }, [note.anchorAt, onClosed]);

  return (
    // Padding, not margin, for the gap above: the height read has to include it.
    <div ref={box} data-note className="mx-auto w-full max-w-[480px] pt-3 text-left">
      <div className="animate-fade-in rounded-2xl bg-white/[0.09] px-4 py-3.5">
        <p
          ref={body}
          className={`whitespace-pre-line break-words text-sm leading-[1.55] text-zinc-100 ${expanded ? '' : FOLDED}`}
        >
          {note.text}
        </p>
        {long && (
          <button
            type="button"
            onClick={() => {
              if (!expanded) onExpand();
              setExpanded(!expanded);
            }}
            aria-expanded={expanded}
            className="mt-1 py-1 text-sm font-medium text-white"
          >
            {expanded ? 'Show less' : 'Show more'}
          </button>
        )}
        <p className="mt-2 text-xs text-zinc-400">
          Note from{' '}
          <a
            href={note.url}
            target="_blank"
            rel="noopener noreferrer"
            className="underline-offset-2 hover:text-zinc-200 hover:underline"
          >
            Genius
          </a>
        </p>
      </div>
    </div>
  );
}

function Message({ title, body }: { title: string; body: string }) {
  return (
    <div className="flex flex-1 flex-col items-center justify-center gap-3 px-8 text-center">
      <MicVocal size={26} className="text-zinc-700" />
      <p className="text-base font-semibold text-zinc-300">{title}</p>
      <p className="max-w-sm text-sm text-zinc-500">{body}</p>
    </div>
  );
}

/** Credit where the words came from — LRCLIB asks for it, and it is fair. */
function Attribution({ source }: { source: 'lrc' | 'tags' | 'lrclib' }) {
  if (source !== 'lrclib') return null;
  return (
    <p className="pt-8 text-[11px] uppercase tracking-[0.2em] text-zinc-700">Lyrics via LRCLIB</p>
  );
}
