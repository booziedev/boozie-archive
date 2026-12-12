import { useEffect, useRef, useState } from 'react';
import type { WheelEvent as ReactWheelEvent } from 'react';
import { AudioWaveform } from 'lucide-react';

import { mediaUrl } from '../lib/api';
import { usePlayer } from '../context/PlayerContext';
import { VIZ_MODES, ensureTap, getTap, setVizMode, stepVizMode, useVizMode, vizLabel } from '../lib/visualizer';
import type { Tap, VizMode } from '../lib/visualizer';
import type { Track } from '../lib/types';

/**
 * The full-screen visualizer, one of the now-playing views. Everything is
 * drawn on one canvas, in the accent colours, with additive "phosphor" glow.
 * It only reads the analysers (lib/visualizer.ts); it never touches playback.
 */

type Rgb = [number, number, number];

interface Palette {
  accent: Rgb;
  light: Rgb;
  glow: Rgb;
}

function readRgb(name: string, fallback: Rgb): Rgb {
  const raw = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  const parts = raw.split(/[\s,]+/).map(Number);
  return parts.length >= 3 && parts.every((n) => Number.isFinite(n)) ? [parts[0]!, parts[1]!, parts[2]!] : fallback;
}

function readPalette(): Palette {
  return {
    accent: readRgb('--accent-500', [124, 92, 255]),
    light: readRgb('--accent-300', [180, 160, 255]),
    glow: readRgb('--glow', [236, 72, 153]),
  };
}

const rgba = ([r, g, b]: Rgb, a: number) => `rgba(${r},${g},${b},${a})`;
const BG: Rgb = [6, 6, 10];

/** Everything a renderer needs for one frame. */
interface Frame {
  g: CanvasRenderingContext2D;
  w: number;
  h: number;
  dpr: number;
  tap: Tap;
  pal: Palette;
  bufs: Buffers;
  state: State;
  cover: HTMLImageElement | null;
  now: number;
}

/** Typed to an ArrayBuffer, as the analyser methods require (TS 5.7+). */
type Samples = Float32Array<ArrayBuffer>;

interface Buffers {
  left: Samples;
  right: Samples;
  freq: Samples;
}

/** What modes keep between frames: falling bars, peak holds, the spectrogram image. */
interface State {
  bars: Float32Array;
  peaks: Float32Array;
  peakAge: Float32Array;
  meters: { peakL: number; peakR: number; holdL: number; holdR: number; holdAt: number; clipAt: number; rmsL: number; rmsR: number };
  waterfall: HTMLCanvasElement | null;
  lut: Uint8ClampedArray | null;
  lutKey: string;
  rotation: number;
}

function newState(): State {
  return {
    bars: new Float32Array(256),
    peaks: new Float32Array(256),
    peakAge: new Float32Array(256),
    meters: { peakL: 0, peakR: 0, holdL: 0, holdR: 0, holdAt: 0, clipAt: -1e9, rmsL: 0, rmsR: 0 },
    waterfall: null,
    lut: null,
    lutKey: '',
    rotation: 0,
  };
}

// ------------------------------------------------------------ shared helpers

/** Clears to the background, or fades the last frame for phosphor trails. */
function fade(f: Frame, alpha: number) {
  const { g, w, h } = f;
  g.globalCompositeOperation = 'source-over';
  g.shadowBlur = 0;
  g.fillStyle = rgba(BG, alpha);
  g.fillRect(0, 0, w, h);
}

/** A glowing line: wide soft halo, then a bright core, added on top. */
function glowStroke(f: Frame, path: Path2D, width: number) {
  const { g, pal, dpr } = f;
  g.globalCompositeOperation = 'lighter';
  g.lineJoin = 'round';
  g.lineCap = 'round';
  g.shadowColor = rgba(pal.accent, 0.9);
  g.shadowBlur = 18 * dpr;
  g.strokeStyle = rgba(pal.accent, 0.55);
  g.lineWidth = width * 3 * dpr;
  g.stroke(path);
  g.shadowBlur = 6 * dpr;
  g.strokeStyle = rgba(pal.light, 0.9);
  g.lineWidth = width * dpr;
  g.stroke(path);
  g.shadowBlur = 0;
  g.strokeStyle = 'rgba(255,255,255,0.55)';
  g.lineWidth = Math.max(1, width * 0.4 * dpr);
  g.stroke(path);
  g.globalCompositeOperation = 'source-over';
}

