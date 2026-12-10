import { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowDown, ArrowUp, Download, Eye, EyeOff, Heart, LayoutGrid, Library, List, Loader2, Pin as PinIcon, Plus, Rows3, Settings2, X } from 'lucide-react';
import { AlbumCard } from '../components/AlbumCard';
import { ArtistCard } from '../components/ArtistCard';
import { CoverImage } from '../components/CoverImage';
import { NavidromeImportDialog } from '../components/NavidromeImportDialog';
import { PageHeader } from '../components/PageHeader';
import { PlaylistCard } from '../components/PlaylistCard';
import { Portal } from '../components/Portal';
import { TrackRow } from '../components/TrackRow';
import { EmptyState, ErrorState } from '../components/states';
import { history, navidrome, playlists as api } from '../lib/api';
import { useFavorites } from '../context/FavoritesContext';
import { useLayout } from '../hooks/useLayout';
import type { Album, Artist, Layout, LibraryTab, Playlist, Saved, TabSettings } from '../lib/types';

/**
 * Everything the member has kept, in tabs they arrange.
 *
 * The tabs, their order, which one opens first, each tab's view, sort and
 * filters, the cover size and the pinned items all live in the account's
 * layout (lib/home.ts), so the app's Library matches. Downloads are an app
 * thing; the site leaves that tab out.
 *
 * "All" is still one grid filtered rather than split, so a library of six
 * things and a library of six hundred both read the same way, and liked
 * tracks are a single card there rather than a wall of songs.
 */

const SITE_TABS: LibraryTab[] = ['all', 'playlists', 'liked', 'albums', 'artists', 'generated'];
const TAB_LABELS: Record<LibraryTab, string> = {
  all: 'All',
  playlists: 'Playlists',
  liked: 'Liked songs',
  downloads: 'Downloads',
  albums: 'Albums',
  artists: 'Artists',
  generated: 'Made for you',
};
const DEFAULT_SETTINGS: TabSettings = { view: 'grid', sort: 'recent', hiRes: false, downloaded: false, genre: '' };
const SORTS: { key: TabSettings['sort']; label: string; tabs?: LibraryTab[] }[] = [
  { key: 'recent', label: 'Recently added' },
  { key: 'name', label: 'A–Z' },
  { key: 'played', label: 'Most played', tabs: ['albums', 'artists'] },
  { key: 'year', label: 'Year', tabs: ['albums'] },
];
const GRID_MIN = [124, 164, 216];

/** One thing in the grid, with the single date the whole grid sorts on. */
type Entry =
  | { key: string; kind: 'playlist'; sortName: string; savedAt: string; year: number; pinned: boolean; playlist: Playlist }
  | { key: string; kind: 'album'; sortName: string; savedAt: string; year: number; pinned: boolean; album: Saved<Album> }
  | { key: string; kind: 'artist'; sortName: string; savedAt: string; year: number; pinned: boolean; artist: Saved<Artist> };

function LikedCard({ count }: { count: number }) {
  return (
    <Link to="/library/liked" className="group block">
      <div className="relative flex aspect-square w-full items-center justify-center overflow-hidden rounded-xl bg-gradient-to-br from-accent-500/80 via-accent-600/40 to-ink-800 transition-transform duration-300 ease-vault group-hover:scale-[1.02]">
        <Heart size={34} className="fill-current text-white/90" strokeWidth={1.5} />
      </div>
      <p className="mt-2 truncate text-sm font-semibold text-zinc-100 transition-colors group-hover:text-white">Liked songs</p>
      <p className="truncate text-xs text-zinc-500">{count} {count === 1 ? 'track' : 'tracks'}</p>
    </Link>
  );
}

