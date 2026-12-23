import { useSyncExternalStore } from 'react';

/**
 * The visualizer's audio tap and its chosen mode.
 *
 * Why this is allowed when Web Audio otherwise isn't: routing the player
 * through `createMediaElementSource` silenced iPhones for good, because once an
 * element is connected its sound only comes out through the AudioContext, and
 * iOS suspends that context in ways a page can't recover from. So the tap
 * exists only on computers (never iOS/iPadOS, never a phone browser), is only
 * made from inside a click on a visualizer button (a context made in a gesture
 * starts running), and is resumed whenever either deck starts playing. Until
 * someone opens the visualizer, nothing here touches the audio at all.
 *
 * The connection is permanent for the page's life (the Web Audio API has no
 * way to undo it), which is why the gating above is strict.
 */

export const VIZ_MODES = [
  { id: 'scope', label: 'Oscilloscope' },
  { id: 'spectrum', label: 'Spectrum' },
  { id: 'xy', label: 'Stereo scope' },
  { id: 'waterfall', label: 'Spectrogram' },
  { id: 'radial', label: 'Radial' },
  { id: 'meters', label: 'Levels' },
] as const;

export type VizMode = (typeof VIZ_MODES)[number]['id'];

const MODE_KEY = 'boozie.visualizer.mode';

function readMode(): VizMode {
  try {
    const saved = localStorage.getItem(MODE_KEY);
    if (VIZ_MODES.some((m) => m.id === saved)) return saved as VizMode;
  } catch {
    // Storage can be off; the default is fine.
  }
  return 'scope';
}

let mode: VizMode = typeof window === 'undefined' ? 'scope' : readMode();
const listeners = new Set<() => void>();

export function setVizMode(next: VizMode): void {
  mode = next;
  try {
    localStorage.setItem(MODE_KEY, next);
  } catch {
    // Not remembered, but still switched.
  }
  listeners.forEach((listener) => listener());
}

export function useVizMode(): VizMode {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    () => mode,
    () => mode,
  );
}

/** The mode `step` places from `current` (swiping: +1 next, -1 previous), wrapping at either end. */
export function stepVizMode(current: VizMode, step: number): VizMode {
  const index = VIZ_MODES.findIndex((m) => m.id === current);
  const count = VIZ_MODES.length;
  return VIZ_MODES[(((index + step) % count) + count) % count]!.id;
}

export function vizLabel(id: VizMode): string {
  return VIZ_MODES.find((m) => m.id === id)?.label ?? '';
}

/** Computers only: never iPhone/iPad (including iPadOS posing as a Mac) or a phone browser. */
export function visualizerSupported(): boolean {
  if (typeof window === 'undefined' || typeof window.AudioContext !== 'function') return false;
  const ua = navigator.userAgent;
  const ios = /iPad|iPhone|iPod/.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1);
  const phone = /Android|Mobi/i.test(ua);
  return !ios && !phone;
}

export interface Tap {
  context: AudioContext;
  /** Mono mix, for the spectrum-based modes. */
  mono: AnalyserNode;
  left: AnalyserNode;
  right: AnalyserNode;
}

let tap: Tap | null = null;
/** Where both decks feed in; on to the speakers and the analysers. */
let input: GainNode | null = null;
const connected = new WeakSet<HTMLAudioElement>();

export function getTap(): Tap | null {
  return tap;
}

/**
 * Connects the decks to the analysers. Call it synchronously from a click
 * handler. Returns null where the visualizer isn't offered, or if the browser
 * refuses; playback is untouched in both cases.
 */
export function ensureTap(decks: HTMLAudioElement[]): Tap | null {
  if (!visualizerSupported()) return null;
  try {
    if (!tap) {
      const context = new AudioContext({ latencyHint: 'playback' });
      // Upmixes a mono file to two channels, so both meters and the stereo scope move.
      input = context.createGain();
      input.channelCount = 2;
      input.channelCountMode = 'explicit';
      input.channelInterpretation = 'speakers';
      input.connect(context.destination);

      const analyser = (channels: number) => {
        const node = context.createAnalyser();
        node.fftSize = 8192;
        node.smoothingTimeConstant = 0.55;
        node.minDecibels = -100;
        node.maxDecibels = -10;
        node.channelCount = channels;
        node.channelCountMode = 'explicit';
        return node;
      };
      const mono = analyser(1);
      input.connect(mono);
      const splitter = context.createChannelSplitter(2);
      input.connect(splitter);
      const left = analyser(1);
      const right = analyser(1);
      splitter.connect(left, 0);
      splitter.connect(right, 1);

      tap = { context, mono, left, right };

      // A suspended context means silence for a connected element, so it is
      // woken whenever anything should be audible.
      context.addEventListener('statechange', () => {
        if (context.state !== 'running' && decks.some((deck) => !deck.paused)) void context.resume();
      });
    }
    if (!input) return tap;
    for (const deck of decks) {
      if (connected.has(deck)) continue;
      tap.context.createMediaElementSource(deck).connect(input);
      connected.add(deck);
      deck.addEventListener('play', () => {
        if (tap && tap.context.state !== 'running') void tap.context.resume();
      });
    }
    if (tap.context.state !== 'running') void tap.context.resume();
    return tap;
  } catch {
    return tap;
  }
}