/** Maps the spectrum onto `count` log-spaced bands, 0..1 each. */
function bands(f: Frame, count: number, out: Float32Array, lo = 25, hi = 20000) {
  const { freq } = f.bufs;
  const nyquist = f.tap.context.sampleRate / 2;
  const top = Math.min(hi, nyquist);
  const binHz = nyquist / freq.length;
  for (let i = 0; i < count; i++) {
    const f0 = lo * Math.pow(top / lo, i / count);
    const f1 = lo * Math.pow(top / lo, (i + 1) / count);
    let a = Math.floor(f0 / binHz);
    let b = Math.max(a + 1, Math.ceil(f1 / binHz));
    a = Math.min(a, freq.length - 1);
    b = Math.min(b, freq.length);
    let max = -Infinity;
    for (let k = a; k < b; k++) if (freq[k]! > max) max = freq[k]!;
    // -90 dB is the floor of "something there", -15 dB is loud.
    out[i] = Math.min(1, Math.max(0, (max + 90) / 75));
  }
}

const db = (v: number) => (v > 1e-9 ? 20 * Math.log10(v) : -120);

// ------------------------------------------------------------ the modes

function drawScope(f: Frame) {
  const { w, h, bufs } = f;
  fade(f, 0.34);
  const { left, right } = bufs;
  const n = left.length;
  const span = Math.min(2048, n >> 1);
  // Trigger on a rising zero crossing, so a steady tone stands still.
  let start = n - span;
  for (let i = n - span - 1; i > n - span * 2 && i > 0; i--) {
    const a = (left[i - 1]! + right[i - 1]!) / 2;
    const b = (left[i]! + right[i]!) / 2;
    if (a < 0 && b >= 0) {
      start = i;
      break;
    }
  }
  const path = new Path2D();
  const mid = h / 2;
  const amp = h * 0.38;
  for (let i = 0; i < span; i++) {
    const v = (left[start + i]! + right[start + i]!) / 2;
    const x = (i / (span - 1)) * w;
    const y = mid - v * amp;
    if (i === 0) path.moveTo(x, y);
    else path.lineTo(x, y);
  }
  glowStroke(f, path, 2);
}

function drawXY(f: Frame) {
  const { w, h, bufs, g, pal, dpr } = f;
  fade(f, 0.22);
  const { left, right } = bufs;
  const n = left.length;
  const count = Math.min(2048, n);
  const cx = w / 2;
  const cy = h / 2;
  const scale = Math.min(w, h) * 0.34;
  // Goniometer: mono goes up the middle, stereo width spreads sideways.
  const path = new Path2D();
  for (let i = n - count; i < n; i++) {
    const l = left[i]!;
    const r = right[i]!;
    const x = cx + (l - r) * scale * 0.7071;
    const y = cy - (l + r) * scale * 0.7071;
    if (i === n - count) path.moveTo(x, y);
    else path.lineTo(x, y);
  }
  // Faint guides: the mono axis and the two channel axes.
  g.strokeStyle = 'rgba(255,255,255,0.05)';
  g.lineWidth = dpr;
  g.beginPath();
  g.moveTo(cx, cy - scale * 1.1);
  g.lineTo(cx, cy + scale * 1.1);
  g.moveTo(cx - scale * 0.8, cy - scale * 0.8);
  g.lineTo(cx + scale * 0.8, cy + scale * 0.8);
  g.moveTo(cx + scale * 0.8, cy - scale * 0.8);
  g.lineTo(cx - scale * 0.8, cy + scale * 0.8);
  g.stroke();
  glowStroke(f, path, 1.4);
  g.fillStyle = rgba(pal.light, 0.35);
  g.font = `${11 * dpr}px system-ui, sans-serif`;
  g.textAlign = 'center';
  g.fillText('L', cx - scale * 0.86, cy - scale * 0.86);
  g.fillText('R', cx + scale * 0.86, cy - scale * 0.86);
}