export function LibraryPage() {
  const queryClient = useQueryClient();
  const [params, setParams] = useSearchParams();
  const [creating, setCreating] = useState(false);
  const [name, setName] = useState('');
  const [importing, setImporting] = useState(false);
  const [customizing, setCustomizing] = useState(false);
  const { layout, update } = useLayout();
  // Hidden unless the admin has set NAVIDROME_URL on the server.
  const navidromeStatus = useQuery({ queryKey: ['navidrome'], queryFn: () => navidrome.status(), staleTime: 5 * 60_000 });
  const query = useQuery({ queryKey: ['playlists'], queryFn: () => api.list() });
  const { items, count, ready } = useFavorites();

  const tabs = (layout?.library.tabs ?? SITE_TABS.map((key) => ({ key, visible: true })))
    .filter((t) => SITE_TABS.includes(t.key) && t.visible)
    .map((t) => t.key);
  const opensOn = layout && SITE_TABS.includes(layout.library.open) ? layout.library.open : tabs[0] ?? 'all';
  // `filter` is the old name of this parameter; members have links with it.
  const raw = params.get('tab') ?? params.get('filter');
  const tab: LibraryTab = raw && tabs.includes(raw as LibraryTab) ? (raw as LibraryTab) : tabs.includes(opensOn) ? opensOn : tabs[0] ?? 'all';
  const settings: TabSettings = { ...DEFAULT_SETTINGS, ...(layout?.library.settings[tab] ?? {}) };
  const coverSize = layout?.library.coverSize ?? 1;

  const setTab = (next: LibraryTab) => {
    const updated = new URLSearchParams(params);
    updated.delete('filter');
    updated.set('tab', next);
    setParams(updated, { replace: true });
  };
  const setSettings = (change: Partial<TabSettings>) =>
    update((l) => {
      l.library.settings[tab] = { ...DEFAULT_SETTINGS, ...(l.library.settings[tab] ?? {}), ...change };
      return l;
    });

  const playCounts = useQuery({
    queryKey: ['history', 'top', tab, 'all-time'],
    queryFn: () => history.top(tab === 'artists' ? 'artist' : 'album', 'all', 500),
    enabled: settings.sort === 'played' && (tab === 'albums' || tab === 'artists'),
    staleTime: 5 * 60_000,
  });

  const create = useMutation({
    mutationFn: () => api.create({ name: name.trim() }),
    onSuccess: () => {
      setName('');
      setCreating(false);
      void queryClient.invalidateQueries({ queryKey: ['playlists'] });
    },
  });

  const pinned = useMemo(() => new Set((layout?.pins ?? []).map((p) => `${p.kind}:${p.id}`)), [layout]);

  const all = useMemo<Entry[]>(() => {
    const lists = query.data?.playlists ?? [];
    return [
      ...lists.map((playlist): Entry => ({
        key: `p-${playlist.id}`, kind: 'playlist', sortName: playlist.name, year: 0,
        // A playlist you saved sorts by when *you* saved it; one of your own,
        // by when you made it. Its owner's last edit is their business.
        savedAt: playlist.savedAt ?? playlist.createdAt,
        pinned: pinned.has(`playlist:${playlist.id}`),
        playlist,
      })),
      ...items.albums.map((album): Entry => ({
        key: `al-${album.id}`, kind: 'album', sortName: album.name, savedAt: album.savedAt, year: album.year ?? 0,
        pinned: pinned.has(`album:${album.id}`), album,
      })),
      ...items.artists.map((artist): Entry => ({
        key: `ar-${artist.id}`, kind: 'artist', sortName: artist.name, savedAt: artist.savedAt, year: 0,
        pinned: pinned.has(`artist:${artist.id}`), artist,
      })),
    ];
  }, [query.data, items, pinned]);

  const visible = useMemo(() => {
    const plays = new Map((playCounts.data?.entries ?? []).map((e) => [e.albumId ?? e.key, e.plays]));
    const matches = all.filter((entry) => {
      // Generated lists are playlists too, so the two playlist tabs have to
      // agree on `kind` — otherwise a Wrapped list shows up under both.
      if (tab === 'playlists' && !(entry.kind === 'playlist' && entry.playlist.kind === 'manual')) return false;
      if (tab === 'generated' && !(entry.kind === 'playlist' && entry.playlist.kind !== 'manual')) return false;
      if (tab === 'albums' && entry.kind !== 'album') return false;
      if (tab === 'artists' && entry.kind !== 'artist') return false;
      if (settings.hiRes && entry.kind === 'album' && !entry.album.lossless) return false;
      if (settings.genre && entry.kind === 'album' && !entry.album.genres.includes(settings.genre)) return false;
      return true;
    });
    const playKey = (e: Entry) => (e.kind === 'album' ? e.album.id : e.kind === 'artist' ? e.artist.id : '');
    matches.sort((a, b) => {
      if (layout?.library.pinnedFirst !== false && a.pinned !== b.pinned) return a.pinned ? -1 : 1;
      switch (settings.sort) {
        case 'name': return a.sortName.localeCompare(b.sortName);
        case 'year': return b.year - a.year || a.sortName.localeCompare(b.sortName);
        case 'played': return (plays.get(playKey(b)) ?? 0) - (plays.get(playKey(a)) ?? 0);
        default: return b.savedAt.localeCompare(a.savedAt);
      }
    });
    return matches;
  }, [all, tab, settings, playCounts.data, layout?.library.pinnedFirst]);

  const genres = useMemo(() => [...new Set(items.albums.flatMap((a) => a.genres))].sort(), [items.albums]);
  const loading = query.isLoading || !ready;
  const nothingAtAll = !loading && all.length === 0 && count('track') === 0;

  if (query.isError) {
    return <ErrorState error={query.error} onRetry={() => query.refetch()} title="Library unavailable" />;
  }

  const sortOptions = SORTS.filter((s) => !s.tabs || s.tabs.includes(tab));

  return (
    <div className="space-y-6">
      <PageHeader
        title="Library"
        subtitle="Everything you have saved."
        actions={
          !creating && (
            <div className="flex flex-wrap gap-2">
              {navidromeStatus.data?.enabled && (
                <button type="button" onClick={() => setImporting(true)} className="btn-ghost">
                  <Download size={16} />
                  Import from Navidrome
                </button>
              )}
              <button type="button" onClick={() => setCreating(true)} className="btn-primary">
                <Plus size={16} />
                New playlist
              </button>
            </div>
          )
        }
      />

      {importing && <NavidromeImportDialog onClose={() => setImporting(false)} />}
      {customizing && layout && <CustomizeTabs layout={layout} update={update} onClose={() => setCustomizing(false)} />}

      {creating && (
        <form
          onSubmit={(event) => {
            event.preventDefault();
            if (name.trim()) create.mutate();
          }}
          className="surface flex flex-wrap gap-2 p-3"
        >
          {/* eslint-disable-next-line jsx-a11y/no-autofocus -- the form just opened */}
          <input
            autoFocus
            value={name}
            onChange={(event) => setName(event.target.value)}
            placeholder="Playlist name"
            maxLength={80}
            className="min-w-0 flex-1 rounded-xl border border-white/10 bg-white/[0.04] px-3 py-2 text-sm text-zinc-100 placeholder:text-zinc-600 focus:border-accent-500/50 focus:outline-none"
          />
          <button type="submit" disabled={!name.trim() || create.isPending} className="btn-primary">
            {create.isPending ? <Loader2 size={15} className="animate-spin" /> : 'Create'}
          </button>
          <button type="button" onClick={() => { setCreating(false); setName(''); }} className="btn-ghost">Cancel</button>
          {create.isError && (
            <p className="w-full text-xs text-red-400">{create.error instanceof Error ? create.error.message : 'Could not create that.'}</p>
          )}
        </form>
      )}

      {loading ? (
        <p className="surface p-8 text-sm text-zinc-500">Loading your library…</p>
      ) : nothingAtAll ? (
        <EmptyState
          icon={<Library size={22} />}
          title="Nothing saved yet"
          description="Heart an album or an artist as you browse, or start a playlist — whatever you keep turns up here."
        />
      ) : (
        <>
          {/* Tabs scroll rather than wrap on a phone, so the row stays one line. */}
          <div className="flex items-center gap-2 border-b border-white/5">
            <div role="tablist" className="no-scrollbar scroll-touch -mx-1 flex flex-1 gap-5 overflow-x-auto px-1">
              {tabs.map((key) => (
                <button
                  key={key}
                  role="tab"
                  type="button"
                  aria-selected={tab === key}
                  onClick={() => setTab(key)}
                  className={`shrink-0 border-b-2 py-2.5 text-sm font-semibold transition-colors ${tab === key ? 'border-accent-400 text-zinc-100' : 'border-transparent text-zinc-500 hover:text-zinc-300'}`}
                >
                  {TAB_LABELS[key]}
                </button>
              ))}
            </div>
            <button type="button" onClick={() => setCustomizing(true)} className="btn-ghost shrink-0 !px-3 !py-1.5 !text-xs" disabled={!layout}>
              <Settings2 size={13} />
              <span className="hidden sm:inline">Customize tabs</span>
            </button>
          </div>

          {tab !== 'liked' && (
            <div className="flex flex-wrap items-center gap-2">
              <label className="flex items-center gap-1.5 text-xs text-zinc-500">
                Sort
                <select
                  value={sortOptions.some((s) => s.key === settings.sort) ? settings.sort : 'recent'}
                  onChange={(e) => setSettings({ sort: e.target.value as TabSettings['sort'] })}
                  className="rounded-full border border-white/10 bg-ink-850 px-2.5 py-1 text-xs text-zinc-200"
                >
                  {sortOptions.map((s) => <option key={s.key} value={s.key}>{s.label}</option>)}
                </select>
              </label>
              {(tab === 'albums' || tab === 'all') && (
                <>
                  <button
                    type="button"
                    aria-pressed={settings.hiRes}
                    onClick={() => setSettings({ hiRes: !settings.hiRes })}
                    className={`rounded-full border px-3 py-1 text-xs font-medium ${settings.hiRes ? 'border-accent-500/45 bg-accent-500/20 text-accent-100' : 'border-white/10 text-zinc-400 hover:text-zinc-200'}`}
                  >
                    Lossless only
                  </button>
                  {genres.length > 0 && (
                    <label className="flex items-center gap-1.5 text-xs text-zinc-500">
                      <span className="sr-only">Genre</span>
                      <select
                        value={settings.genre}
                        onChange={(e) => setSettings({ genre: e.target.value })}
                        className="rounded-full border border-white/10 bg-ink-850 px-2.5 py-1 text-xs text-zinc-200"
                      >
                        <option value="">Any genre</option>
                        {genres.map((g) => <option key={g} value={g}>{g}</option>)}
                      </select>
                    </label>
                  )}
                </>
              )}
              <div className="ml-auto flex items-center gap-3">
                {settings.view === 'grid' && (
                  <label className="hidden items-center gap-2 text-xs text-zinc-500 sm:flex">
                    Cover size
                    <input
                      type="range"
                      min={0}
                      max={2}
                      step={1}
                      value={coverSize}
                      onChange={(e) => update((l) => ({ ...l, library: { ...l.library, coverSize: Number(e.target.value) } }))}
                      className="w-24 accent-accent-500"
                    />
                  </label>
                )}
                <div role="group" aria-label="View" className="flex overflow-hidden rounded-lg border border-white/10">
                  {([['grid', LayoutGrid], ['list', List], ['compact', Rows3]] as const).map(([key, Icon]) => (
                    <button
                      key={key}
                      type="button"
                      aria-label={`${key} view`}
                      aria-pressed={settings.view === key}
                      onClick={() => setSettings({ view: key })}
                      className={`flex h-8 w-9 items-center justify-center ${settings.view === key ? 'bg-accent-500/20 text-accent-200' : 'text-zinc-500 hover:text-zinc-300'}`}
                    >
                      <Icon size={15} />
                    </button>
                  ))}
                </div>
              </div>
            </div>
          )}

          {tab === 'liked' ? (
            <LikedList />
          ) : settings.view === 'grid' ? (
            <div className="grid gap-x-4 gap-y-7" style={{ gridTemplateColumns: `repeat(auto-fill, minmax(${GRID_MIN[coverSize] ?? 164}px, 1fr))` }}>
              {tab === 'all' && !settings.hiRes && !settings.genre && <LikedCard count={count('track')} />}
              {visible.map((entry) => (
                <div key={entry.key} className="relative">
                  {entry.pinned && <PinBadge />}
                  {entry.kind === 'playlist' ? <PlaylistCard playlist={entry.playlist} /> : entry.kind === 'album' ? <AlbumCard album={entry.album} /> : <ArtistCard artist={entry.artist} />}
                </div>
              ))}
            </div>
          ) : (
            <ul className={`rounded-2xl border border-white/5 bg-ink-900/40 ${settings.view === 'compact' ? 'divide-y divide-white/[0.04]' : 'divide-y divide-white/5'}`}>
              {visible.map((entry) => <ListRow key={entry.key} entry={entry} compact={settings.view === 'compact'} />)}
            </ul>
          )}

          {tab !== 'liked' && visible.length === 0 && (
            <p className="surface p-8 text-center text-sm text-zinc-500">Nothing here yet.</p>
          )}
        </>
      )}
    </div>
  );
}

