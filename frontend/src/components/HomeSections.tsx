import { useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Pause, Play, Plus, X } from 'lucide-react';

import { CoverImage } from './CoverImage';
import { SectionHeader } from './PageHeader';
import { PinPicker, pinIcon } from './PinPicker';
import { api, history, home, playlists, radio, social } from '../lib/api';
import { radioTrack } from '../lib/radio';
import { useAuth } from '../context/AuthContext';
import { usePlayer } from '../context/PlayerContext';
import { usePresence } from '../context/PresenceContext';
import { useFavorites } from '../context/FavoritesContext';
import { useDragScroll } from '../hooks/useDragScroll';
import { useLayout } from '../hooks/useLayout';
import type { HomeSection, HomeSectionType, Pin, SectionSize, SectionView, Track } from '../lib/types';

export const SECTION_TITLES: Record<HomeSectionType, string> = {
  resume: 'Resume',
  tiles: 'Quick tiles',
  pinned: 'Pinned',
  friends: 'Friends listening',
  recent: 'Recently added',
  jump: 'Jump back in',
  wrapped: 'Made from your listening',
  rediscover: 'Rediscover',
  onthisday: 'On this day',
  top: 'Top this week',
  genre: 'Genre spotlight',
  random: 'From the vault',
  artists: 'Favourite artists',
  radio: 'Radio stations',
};

export const SECTION_BLURBS: Record<HomeSectionType, string> = {
  resume: 'Pick up where you left off',
  tiles: 'Shortcuts you choose',
  pinned: 'Albums, playlists and artists you pin',
  friends: "What your friends are playing",
  recent: 'New in the archive',
  jump: 'Your last plays',
  wrapped: 'Playlists built from your plays',
  rediscover: "Loved once, not played lately",
  onthisday: 'What you played a year ago',
  top: 'Your most played albums',
  genre: 'Pick a genre: "More jazz"',
  random: 'A fresh shuffle each visit',
  artists: 'From your hearts',
  radio: 'Your saved stations',
};

export function sectionTitle(s: HomeSection) {
  return s.type === 'genre' && s.genre ? `More ${s.genre}` : SECTION_TITLES[s.type];
}

// ------------------------------------------------------------------ entries

/** One thing a section shows, whatever it is. */
export interface Entry {
  key: string;
  title: string;
  subtitle?: string;
  to?: string;
  onPlay?: () => void;
  coverId?: string | null;
  src?: string | null;
  hasCover?: boolean;
  round?: boolean;
  icon?: ReactNode;
}

const ROW_WIDTH: Record<SectionSize, number> = { s: 120, m: 160, l: 208 };
const GRID_MIN: Record<SectionSize, number> = { s: 104, m: 148, l: 200 };

function EntryCover({ e, className }: { e: Entry; className: string }) {
  if (e.icon) {
    return (
      <div className={`flex items-center justify-center bg-gradient-to-br from-accent-500/70 to-ink-800 text-white ${e.round ? 'rounded-full' : 'rounded-xl'} ${className}`}>
        {e.icon}
      </div>
    );
  }
  return (
    <CoverImage
      id={e.coverId ?? e.key}
      name={e.title}
      src={e.src ?? null}
      hasCover={e.hasCover ?? Boolean(e.coverId)}
      rounded={e.round ? 'rounded-full' : 'rounded-xl'}
      className={className}
    />
  );
}

function EntryLink({ e, children, className }: { e: Entry; children: ReactNode; className: string }) {
  if (e.to) return <Link to={e.to} className={className}>{children}</Link>;
  return (
    <button type="button" onClick={e.onPlay} className={`${className} text-left`}>
      {children}
    </button>
  );
}