function drawSpectrum(f: Frame) {
  const { g, w, h, pal, dpr, state } = f;
  fade(f, 1);
  const count = Math.max(32, Math.min(128, Math.floor(w / (14 * dpr))));
  const values = new Float32Array(count);
  bands(f, count, values);
  const base = h * 0.78;
  const top = h * 0.12;
  const gap = Math.max(2 * dpr, (w / count) * 0.22);
  const bw = w / count - gap;
  const gradient = g.createLinearGradient(0, base, 0, top);
  gradient.addColorStop(0, rgba(pal.accent, 0.95));
  gradient.addColorStop(0.65, rgba(pal.glow, 0.95));
  gradient.addColorStop(1, 'rgba(255,255,255,0.95)');
  g.globalCompositeOperation = 'lighter';
  for (let i = 0; i < count; i++) {
    // Rise at once, fall gently; peak caps hang a moment, then drop.
    const v = Math.max(values[i]!, state.bars[i]! * 0.9);
    state.bars[i] = v;
    if (v >= state.peaks[i]!) {
      state.peaks[i] = v;
      state.peakAge[i] = 0;
    } else {
      state.peakAge[i]! += 1;
      if (state.peakAge[i]! > 24) state.peaks[i] = Math.max(0, state.peaks[i]! - 0.012);
    }
    const x = i * (bw + gap) + gap / 2;
    const bh = v * (base - top);
    g.shadowColor = rgba(pal.accent, 0.8);
    g.shadowBlur = 14 * dpr;
    g.fillStyle = gradient;
    g.fillRect(x, base - bh, bw, bh);
    // Reflection on the floor.
    g.shadowBlur = 0;
    g.fillStyle = rgba(pal.accent, 0.12);
    g.fillRect(x, base + 2 * dpr, bw, bh * 0.28);
    const py = base - state.peaks[i]! * (base - top) - 4 * dpr;
    g.fillStyle = 'rgba(255,255,255,0.85)';
    g.fillRect(x, py, bw, 2 * dpr);
  }
  g.globalCompositeOperation = 'source-over';
  // Frequency labels along the floor.
  const nyquist = Math.min(20000, f.tap.context.sampleRate / 2);
  g.fillStyle = 'rgba(255,255,255,0.28)';
  g.font = `${10 * dpr}px system-ui, sans-serif`;
  g.textAlign = 'center';
  for (const hz of [50, 100, 500, 1000, 5000, 10000]) {
    if (hz >= nyquist) continue;
    const x = (Math.log(hz / 25) / Math.log(nyquist / 25)) * w;
    g.fillText(hz >= 1000 ? `${hz / 1000}k` : `${hz}`, x, base + h * 0.12);
  }
}

function waterfallLut(pal: Palette): Uint8ClampedArray {
  const stops: [number, Rgb][] = [
    [0, BG],
    [0.35, [Math.round(pal.accent[0] * 0.45), Math.round(pal.accent[1] * 0.45), Math.round(pal.accent[2] * 0.6)]],
    [0.6, pal.accent],
    [0.82, pal.glow],
    [1, [255, 255, 255]],
  ];
  const lut = new Uint8ClampedArray(256 * 3);
  for (let i = 0; i < 256; i++) {
    const t = i / 255;
    let k = 0;
    while (k < stops.length - 2 && t > stops[k + 1]![0]) k++;
    const [t0, c0] = stops[k]!;
    const [t1, c1] = stops[k + 1]!;
    const u = (t - t0) / (t1 - t0 || 1);
    for (let c = 0; c < 3; c++) lut[i * 3 + c] = c0[c]! + (c1[c]! - c0[c]!) * u;
  }
  return lut;
}