function PinBadge() {
  return (
    <span className="absolute left-2 top-2 z-10 flex h-6 w-6 items-center justify-center rounded-full bg-ink-950/80 text-accent-300 ring-1 ring-accent-500/40" title="Pinned">
      <PinIcon size={12} />
    </span>
  );
}

function ListRow({ entry, compact }: { entry: Entry; compact: boolean }) {
  const size = compact ? 'h-8 w-8' : 'h-12 w-12';
  const { to, title, subtitle, cover } =
    entry.kind === 'playlist'
      ? {
          to: `/playlists/${entry.playlist.id}`,
          title: entry.playlist.name,
          subtitle: `Playlist · ${entry.playlist.trackCount} tracks`,
          cover: entry.playlist.coverUrl
            ? <img src={entry.playlist.coverUrl} alt="" className={`${size} shrink-0 rounded-lg object-cover`} />
            : <CoverImage id={entry.playlist.coverId ?? entry.playlist.id} name={entry.playlist.name} size={128} hasCover={Boolean(entry.playlist.coverId)} rounded="rounded-lg" className={`${size} shrink-0`} />,
        }
      : entry.kind === 'album'
        ? {
            to: `/albums/${entry.album.id}`,
            title: entry.album.name,
            subtitle: [entry.album.artistName, entry.album.year].filter(Boolean).join(' · '),
            cover: <CoverImage id={entry.album.id} name={entry.album.name} size={128} hasCover={entry.album.hasCover} rounded="rounded-lg" className={`${size} shrink-0`} />,
          }
        : {
            to: `/artists/${entry.artist.id}`,
            title: entry.artist.name,
            subtitle: `Artist · ${entry.artist.albumCount} albums`,
            cover: <CoverImage id={entry.artist.id} name={entry.artist.name} size={128} hasCover={entry.artist.hasCover} rounded="rounded-full" className={`${size} shrink-0`} />,
          };
  return (
    <li>
      <Link to={to} className={`flex items-center gap-3 px-3 ${compact ? 'py-1.5' : 'py-2'} hover:bg-white/[0.03]`}>
        {cover}
        <span className="min-w-0 flex-1">
          <span className="block truncate text-sm font-semibold text-zinc-100">{title}</span>
          {!compact && <span className="block truncate text-xs text-zinc-500">{subtitle}</span>}
        </span>
        {compact && <span className="hidden truncate text-xs text-zinc-500 sm:block">{subtitle}</span>}
        {entry.pinned && <PinIcon size={13} className="shrink-0 text-accent-300" aria-label="Pinned" />}
      </Link>
    </li>
  );
}