export function EntryCollection({ entries, view, size }: { entries: Entry[]; view: SectionView; size: SectionSize }) {
  const drag = useDragScroll<HTMLDivElement>();
  if (view === 'list') {
    return (
      <ul className="divide-y divide-white/5 rounded-2xl border border-white/5 bg-ink-900/40">
        {entries.map((e) => (
          <li key={e.key} className="flex items-center gap-3 px-3 py-2">
            <EntryLink e={e} className="flex min-w-0 flex-1 items-center gap-3">
              <EntryCover e={e} className={size === 'l' ? 'h-14 w-14 shrink-0' : size === 's' ? 'h-9 w-9 shrink-0' : 'h-11 w-11 shrink-0'} />
              <span className="min-w-0">
                <span className="block truncate text-sm font-semibold text-zinc-100">{e.title}</span>
                {e.subtitle && <span className="block truncate text-xs text-zinc-500">{e.subtitle}</span>}
              </span>
            </EntryLink>
            {e.onPlay && e.to && (
              <button type="button" onClick={e.onPlay} aria-label={`Play ${e.title}`} className="icon-btn h-9 w-9"><Play size={16} /></button>
            )}
          </li>
        ))}
      </ul>
    );
  }
  const card = (e: Entry) => (
    <div className="group relative">
      <EntryLink e={e} className="block">
        <EntryCover e={e} className="aspect-square w-full transition-transform duration-300 ease-vault group-hover:scale-[1.02]" />
        <span className="mt-2 block truncate text-sm font-semibold text-zinc-100">{e.title}</span>
        {e.subtitle && <span className="block truncate text-xs text-zinc-500">{e.subtitle}</span>}
      </EntryLink>
      {e.onPlay && e.to && (
        <button
          type="button"
          onClick={e.onPlay}
          aria-label={`Play ${e.title}`}
          className="absolute right-2 top-[calc(100%-5.5rem)] flex h-10 w-10 items-center justify-center rounded-full bg-accent-500 text-white opacity-0 shadow-glow transition-opacity group-hover:opacity-100 focus-visible:opacity-100"
        >
          <Play size={16} className="fill-current" />
        </button>
      )}
    </div>
  );
  if (view === 'grid') {
    return (
      <div className="grid gap-x-4 gap-y-6" style={{ gridTemplateColumns: `repeat(auto-fill, minmax(${GRID_MIN[size]}px, 1fr))` }}>
        {entries.map((e) => <div key={e.key}>{card(e)}</div>)}
      </div>
    );
  }
  return (
    <div ref={drag} className="no-scrollbar scroll-touch -mx-1 flex cursor-grab gap-4 overflow-x-auto px-1 pb-1">
      {entries.map((e) => (
        <div key={e.key} className="shrink-0" style={{ width: ROW_WIDTH[size] }}>{card(e)}</div>
      ))}
    </div>
  );
}

export function pinTarget(p: Pin): string {
  switch (p.kind) {
    case 'album': return `/albums/${encodeURIComponent(p.id)}`;
    case 'playlist': return `/playlists/${encodeURIComponent(p.id)}`;
    case 'artist': return `/artists/${encodeURIComponent(p.id)}`;
    case 'genre': return `/albums?genre=${encodeURIComponent(p.id)}`;
    case 'liked': return '/library/liked';
    case 'recap': return '/recap';
    case 'radio': return '/radio';
    default: return '/library';
  }
}

/**
 * A pin only keeps a playlist's id and name, so its cover comes from the
 * member's playlists: an uploaded cover, else the collage id the server
 * picked. Playlists they no longer have fall back to the icon.
 */
export function usePlaylistCovers() {
  const { user } = useAuth();
  const lists = useQuery({ queryKey: ['playlists'], queryFn: () => playlists.list(), enabled: Boolean(user), staleTime: 60_000 });
  return new Map((lists.data?.playlists ?? []).map((pl) => [pl.id, { url: pl.coverUrl, coverId: pl.coverId ?? null }]));
}

export function pinEntry(p: Pin, covers?: Map<string, { url: string | null; coverId: string | null }>): Entry {
  const art = p.kind === 'album' || p.kind === 'artist';
  const list = p.kind === 'playlist' ? covers?.get(p.id) : undefined;
  const hasListCover = Boolean(list && (list.url || list.coverId));
  return {
    key: `${p.kind}:${p.id}`,
    title: p.name,
    subtitle: p.subtitle || undefined,
    to: pinTarget(p),
    coverId: art ? p.id : list?.coverId ?? null,
    src: list?.url ?? null,
    hasCover: art || hasListCover,
    round: p.kind === 'artist',
    icon: art || hasListCover ? undefined : pinIcon(p.kind, 28),
  };
}

// ------------------------------------------------------------------ sections

