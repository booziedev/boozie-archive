import { useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowDown, ArrowUp, Disc3, Eye, EyeOff, GripVertical, Loader2, Minus, Music2, Plus, SlidersHorizontal, Trash2, Users } from 'lucide-react';

import { HomeSectionView, SECTION_BLURBS, SECTION_TITLES, sectionTitle } from '../components/HomeSections';
import { ErrorState, ScanningState } from '../components/states';
import { useGenres, useStats } from '../hooks/useLibrary';
import { useLayout } from '../hooks/useLayout';
import { useAuth } from '../context/AuthContext';
import { formatBytes, formatNumber, isLosslessFormat } from '../lib/format';
import { siteName, siteTagline } from '../lib/config';
import type { HomeSection, HomeSectionType, Layout, SectionSize, SectionView } from '../lib/types';

/**
 * Home, arranged by the member.
 *
 * The page is a list of sections from the account's layout (lib/home.ts on
 * the server, shared with the Android app). "Customize" turns the same page
 * into its editor in place: every section gets a handle, view and size
 * controls and a show/hide switch, and a side panel offers the sections that
 * aren't on the page yet. Changes save on their own a moment after the last.
 */
export function HomePage() {
  const stats = useStats();
  const { user } = useAuth();
  const { layout, update, reset, resetting, isError } = useLayout();
  const [editing, setEditing] = useState(false);
  const [dragging, setDragging] = useState<string | null>(null);

  if (stats.isError) {
    return <ErrorState error={stats.error} onRetry={() => stats.refetch()} title="Can't reach the archive" />;
  }
  const empty = stats.data && stats.data.tracks === 0;

  const move = (from: number, to: number) =>
    update((l) => {
      const list = l.home.sections;
      if (to < 0 || to >= list.length) return l;
      const [item] = list.splice(from, 1);
      list.splice(to, 0, item!);
      return l;
    });
  const patch = (id: string, change: Partial<HomeSection>) =>
    update((l) => {
      l.home.sections = l.home.sections.map((s) => (s.id === id ? { ...s, ...change } : s));
      return l;
    });

  const sections = layout?.home.sections ?? [];
  const shown = editing ? sections : sections.filter((s) => s.visible);

  return (
    <div className="space-y-10">
      {(!layout || layout.home.greeting) && <Hero stats={stats.data} username={user?.username} editing={editing} onToggle={() => update((l) => ({ ...l, home: { ...l.home, greeting: false } }))} />}

      <div className="flex flex-wrap items-center justify-end gap-2">
        {editing && (
          <>
            {!layout?.home.greeting && (
              <button type="button" className="btn-ghost !py-1.5 !text-xs" onClick={() => update((l) => ({ ...l, home: { ...l.home, greeting: true } }))}>
                Show the welcome banner
              </button>
            )}
            <button type="button" className="btn-ghost !py-1.5 !text-xs" onClick={reset} disabled={resetting}>
              {resetting && <Loader2 size={13} className="animate-spin" />}Reset to default
            </button>
          </>
        )}
        {layout && (
          <button type="button" onClick={() => setEditing((v) => !v)} className={editing ? 'btn-primary' : 'btn-ghost'}>
            <SlidersHorizontal size={15} />
            {editing ? 'Done customizing' : 'Customize home'}
          </button>
        )}
      </div>

      {isError && <p className="text-sm text-zinc-500">Your layout couldn't load, so this is the default Home.</p>}

      {empty ? (
        <ScanningState />
      ) : (
        <div className="flex flex-wrap items-start gap-6">
          <div className="min-w-0 flex-[999_1_520px] space-y-10">
            {editing && (
              <p className="text-sm text-zinc-500">
                Drag sections by the handle, or use the arrows. Changes save to your account and show in the app too.
              </p>
            )}
            {shown.map((s) => {
              const index = sections.findIndex((x) => x.id === s.id);
              return editing ? (
                <div
                  key={s.id}
                  draggable
                  onDragStart={(e) => {
                    setDragging(s.id);
                    e.dataTransfer.effectAllowed = 'move';
                  }}
                  onDragOver={(e) => e.preventDefault()}
                  onDrop={(e) => {
                    e.preventDefault();
                    const from = sections.findIndex((x) => x.id === dragging);
                    if (from >= 0 && from !== index) move(from, index);
                    setDragging(null);
                  }}
                  onDragEnd={() => setDragging(null)}
                  className={`rounded-2xl border p-4 transition-colors ${
                    dragging === s.id ? 'border-accent-400 bg-accent-500/10' : s.visible ? 'border-dashed border-accent-500/35 bg-ink-900/50' : 'border-dashed border-white/10 opacity-50'
                  }`}
                >
                  <SectionControls
                    section={s}
                    first={index === 0}
                    last={index === sections.length - 1}
                    onUp={() => move(index, index - 1)}
                    onDown={() => move(index, index + 1)}
                    onPatch={(c) => patch(s.id, c)}
                    onRemove={() => update((l) => ({ ...l, home: { ...l.home, sections: l.home.sections.filter((x) => x.id !== s.id) } }))}
                  />
                  {s.visible && <HomeSectionView section={s} editing />}
                </div>
              ) : (
                <HomeSectionView key={s.id} section={s} editing={false} />
              );
            })}
          </div>

          {editing && layout && <AddPanel layout={layout} update={update} />}
        </div>
      )}
    </div>
  );
}

// ------------------------------------------------------------------ editing

const VIEW_OPTIONS: { key: SectionView; label: string }[] = [
  { key: 'row', label: 'Row' },
  { key: 'grid', label: 'Grid' },
  { key: 'list', label: 'List' },
];
const SIZE_OPTIONS: { key: SectionSize; label: string }[] = [
  { key: 's', label: 'S' },
  { key: 'm', label: 'M' },
  { key: 'l', label: 'L' },
];

/** Sections that show one thing, or have their own fixed shape. */
const NO_VIEW: HomeSectionType[] = ['resume', 'tiles'];

function Segmented<T extends string>({ options, value, onChange, label }: { options: { key: T; label: string }[]; value: T; onChange: (v: T) => void; label: string }) {
  return (
    <div role="group" aria-label={label} className="flex overflow-hidden rounded-full border border-white/10">
      {options.map((o) => (
        <button
          key={o.key}
          type="button"
          aria-pressed={o.key === value}
          onClick={() => onChange(o.key)}
          className={`px-2.5 py-1 text-xs font-medium ${o.key === value ? 'bg-accent-500/25 text-accent-100' : 'text-zinc-400 hover:text-zinc-200'}`}
        >
          {o.label}
        </button>
      ))}
    </div>
  );
}

function SectionControls({
  section: s,
  first,
  last,
  onUp,
  onDown,
  onPatch,
  onRemove,
}: {
  section: HomeSection;
  first: boolean;
  last: boolean;
  onUp: () => void;
  onDown: () => void;
  onPatch: (change: Partial<HomeSection>) => void;
  onRemove: () => void;
}) {
  const genres = useGenres();
  return (
    <div className="mb-4 flex flex-wrap items-center gap-2">
      <GripVertical size={18} className="shrink-0 cursor-grab text-zinc-500" aria-hidden />
      <h2 className="min-w-0 flex-1 truncate text-base font-bold text-zinc-100">{sectionTitle(s)}</h2>
      {s.type === 'genre' && (
        <label className="flex items-center gap-1 text-xs text-zinc-400">
          <span className="sr-only">Genre</span>
          <select
            value={s.genre}
            onChange={(e) => onPatch({ genre: e.target.value })}
            className="rounded-full border border-white/10 bg-ink-850 px-2 py-1 text-xs text-zinc-200"
          >
            <option value="">Pick a genre…</option>
            {(genres.data ?? []).map((g) => <option key={g.name} value={g.name}>{g.name}</option>)}
          </select>
        </label>
      )}
      {!NO_VIEW.includes(s.type) && s.visible && (
        <>
          <Segmented label="Layout" options={VIEW_OPTIONS} value={s.view} onChange={(view) => onPatch({ view })} />
          <Segmented label="Size" options={SIZE_OPTIONS} value={s.size} onChange={(size) => onPatch({ size })} />
          <div className="flex items-center gap-1 text-xs text-zinc-400" aria-label="Number of items">
            <button type="button" aria-label="Fewer" className="icon-btn h-7 w-7" onClick={() => onPatch({ count: Math.max(1, s.count - 2) })}><Minus size={13} /></button>
            <span className="w-5 text-center tabular-nums text-zinc-200">{s.count}</span>
            <button type="button" aria-label="More" className="icon-btn h-7 w-7" onClick={() => onPatch({ count: Math.min(40, s.count + 2) })}><Plus size={13} /></button>
          </div>
        </>
      )}
      <button type="button" aria-label="Move up" disabled={first} onClick={onUp} className="icon-btn h-8 w-8"><ArrowUp size={15} /></button>
      <button type="button" aria-label="Move down" disabled={last} onClick={onDown} className="icon-btn h-8 w-8"><ArrowDown size={15} /></button>
      <button
        type="button"
        aria-label={s.visible ? 'Hide section' : 'Show section'}
        onClick={() => onPatch({ visible: !s.visible })}
        className="icon-btn h-8 w-8"
      >
        {s.visible ? <Eye size={15} /> : <EyeOff size={15} />}
      </button>
      {s.type === 'genre' && (
        <button type="button" aria-label="Remove section" onClick={onRemove} className="icon-btn h-8 w-8 hover:!text-red-400"><Trash2 size={15} /></button>
      )}
    </div>
  );
}

function AddPanel({ layout, update }: { layout: Layout; update: (change: (l: Layout) => Layout) => void }) {
  const hidden = layout.home.sections.filter((s) => !s.visible && s.type !== 'genre');
  const show = (id: string) =>
    update((l) => {
      const i = l.home.sections.findIndex((s) => s.id === id);
      if (i < 0) return l;
      const [s] = l.home.sections.splice(i, 1);
      l.home.sections.push({ ...s!, visible: true });
      return l;
    });
  const addGenre = () =>
    update((l) => {
      l.home.sections.push({ id: `genre-${Date.now().toString(36)}`, type: 'genre', visible: true, view: 'row', size: 'm', count: 12, genre: '' });
      return l;
    });
  return (
    <aside className="w-full flex-[1_1_260px] rounded-2xl border border-white/5 bg-ink-850 p-4 lg:sticky lg:top-4 lg:max-w-xs">
      <h2 className="text-sm font-bold text-zinc-100">Add a section</h2>
      <p className="mb-3 mt-1 text-xs text-zinc-500">Click one to add it at the bottom of the page.</p>
      <ul className="space-y-2">
        {hidden.map((s) => (
          <li key={s.id}>
            <button type="button" onClick={() => show(s.id)} className="w-full rounded-xl border border-white/5 bg-ink-800 p-3 text-left hover:border-accent-500/40">
              <span className="block text-sm font-semibold text-zinc-100">{SECTION_TITLES[s.type]}</span>
              <span className="block text-xs text-zinc-500">{SECTION_BLURBS[s.type]}</span>
            </button>
          </li>
        ))}
        <li>
          <button type="button" onClick={addGenre} className="w-full rounded-xl border border-white/5 bg-ink-800 p-3 text-left hover:border-accent-500/40">
            <span className="block text-sm font-semibold text-zinc-100">Genre spotlight</span>
            <span className="block text-xs text-zinc-500">{SECTION_BLURBS.genre}</span>
          </button>
        </li>
      </ul>
    </aside>
  );
}

// ------------------------------------------------------------------ hero

function Hero({
  stats,
  username,
  editing,
  onToggle,
}: {
  stats: ReturnType<typeof useStats>['data'];
  username?: string;
  editing: boolean;
  onToggle: () => void;
}) {
  return (
    <section className="relative overflow-hidden rounded-3xl border border-white/5 bg-ink-900/40 px-6 py-10 shadow-card sm:px-10 sm:py-14 animate-fade-up">
      <div aria-hidden className="pointer-events-none absolute -left-24 -top-32 h-72 w-72 rounded-full bg-accent-500/20 blur-3xl" />
      <div aria-hidden className="pointer-events-none absolute -bottom-32 right-0 h-72 w-72 rounded-full bg-glow/10 blur-3xl" />
      {editing && (
        <button type="button" onClick={onToggle} className="btn-ghost absolute right-4 top-4 z-10 !py-1.5 !text-xs">
          <EyeOff size={13} /> Hide banner
        </button>
      )}
      <div className="relative max-w-3xl">
        <h1 className="mt-4 text-balance text-4xl font-extrabold leading-[1.05] tracking-tight text-white sm:text-6xl">{siteName}</h1>
        <p className="mt-3 max-w-xl text-balance text-sm leading-relaxed text-zinc-400 sm:text-base">
          {username ? `Welcome back, ${username}. ` : ''}{siteTagline}
        </p>
        <div className="mt-7 flex flex-wrap gap-2.5">
          <Link to="/artists" className="btn-primary"><Users size={16} />Browse artists</Link>
          <Link to="/albums" className="btn-ghost"><Disc3 size={16} />All albums</Link>
          <Link to="/tracks" className="btn-ghost"><Music2 size={16} />Track search</Link>
        </div>
        {stats && (
          <dl className="mt-9 grid max-w-2xl grid-cols-2 gap-x-8 gap-y-5 sm:grid-cols-4">
            <Stat label="Artists" value={formatNumber(stats.artists)} />
            <Stat label="Albums" value={formatNumber(stats.albums)} />
            <Stat label="Tracks" value={formatNumber(stats.tracks)} />
            <Stat label="On disk" value={formatBytes(stats.size)} />
          </dl>
        )}
        {stats && stats.formats.length > 0 && (
          <div className="mt-6 flex flex-wrap items-center gap-1.5">
            {stats.formats.map(({ ext, count }) => <FormatPill key={ext} ext={ext} count={count} />)}
          </div>
        )}
      </div>
    </section>
  );
}

/**
 * One audio format and how much of it there is.
 *
 * Lossless formats take the accent-tinted variant, so the split between what
 * was ripped properly and what was not reads at a glance — no legend needed,
 * which is the whole reason to use two pill styles rather than a label.
 */
function FormatPill({ ext, count }: { ext: string; count: number }) {
  const lossless = isLosslessFormat(ext);
  return (
    <span
      className={`pill ${lossless ? 'pill-accent' : ''}`}
      title={`${formatNumber(count)} ${count === 1 ? 'track' : 'tracks'} · ${lossless ? 'lossless' : 'lossy'}`}
    >
      {ext.replace(/^\./, '').toUpperCase()}
      <span className={`tabular-nums font-semibold normal-case tracking-normal ${lossless ? 'text-accent-100' : 'text-zinc-300'}`}>
        {formatNumber(count)}
      </span>
    </span>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div>
      <dt className="text-[10px] font-bold uppercase tracking-[0.18em] text-zinc-600">{label}</dt>
      <dd className="mt-1 text-2xl font-bold tabular-nums text-zinc-100">{value}</dd>
    </div>
  );
}