function LikedList() {
  const { items } = useFavorites();
  const tracks = items.tracks;
  if (tracks.length === 0) {
    return <EmptyState icon={<Heart size={22} />} title="No liked songs yet" description="Tap the heart on any track." />;
  }
  return (
    <div>
      <div className="mb-3 flex justify-end">
        <Link to="/library/liked" className="text-xs font-semibold uppercase tracking-widest text-zinc-500 hover:text-accent-300">Open as a page</Link>
      </div>
      <div className="space-y-0.5">
        {tracks.map((t, i) => <TrackRow key={t.id} track={t} tracks={tracks} index={i} />)}
      </div>
    </div>
  );
}

function CustomizeTabs({ layout, update, onClose }: { layout: Layout; update: (c: (l: Layout) => Layout) => void; onClose: () => void }) {
  const tabs = layout.library.tabs.filter((t) => SITE_TABS.includes(t.key));
  const move = (key: LibraryTab, dir: -1 | 1) =>
    update((l) => {
      const list = l.library.tabs;
      const i = list.findIndex((t) => t.key === key);
      // Step over tabs the site doesn't show (Downloads), so a move is visible.
      let j = i + dir;
      while (j >= 0 && j < list.length && !SITE_TABS.includes(list[j]!.key)) j += dir;
      if (i < 0 || j < 0 || j >= list.length) return l;
      [list[i], list[j]] = [list[j]!, list[i]!];
      return l;
    });
  const toggle = (key: LibraryTab) =>
    update((l) => {
      const visibleCount = l.library.tabs.filter((t) => t.visible && SITE_TABS.includes(t.key)).length;
      l.library.tabs = l.library.tabs.map((t) => (t.key === key && !(t.visible && visibleCount <= 1) ? { ...t, visible: !t.visible } : t));
      return l;
    });
  return (
    <Portal>
      <div className="fixed inset-0 z-50 flex items-end justify-center p-0 sm:items-center sm:p-4">
        <div role="presentation" onClick={onClose} className="fixed inset-0 bg-black/70 backdrop-blur-sm animate-fade-in" />
        <div className="surface-dialog relative flex max-h-[90vh] w-full max-w-md flex-col overflow-hidden rounded-b-none sm:rounded-2xl animate-scale-in">
          <header className="flex items-center justify-between border-b border-white/5 px-4 py-3">
            <span className="text-sm font-semibold text-zinc-200">Customize library</span>
            <button type="button" onClick={onClose} aria-label="Close" className="icon-btn h-8 w-8"><X size={16} /></button>
          </header>
          <div className="space-y-4 overflow-y-auto p-4">
            <p className="text-xs text-zinc-500">Reorder and hide tabs, and pick the one Library opens on. The app uses the same tabs.</p>
            <ul className="space-y-1.5">
              {tabs.map((t, i) => (
                <li key={t.key} className={`flex items-center gap-2 rounded-xl border border-white/5 bg-ink-800 px-3 py-2 ${t.visible ? '' : 'opacity-50'}`}>
                  <span className="min-w-0 flex-1 text-sm font-semibold text-zinc-100">{TAB_LABELS[t.key]}</span>
                  <label className="flex items-center gap-1.5 text-xs text-zinc-400">
                    <input type="radio" name="opens-on" checked={layout.library.open === t.key} onChange={() => update((l) => ({ ...l, library: { ...l.library, open: t.key } }))} className="accent-accent-500" />
                    Opens here
                  </label>
                  <button type="button" aria-label="Move up" disabled={i === 0} onClick={() => move(t.key, -1)} className="icon-btn h-8 w-8"><ArrowUp size={14} /></button>
                  <button type="button" aria-label="Move down" disabled={i === tabs.length - 1} onClick={() => move(t.key, 1)} className="icon-btn h-8 w-8"><ArrowDown size={14} /></button>
                  <button type="button" aria-label={t.visible ? 'Hide tab' : 'Show tab'} onClick={() => toggle(t.key)} className="icon-btn h-8 w-8">
                    {t.visible ? <Eye size={14} /> : <EyeOff size={14} />}
                  </button>
                </li>
              ))}
            </ul>
            <label className="flex items-center justify-between gap-3 text-sm text-zinc-200">
              Show pinned items first
              <input
                type="checkbox"
                checked={layout.library.pinnedFirst}
                onChange={(e) => update((l) => ({ ...l, library: { ...l.library, pinnedFirst: e.target.checked } }))}
                className="h-4 w-4 accent-accent-500"
              />
            </label>
          </div>
          <div className="border-t border-white/5 p-3">
            <button type="button" onClick={onClose} className="btn-primary">Done</button>
          </div>
        </div>
      </div>
    </Portal>
  );
}