const albumEntry = (a: { id: string; name: string; artistName: string; year: number | null; hasCover: boolean }): Entry => ({
  key: a.id,
  title: a.name || 'Untitled',
  subtitle: [a.artistName, a.year].filter(Boolean).join(' · '),
  to: `/albums/${encodeURIComponent(a.id)}`,
  coverId: a.id,
  hasCover: a.hasCover,
});

function useAlbumPlayer() {
  const { playTracks } = usePlayer();
  return async (albumId: string) => {
    const detail = await api.album(albumId);
    if (detail.tracks.length) playTracks(detail.tracks, 0);
  };
}

function trackEntries(tracks: Track[], play: (tracks: Track[], i: number) => void, subtitle?: (t: Track, i: number) => string): Entry[] {
  return tracks.map((t, i) => ({
    key: `${t.id}-${i}`,
    title: t.title || 'Untitled',
    subtitle: subtitle ? subtitle(t, i) : t.artist,
    onPlay: () => play(tracks, i),
    coverId: t.coverId ?? t.albumId,
    hasCover: true,
  }));
}

/** The data behind one section, as entries. `null` = still loading. */
function useSectionEntries(s: HomeSection): Entry[] | null {
  const { user } = useAuth();
  const { playTracks } = usePlayer();
  const playAlbum = useAlbumPlayer();
  const { items } = useFavorites();
  const { statuses } = usePresence();
  const { layout } = useLayout();
  const covers = usePlaylistCovers();
  const on = (type: HomeSectionType) => s.type === type && Boolean(user);
  const stale = { staleTime: 60_000 };

  const recent = useQuery({ queryKey: ['recent', s.count], queryFn: () => api.recent(s.count), enabled: on('recent'), ...stale });
  const jump = useQuery({ queryKey: ['history', 'recent', s.count], queryFn: () => history.recent(s.count), enabled: on('jump'), staleTime: 30_000 });
  const wrapped = useQuery({ queryKey: ['wrapped'], queryFn: () => playlists.wrapped(), enabled: on('wrapped'), ...stale });
  const redis = useQuery({ queryKey: ['home', 'rediscover', s.count], queryFn: () => home.rediscover(s.count), enabled: on('rediscover'), ...stale });
  const otd = useQuery({ queryKey: ['home', 'otd', s.count], queryFn: () => home.onThisDay(s.count), enabled: on('onthisday'), ...stale });
  const top = useQuery({ queryKey: ['history', 'top', 'album', 'week', s.count], queryFn: () => history.top('album', 'week', s.count), enabled: on('top'), ...stale });
  const genre = useQuery({ queryKey: ['albums', 'genre', s.genre, s.count], queryFn: () => api.albums({ genre: s.genre, sort: 'random', limit: s.count }), enabled: on('genre') && Boolean(s.genre), ...stale });
  const random = useQuery({ queryKey: ['albums', 'random-home', s.count], queryFn: () => api.albums({ sort: 'random', limit: s.count }), enabled: on('random'), staleTime: Infinity });
  const stations = useQuery({ queryKey: ['radio'], queryFn: () => radio.list(), enabled: on('radio'), ...stale });
  const friends = useQuery({ queryKey: ['friends'], queryFn: () => social.friends(), enabled: on('friends'), staleTime: 30_000 });

  switch (s.type) {
    case 'pinned':
      return (layout?.pins ?? []).slice(0, s.count).map((p) => pinEntry(p, covers));
    case 'recent':
      return recent.data ? recent.data.map((a) => ({ ...albumEntry(a), onPlay: () => void playAlbum(a.id) })) : null;
    case 'random':
      return random.data ? random.data.items.map((a) => ({ ...albumEntry(a), onPlay: () => void playAlbum(a.id) })) : null;
    case 'genre':
      if (!s.genre) return [];
      return genre.data ? genre.data.items.map((a) => ({ ...albumEntry(a), onPlay: () => void playAlbum(a.id) })) : null;
    case 'rediscover':
      return redis.data ? redis.data.albums.map((a) => ({ ...albumEntry(a), onPlay: () => void playAlbum(a.id) })) : null;
    case 'top':
      return top.data
        ? top.data.entries.map((e) => ({
            key: e.key,
            title: e.name,
            subtitle: `${e.subtitle ?? ''}${e.subtitle ? ' · ' : ''}${e.plays} plays`,
            to: `/albums/${encodeURIComponent(e.albumId ?? e.key)}`,
            coverId: e.albumId ?? e.key,
            hasCover: true,
            onPlay: () => void playAlbum(e.albumId ?? e.key),
          }))
        : null;
    case 'jump': {
      if (!jump.data) return null;
      const plays = jump.data.plays as (typeof jump.data.plays[number] & { track?: Track | null })[];
      const playable = plays.map((p) => p.track).filter((t): t is Track => Boolean(t));
      return trackEntries(playable, playTracks);
    }
    case 'onthisday':
      return otd.data
        ? trackEntries(otd.data.plays.map((p) => p.track), playTracks, (t, i) => `${t.artist} · ${new Date(otd.data?.plays[i]?.playedAt ?? '').toLocaleDateString()}`)
        : null;
    case 'wrapped':
      return wrapped.data
        ? wrapped.data.wrapped.map((w) => ({
            key: w.playlist.id,
            title: w.playlist.name,
            subtitle: `${w.playlist.trackCount} tracks`,
            to: `/playlists/${encodeURIComponent(w.playlist.id)}`,
            src: w.playlist.coverUrl,
            coverId: w.playlist.coverId ?? null,
            hasCover: Boolean(w.playlist.coverUrl || w.playlist.coverId),
          }))
        : null;
    case 'artists':
      return items.artists.slice(0, s.count).map((a) => ({
        key: a.id,
        title: a.name,
        subtitle: `${a.albumCount} albums`,
        to: `/artists/${encodeURIComponent(a.id)}`,
        coverId: a.id,
        hasCover: a.hasCover,
        round: true,
      }));
    case 'radio':
      return stations.data
        ? stations.data.stations.filter((st) => !st.disabled).slice(0, s.count).map((st) => ({
            key: st.id,
            title: st.name,
            subtitle: [st.country, st.codec?.toUpperCase()].filter(Boolean).join(' · '),
            src: st.coverUrl ?? st.faviconUrl,
            coverId: null,
            hasCover: Boolean(st.coverUrl ?? st.faviconUrl),
            onPlay: () => playTracks([radioTrack(st)], 0),
          }))
        : null;
    case 'friends':
      if (!friends.data) return null;
      return friends.data.friends
        .map((f) => ({ f, now: statuses[f.id] ?? f.listeningNow ?? null }))
        .filter((x) => x.now && x.now.trackId)
        .slice(0, s.count)
        .map(({ f, now }) => ({
          key: f.id,
          title: f.displayName || f.username,
          subtitle: now ? `${now.title} · ${now.artist}` : '',
          to: `/u/${encodeURIComponent(f.username)}`,
          coverId: now?.coverId ?? now?.albumId ?? null,
          hasCover: Boolean(now?.coverId ?? now?.albumId),
        }));
    default:
      return [];
  }
}

