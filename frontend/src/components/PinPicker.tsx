import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Check, Disc3, Heart, ListMusic, Mic2, Radio, Search, Sparkles, Tag, X } from 'lucide-react';

import { Portal } from './Portal';
import { CoverImage } from './CoverImage';
import { api, playlists } from '../lib/api';
import { useDebounced } from '../hooks/useDebounced';
import type { Pin } from '../lib/types';

const FIXED: Pin[] = [
  { kind: 'liked', id: '', name: 'Liked songs', subtitle: '' },
  { kind: 'recap', id: '', name: 'Your listening', subtitle: '' },
  { kind: 'radio', id: '', name: 'Radio', subtitle: '' },
];

const keyOf = (p: Pin) => `${p.kind}:${p.id}`;

export function pinIcon(kind: Pin['kind'], size = 16) {
  switch (kind) {
    case 'liked': return <Heart size={size} />;
    case 'recap': return <Sparkles size={size} />;
    case 'radio': return <Radio size={size} />;
    case 'genre': return <Tag size={size} />;
    case 'artist': return <Mic2 size={size} />;
    case 'playlist': return <ListMusic size={size} />;
    default: return <Disc3 size={size} />;
  }
}

/**
 * Picks things to pin: the fixed shortcuts, the member's playlists, or any
 * album, artist or genre from a search. `selected` is what is already chosen;
 * each click toggles one.
 */
export function PinPicker({
  title,
  selected,
  onToggle,
  onClose,
  allowFixed = false,
}: {
  title: string;
  selected: Pin[];
  onToggle: (pin: Pin) => void;
  onClose: () => void;
  allowFixed?: boolean;
}) {
  const [q, setQ] = useState('');
  const query = useDebounced(q.trim(), 250);
  const lists = useQuery({ queryKey: ['playlists'], queryFn: () => playlists.list() });
  const genres = useQuery({ queryKey: ['genres'], queryFn: api.genres, staleTime: 300_000 });
  const results = useQuery({
    queryKey: ['pin-search', query],
    queryFn: () => api.search(query, 8),
    enabled: query.length > 0,
  });
  const chosen = new Set(selected.map(keyOf));

  const row = (p: Pin, cover: React.ReactNode) => {
    const on = chosen.has(keyOf(p));
    return (
      <li key={keyOf(p)}>
        <button
          type="button"
          onClick={() => onToggle(p)}
          aria-pressed={on}
          className="flex w-full items-center gap-3 rounded-xl px-2 py-2 text-left hover:bg-white/[0.04]"
        >
          {cover}
          <span className="min-w-0 flex-1">
            <span className="block truncate text-sm text-zinc-100">{p.name}</span>
            {p.subtitle && <span className="block truncate text-xs text-zinc-500">{p.subtitle}</span>}
          </span>
          <span className={`flex h-6 w-6 items-center justify-center rounded-full border ${on ? 'border-accent-400 bg-accent-500 text-white' : 'border-white/15'}`}>
            {on && <Check size={14} />}
          </span>
        </button>
      </li>
    );
  };
  const iconTile = (kind: Pin['kind']) => (
    <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-accent-500/20 text-accent-300">{pinIcon(kind)}</span>
  );
  const genreMatches = (genres.data ?? []).filter((g) => query && g.name.toLowerCase().includes(query.toLowerCase())).slice(0, 5);

  return (
    <Portal>
      <div className="fixed inset-0 z-50 flex items-end justify-center p-0 sm:items-center sm:p-4">
        <div role="presentation" onClick={onClose} className="fixed inset-0 bg-black/70 backdrop-blur-sm animate-fade-in" />
        <div className="surface-dialog relative flex max-h-[85vh] w-full max-w-lg flex-col overflow-hidden rounded-b-none sm:rounded-2xl animate-scale-in">
          <header className="flex items-center justify-between border-b border-white/5 px-4 py-3">
            <span className="text-sm font-semibold text-zinc-200">{title}</span>
            <button type="button" onClick={onClose} aria-label="Close" className="icon-btn h-8 w-8"><X size={16} /></button>
          </header>
          <div className="border-b border-white/5 p-3">
            <label className="flex items-center gap-2 rounded-xl border border-white/10 bg-white/[0.04] px-3">
              <Search size={15} className="text-zinc-500" />
              <span className="sr-only">Search albums, artists and genres</span>
              {/* eslint-disable-next-line jsx-a11y/no-autofocus -- the picker just opened */}
              <input autoFocus value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search albums, artists, genres" className="min-w-0 flex-1 bg-transparent py-2 text-sm text-zinc-100 placeholder:text-zinc-600 focus:outline-none" />
            </label>
          </div>
          <ul className="min-h-0 flex-1 space-y-0.5 overflow-y-auto p-2">
            {query ? (
              <>
                {results.data?.albums.map((a) => row({ kind: 'album', id: a.id, name: a.name, subtitle: a.artistName }, <CoverImage id={a.id} name={a.name} size={128} hasCover={a.hasCover} rounded="rounded-lg" className="h-10 w-10 shrink-0" />))}
                {results.data?.artists.map((a) => row({ kind: 'artist', id: a.id, name: a.name, subtitle: 'Artist' }, <CoverImage id={a.id} name={a.name} size={128} hasCover={a.hasCover} rounded="rounded-full" className="h-10 w-10 shrink-0" />))}
                {genreMatches.map((g) => row({ kind: 'genre', id: g.name, name: g.name, subtitle: `Genre · ${g.count} tracks` }, iconTile('genre')))}
                {results.isFetching && !results.data && <li className="p-3 text-sm text-zinc-500">Searching…</li>}
              </>
            ) : (
              <>
                {allowFixed && FIXED.map((p) => row(p, iconTile(p.kind)))}
                {(lists.data?.playlists ?? []).map((p) =>
                  row(
                    { kind: 'playlist', id: p.id, name: p.name, subtitle: `${p.trackCount} tracks` },
                    p.coverUrl ? <img src={p.coverUrl} alt="" className="h-10 w-10 shrink-0 rounded-lg object-cover" /> : p.coverId ? <CoverImage id={p.coverId} name={p.name} size={128} rounded="rounded-lg" className="h-10 w-10 shrink-0" /> : iconTile('playlist'),
                  ),
                )}
              </>
            )}
          </ul>
          <div className="border-t border-white/5 p-3">
            <button type="button" onClick={onClose} className="btn-primary">Done</button>
          </div>
        </div>
      </div>
    </Portal>
  );
}