function drawWaterfall(f: Frame) {
  const { g, w, h, pal, state, dpr } = f;
  const key = `${pal.accent}${pal.glow}`;
  if (!state.lut || state.lutKey !== key) {
    state.lut = waterfallLut(pal);
    state.lutKey = key;
  }
  let off = state.waterfall;
  if (!off || off.width !== w || off.height !== h) {
    off = document.createElement('canvas');
    off.width = w;
    off.height = h;
    const og = off.getContext('2d')!;
    og.fillStyle = rgba(BG, 1);
    og.fillRect(0, 0, w, h);
    state.waterfall = off;
  }
  const og = off.getContext('2d')!;
  const step = Math.max(1, Math.round(2 * dpr));
  // Scroll left, then paint the newest moment as a column on the right.
  og.drawImage(off, -step, 0);
  const rows = Math.max(64, Math.min(512, Math.floor(h / 2)));
  const values = new Float32Array(rows);
  bands(f, rows, values, 30);
  const column = og.createImageData(step, h);
  const lut = state.lut;
  for (let y = 0; y < h; y++) {
    const v = values[Math.min(rows - 1, Math.floor(((h - 1 - y) / h) * rows))]!;
    const idx = Math.min(255, Math.floor(Math.pow(v, 1.3) * 255)) * 3;
    for (let x = 0; x < step; x++) {
      const o = (y * step + x) * 4;
      column.data[o] = lut[idx]!;
      column.data[o + 1] = lut[idx + 1]!;
      column.data[o + 2] = lut[idx + 2]!;
      column.data[o + 3] = 255;
    }
  }
  og.putImageData(column, w - step, 0);
  g.globalCompositeOperation = 'source-over';
  g.drawImage(off, 0, 0);
  const nyquist = Math.min(20000, f.tap.context.sampleRate / 2);
  g.fillStyle = 'rgba(255,255,255,0.35)';
  g.font = `${10 * dpr}px system-ui, sans-serif`;
  g.textAlign = 'left';
  for (const hz of [100, 1000, 10000]) {
    if (hz >= nyquist) continue;
    const y = h - (Math.log(hz / 30) / Math.log(nyquist / 30)) * h;
    g.fillText(hz >= 1000 ? `${hz / 1000} kHz` : `${hz} Hz`, 10 * dpr, y);
  }
}

function drawRadial(f: Frame) {
  const { g, w, h, pal, dpr, state, cover } = f;
  fade(f, 0.5);
  const half = 64;
  const values = new Float32Array(half);
  bands(f, half, values, 30, 16000);
  let bass = 0;
  for (let i = 0; i < 6; i++) bass += values[i]!;
  bass /= 6;
  const cx = w / 2;
  const cy = h / 2;
  const base = Math.min(w, h) * 0.2 * (1 + bass * 0.08);
  const reach = Math.min(w, h) * 0.22;
  state.rotation += 0.0012;
  const path = new Path2D();
  // Mirrored left and right, so the lows sit at the bottom and it's symmetrical.
  for (let side = -1; side <= 1; side += 2) {
    for (let i = 0; i < half; i++) {
      const v = Math.max(values[i]!, state.bars[i]! * 0.88);
      if (side === 1) state.bars[i] = v;
      const angle = Math.PI / 2 + side * (i / half) * Math.PI + state.rotation;
      const r0 = base + 6 * dpr;
      const r1 = r0 + 3 * dpr + v * reach;
      path.moveTo(cx + Math.cos(angle) * r0, cy + Math.sin(angle) * r0);
      path.lineTo(cx + Math.cos(angle) * r1, cy + Math.sin(angle) * r1);
    }
  }
  glowStroke(f, path, 2.2);
  g.save();
  g.beginPath();
  g.arc(cx, cy, base, 0, Math.PI * 2);
  g.closePath();
  g.shadowColor = rgba(pal.accent, 0.8);
  g.shadowBlur = 30 * dpr;
  g.fillStyle = rgba(BG, 1);
  g.fill();
  g.clip();
  if (cover && cover.complete && cover.naturalWidth > 0) {
    g.drawImage(cover, cx - base, cy - base, base * 2, base * 2);
  } else {
    g.fillStyle = rgba(pal.accent, 0.25);
    g.fillRect(cx - base, cy - base, base * 2, base * 2);
  }
  g.restore();
}