// ------------------------------------------------------------------ special sections

function ResumeCard() {
  const { current, isPlaying, toggle, playTracks } = usePlayer();
  const last = useQuery({ queryKey: ['history', 'recent', 1], queryFn: () => history.recent(1), enabled: !current, staleTime: 30_000 });
  const lastTrack = (last.data?.plays[0] as { track?: Track | null } | undefined)?.track ?? null;
  const track = current ?? lastTrack;
  if (!track) return null;
  return (
    <div className="flex items-center gap-4 rounded-2xl border border-white/5 bg-ink-850/70 p-3 shadow-card">
      <CoverImage id={track.coverId ?? track.albumId} name={track.album} size={128} className="h-14 w-14 shrink-0" />
      <div className="min-w-0 flex-1">
        <p className="text-[11px] font-semibold uppercase tracking-[0.12em] text-accent-300">{current ? (isPlaying ? 'Now playing' : 'Paused') : 'Pick up where you left off'}</p>
        <p className="truncate text-sm font-semibold text-zinc-100">{track.title}</p>
        <p className="truncate text-xs text-zinc-500">{track.artist}</p>
      </div>
      <button
        type="button"
        onClick={() => (current ? toggle() : playTracks([track], 0))}
        aria-label={current && isPlaying ? 'Pause' : 'Play'}
        className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-white text-ink-950 transition-transform active:scale-95"
      >
        {current && isPlaying ? <Pause size={18} className="fill-current" /> : <Play size={18} className="ml-0.5 fill-current" />}
      </button>
    </div>
  );
}