function drawMeters(f: Frame) {
  const { g, w, h, pal, dpr, bufs, state, now } = f;
  fade(f, 1);
  const { left, right } = bufs;
  const n = left.length;
  const sampleRate = f.tap.context.sampleRate;
  const peakWindow = Math.min(n, Math.round(sampleRate * 0.05));
  const rmsWindow = Math.min(n, Math.round(sampleRate * 0.3));
  let pl = 0;
  let pr = 0;
  for (let i = n - peakWindow; i < n; i++) {
    pl = Math.max(pl, Math.abs(left[i]!));
    pr = Math.max(pr, Math.abs(right[i]!));
  }
  let sl = 0;
  let sr = 0;
  let lr = 0;
  for (let i = n - rmsWindow; i < n; i++) {
    sl += left[i]! * left[i]!;
    sr += right[i]! * right[i]!;
    lr += left[i]! * right[i]!;
  }
  const m = state.meters;
  const rmsL = Math.sqrt(sl / rmsWindow);
  const rmsR = Math.sqrt(sr / rmsWindow);
  const correlation = sl > 0 && sr > 0 ? lr / Math.sqrt(sl * sr) : 0;
  m.peakL = Math.max(pl, m.peakL * 0.92);
  m.peakR = Math.max(pr, m.peakR * 0.92);
  m.rmsL = m.rmsL * 0.7 + rmsL * 0.3;
  m.rmsR = m.rmsR * 0.7 + rmsR * 0.3;
  if (pl >= m.holdL || pr >= m.holdR || now - m.holdAt > 1500) {
    m.holdL = Math.max(pl, now - m.holdAt > 1500 ? 0 : m.holdL);
    m.holdR = Math.max(pr, now - m.holdAt > 1500 ? 0 : m.holdR);
    m.holdAt = now;
  }
  if (pl >= 0.999 || pr >= 0.999) m.clipAt = now;

  const floor = -60;
  const toX = (value: number, x0: number, width: number) =>
    x0 + Math.min(1, Math.max(0, (db(value) - floor) / -floor)) * width;
  const x0 = w * 0.12;
  const width = w * 0.76;
  const barH = Math.min(46 * dpr, h * 0.09);
  const rows: [string, number, number, number][] = [
    ['L', m.peakL, m.rmsL, m.holdL],
    ['R', m.peakR, m.rmsR, m.holdR],
  ];
  const topY = h * 0.3;
  rows.forEach(([label, peak, rms, hold], row) => {
    const y = topY + row * (barH * 1.9);
    g.fillStyle = 'rgba(255,255,255,0.04)';
    g.fillRect(x0, y, width, barH);
    const gradient = g.createLinearGradient(x0, 0, x0 + width, 0);
    gradient.addColorStop(0, rgba(pal.accent, 0.9));
    gradient.addColorStop(0.8, rgba(pal.glow, 0.95));
    gradient.addColorStop(0.97, 'rgba(255,90,90,1)');
    g.globalCompositeOperation = 'lighter';
    g.shadowColor = rgba(pal.accent, 0.8);
    g.shadowBlur = 16 * dpr;
    g.fillStyle = gradient;
    g.fillRect(x0, y, toX(peak, x0, width) - x0, barH * 0.3);
    g.fillRect(x0, y + barH * 0.38, toX(rms, x0, width) - x0, barH * 0.62);
    g.shadowBlur = 0;
    g.globalCompositeOperation = 'source-over';
    g.fillStyle = 'rgba(255,255,255,0.9)';
    g.fillRect(toX(hold, x0, width) - dpr, y, 2 * dpr, barH);
    g.font = `600 ${13 * dpr}px system-ui, sans-serif`;
    g.textAlign = 'right';
    g.fillStyle = 'rgba(255,255,255,0.6)';
    g.fillText(label, x0 - 12 * dpr, y + barH * 0.68);
    g.textAlign = 'left';
    g.fillStyle = 'rgba(255,255,255,0.75)';
    g.font = `${12 * dpr}px ui-monospace, monospace`;
    g.fillText(`${Math.max(-99, db(hold)).toFixed(1)} dB`, x0 + width + 12 * dpr, y + barH * 0.68);
  });
  // The dB scale under the bars.
  const scaleY = topY + barH * 3.5;
  g.font = `${10 * dpr}px system-ui, sans-serif`;
  g.textAlign = 'center';
  for (let d = floor; d <= 0; d += 6) {
    const x = x0 + ((d - floor) / -floor) * width;
    g.fillStyle = 'rgba(255,255,255,0.12)';
    g.fillRect(x, topY - 8 * dpr, dpr, barH * 3.3);
    g.fillStyle = 'rgba(255,255,255,0.35)';
    g.fillText(`${d}`, x, scaleY);
  }
  // Clip lamp and stereo correlation.
  const clipping = now - m.clipAt < 1500;
  g.textAlign = 'left';
  g.font = `700 ${11 * dpr}px system-ui, sans-serif`;
  g.fillStyle = clipping ? 'rgba(255,80,80,1)' : 'rgba(255,255,255,0.15)';
  g.fillText('CLIP', x0, topY - 18 * dpr);
  const cy = scaleY + 46 * dpr;
  g.fillStyle = 'rgba(255,255,255,0.04)';
  g.fillRect(x0, cy, width, 8 * dpr);
  const cxPos = x0 + ((correlation + 1) / 2) * width;
  g.fillStyle = correlation < 0 ? 'rgba(255,120,120,0.95)' : rgba(pal.light, 0.95);
  g.shadowColor = rgba(pal.accent, 0.9);
  g.shadowBlur = 12 * dpr;
  g.fillRect(cxPos - 3 * dpr, cy - 4 * dpr, 6 * dpr, 16 * dpr);
  g.shadowBlur = 0;
  g.fillStyle = 'rgba(255,255,255,0.35)';
  g.font = `${10 * dpr}px system-ui, sans-serif`;
  g.textAlign = 'left';
  g.fillText('−1', x0, cy + 26 * dpr);
  g.textAlign = 'center';
  g.fillText(`Stereo correlation ${correlation.toFixed(2)}`, x0 + width / 2, cy + 26 * dpr);
  g.textAlign = 'right';
  g.fillText('+1', x0 + width, cy + 26 * dpr);
}

const RENDERERS: Record<VizMode, (f: Frame) => void> = {
  scope: drawScope,
  spectrum: drawSpectrum,
  xy: drawXY,
  waterfall: drawWaterfall,
  radial: drawRadial,
  meters: drawMeters,
};

// ------------------------------------------------------------ the view

export function Visualizer({ track, active }: { track: Track; active: boolean }) {
  const mode = useVizMode();
  const { getDecks } = usePlayer();
  const canvas = useRef<HTMLCanvasElement>(null);
  const [tap, setTap] = useState<Tap | null>(() => getTap());
  const [label, setLabel] = useState<string | null>(null);

  // Name the mode for a moment whenever it changes.
  useEffect(() => {
    setLabel(vizLabel(mode));
    const timer = window.setTimeout(() => setLabel(null), 1600);
    return () => window.clearTimeout(timer);
  }, [mode]);

  /*
   * Changing style is a sideways swipe: a drag with finger, pen or mouse, a
   * two-finger swipe on a trackpad, or the arrow keys. Left is the next style,
   * right the previous, wrapping round at both ends. The dots work too.
   */
  const step = (by: number) => setVizMode(stepVizMode(mode, by));
  const dragFrom = useRef<number | null>(null);
  const wheelTravel = useRef(0);
  const wheelLocked = useRef(0);

  useEffect(() => {
    if (!active) return;
    const onKey = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement | null;
      if (target && (target.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(target.tagName))) return;
      if (event.key === 'ArrowRight') setVizMode(stepVizMode(mode, 1));
      else if (event.key === 'ArrowLeft') setVizMode(stepVizMode(mode, -1));
      else return;
      event.preventDefault();
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [active, mode]);

  const onWheel = (event: ReactWheelEvent) => {
    // Only clearly sideways swipes; ignore vertical scrolling.
    if (Math.abs(event.deltaX) <= Math.abs(event.deltaY)) return;
    const now = performance.now();
    if (now < wheelLocked.current) return;
    wheelTravel.current += event.deltaX;
    if (Math.abs(wheelTravel.current) > 80) {
      step(wheelTravel.current > 0 ? 1 : -1);
      wheelTravel.current = 0;
      // One swipe, one step: a trackpad keeps sending momentum for a while.
      wheelLocked.current = now + 600;
    }
  };

  const coverId = track.coverId ?? track.albumId;
  const coverUrl = coverId ? mediaUrl.cover(coverId, 640) : null;

  useEffect(() => {
    if (!active || !tap) return;
    const element = canvas.current;
    if (!element) return;
    const g = element.getContext('2d');
    if (!g) return;

    let cover: HTMLImageElement | null = null;
    if (coverUrl) {
      cover = new Image();
      cover.decoding = 'async';
      cover.src = coverUrl;
    }

    const fftBins = tap.mono.frequencyBinCount;
    const bufs: Buffers = {
      left: new Float32Array(tap.left.fftSize),
      right: new Float32Array(tap.right.fftSize),
      freq: new Float32Array(fftBins),
    };
    const state = newState();
    let pal = readPalette();
    let paletteAt = 0;
    let frame = 0;

    const draw = (now: number) => {
      frame = requestAnimationFrame(draw);
      if (document.hidden) return;
      const dpr = Math.min(2, window.devicePixelRatio || 1);
      const w = Math.max(1, Math.round(element.clientWidth * dpr));
      const h = Math.max(1, Math.round(element.clientHeight * dpr));
      if (element.width !== w || element.height !== h) {
        element.width = w;
        element.height = h;
      }
      if (now - paletteAt > 1000) {
        pal = readPalette();
        paletteAt = now;
      }
      tap.left.getFloatTimeDomainData(bufs.left);
      tap.right.getFloatTimeDomainData(bufs.right);
      tap.mono.getFloatFrequencyData(bufs.freq);
      RENDERERS[mode]({ g, w, h, dpr, tap, pal, bufs, state, cover, now });
    };
    frame = requestAnimationFrame(draw);
    return () => cancelAnimationFrame(frame);
  }, [active, tap, mode, coverUrl]);

  if (!tap) {
    // Only reached if the page reloaded with this view open: the tap has to be
    // made from a click, so ask for one.
    return (
      <div className="flex flex-1 flex-col items-center justify-center gap-4 px-8 text-center">
        <AudioWaveform size={28} className="text-zinc-600" />
        <button type="button" className="btn btn-primary" onClick={() => setTap(ensureTap(getDecks()))}>
          Start the visualizer
        </button>
      </div>
    );
  }

  return (
    <div
      className="relative flex min-h-0 flex-1 cursor-grab touch-pan-y select-none active:cursor-grabbing"
      onPointerDown={(event) => {
        dragFrom.current = event.clientX;
      }}
      onPointerUp={(event) => {
        if (dragFrom.current === null) return;
        const dx = event.clientX - dragFrom.current;
        dragFrom.current = null;
        if (Math.abs(dx) > 60) step(dx < 0 ? 1 : -1);
      }}
      onPointerCancel={() => {
        dragFrom.current = null;
      }}
      onWheel={onWheel}
    >
      <canvas ref={canvas} className="absolute inset-0 h-full w-full" aria-label={`${vizLabel(mode)} visualizer`} role="img" />
      <div
        className={`pointer-events-none absolute left-1/2 top-4 -translate-x-1/2 rounded-full border border-white/10 bg-ink-900/70 px-4 py-1.5 text-xs font-semibold uppercase tracking-[0.2em] text-zinc-200 backdrop-blur transition-opacity duration-500 ${
          label ? 'opacity-100' : 'opacity-0'
        }`}
      >
        {vizLabel(mode)}
      </div>
      <div className="absolute bottom-3 left-1/2 flex -translate-x-1/2 items-center gap-0.5" role="tablist" aria-label="Visualizer style">
        {VIZ_MODES.map((m) => (
          <button
            key={m.id}
            type="button"
            role="tab"
            aria-selected={m.id === mode}
            title={m.label}
            aria-label={m.label}
            onPointerDown={(event) => event.stopPropagation()}
            onClick={() => setVizMode(m.id)}
            className="flex h-6 w-6 items-center justify-center rounded-full"
          >
            <span
              className={`block rounded-full transition-all ${
                m.id === mode ? 'h-2 w-2 bg-accent-400 shadow-glow' : 'h-1.5 w-1.5 bg-white/25 hover:bg-white/50'
              }`}
            />
          </button>
        ))}
      </div>
    </div>
  );
}