function Tiles({ editing }: { editing: boolean }) {
  const { layout, update } = useLayout();
  const covers = usePlaylistCovers();
  const [picking, setPicking] = useState(false);
  if (!layout) return null;
  // Downloads only exist in the app; the site skips that tile.
  const tiles = layout.home.tiles.filter((t) => t.kind !== 'downloads');
  const toggle = (p: Pin) =>
    update((l) => {
      const has = l.home.tiles.some((t) => t.kind === p.kind && t.id === p.id);
      l.home.tiles = has ? l.home.tiles.filter((t) => !(t.kind === p.kind && t.id === p.id)) : [...l.home.tiles, p].slice(0, 8);
      return l;
    });
  return (
    <>
      <div className="grid grid-cols-2 gap-2 sm:grid-cols-3 lg:grid-cols-4">
        {tiles.map((t) => {
          const e = pinEntry(t, covers);
          return (
            <div key={e.key} className="relative">
              <Link to={pinTarget(t)} className="flex h-14 items-center gap-3 overflow-hidden rounded-xl border border-white/5 bg-ink-800/80 pr-3 transition-colors hover:bg-ink-750">
                <EntryCover e={{ ...e, icon: e.icon && pinIcon(t.kind, 20) }} className="h-14 w-14 shrink-0 !rounded-none" />
                <span className="truncate text-sm font-semibold text-zinc-100">{t.name}</span>
              </Link>
              {editing && (
                <button type="button" onClick={() => toggle(t)} aria-label={`Remove ${t.name}`} className="absolute -right-1.5 -top-1.5 flex h-6 w-6 items-center justify-center rounded-full bg-ink-700 text-zinc-300 ring-1 ring-white/10 hover:bg-red-500/80">
                  <X size={13} />
                </button>
              )}
            </div>
          );
        })}
        {editing && layout.home.tiles.length < 8 && (
          <button type="button" onClick={() => setPicking(true)} className="flex h-14 items-center justify-center gap-2 rounded-xl border border-dashed border-accent-500/50 text-sm font-semibold text-accent-300 hover:bg-accent-500/10">
            <Plus size={15} /> Pin something
          </button>
        )}
      </div>
      {picking && <PinPicker title="Quick tiles" selected={layout.home.tiles} onToggle={toggle} onClose={() => setPicking(false)} allowFixed />}
    </>
  );
}

// ------------------------------------------------------------------ one section

export function HomeSectionView({ section, editing }: { section: HomeSection; editing: boolean }) {
  const entries = useSectionEntries(section);
  const [picking, setPicking] = useState(false);
  const { layout, togglePin } = useLayout();

  if (section.type === 'resume') return <ResumeCard />;
  if (section.type === 'tiles') return <Tiles editing={editing} />;

  const title = sectionTitle(section);
  const empty = entries !== null && entries.length === 0;
  // Outside edit mode an empty section simply isn't there — no scaffolding.
  if (empty && !editing) return null;

  return (
    <section>
      {!editing && <SectionHeader title={title} />}
      {entries === null ? (
        <div className="flex gap-4">
          {Array.from({ length: 4 }, (_, i) => <div key={i} className="skeleton aspect-square w-36 rounded-xl" />)}
        </div>
      ) : empty ? (
        <p className="rounded-2xl border border-dashed border-white/10 p-5 text-sm text-zinc-500">
          {section.type === 'pinned'
            ? 'Nothing pinned yet. Use the pin on any album, playlist or artist, or choose below.'
            : section.type === 'genre'
              ? 'Pick a genre for this section.'
              : 'Nothing to show here yet.'}
        </p>
      ) : (
        <EntryCollection entries={entries} view={section.view} size={section.size} />
      )}
      {editing && section.type === 'pinned' && layout && (
        <>
          <button type="button" onClick={() => setPicking(true)} className="btn-ghost mt-3 !py-1.5 !text-xs">Choose what's pinned</button>
          {picking && <PinPicker title="Pinned" selected={layout.pins} onToggle={togglePin} onClose={() => setPicking(false)} />}
        </>
      )}
    </section>
  );
}
