import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ArrowLeft, BookOpen, Download, ListPlus, Play, Shuffle } from 'lucide-react';

import { CoverImage } from '../components/CoverImage';
import { FavoriteButton } from '../components/FavoriteButton';
import { PinButton } from '../components/PinButton';
import { ShareButton } from '../components/ShareDialog';
import { TrackRow } from '../components/TrackRow';
import { TrackFilter, matchesFilter } from '../components/TrackFilter';
import { ErrorState, TrackListSkeleton } from '../components/states';
import { mediaUrl } from '../lib/api';
import { useAlbum } from '../hooks/useLibrary';
import { usePlayer } from '../context/PlayerContext';
import { formatBytes, formatRuntime, isHiRes, qualityLabel } from '../lib/format';
import type { Track } from '../lib/types';

/** Album detail: hero header + full track list grouped by disc. */
export function AlbumPage() {
  const { id } = useParams<{ id: string }>();
  const query = useAlbum(id);
  // The song search belongs to one page: moving to another one starts empty.
  const [search, setSearch] = useState({ id, text: '' });
  const filter = search.id === id ? search.text : '';
  const setFilter = (text: string) => setSearch({ id, text });
  const { playTracks, enqueue, toggleShuffle, shuffle } = usePlayer();

  if (query.isError) {
    return <ErrorState error={query.error} onRetry={() => query.refetch()} title="Album unavailable" />;
  }

  if (query.isLoading || !query.data) {
    return (
      <div className="space-y-8">
        <div className="flex flex-col gap-6 sm:flex-row">
          <div className="skeleton aspect-square w-full max-w-[240px] rounded-2xl" />
          <div className="flex-1 space-y-3 pt-2">
            <div className="skeleton h-4 w-24 rounded" />
            <div className="skeleton h-9 w-2/3 rounded" />
            <div className="skeleton h-4 w-1/3 rounded" />
          </div>
        </div>
        <TrackListSkeleton />
      </div>
    );
  }

  const { album, tracks } = query.data;
  const totalSize = tracks.reduce((sum, track) => sum + track.size, 0);
  const hiRes = tracks.some(isHiRes);

  const shown = filter ? tracks.filter((t) => matchesFilter(filter, t.title, t.artist, t.album)) : tracks;

  // Group by disc so multi-disc releases read correctly.
  const discs = new Map<number, Track[]>();
  for (const track of shown) {
    const disc = track.discNo ?? 1;
    const list = discs.get(disc);
    if (list) list.push(track);
    else discs.set(disc, [track]);
  }
  const multiDisc = discs.size > 1 && !filter;

  /**
   * The header's icon buttons.
   *
   * A touch smaller and tighter on a phone than the 40px default, which is
   * what gets "Play" and the five icons onto one line at 360px instead of
   * wrapping onto two. 36px is still comfortably over the 24px minimum
   * touch target, and they go back to full size as soon as there is room.
   */
  const action = 'icon-btn h-9 w-9 sm:h-10 sm:w-10';

  return (
    <div className="space-y-8">
      <Link
        to={`/artists/${album.artistId}`}
        className="inline-flex items-center gap-1.5 text-xs font-medium text-zinc-500 transition-colors hover:text-zinc-300"
      >
        <ArrowLeft size={14} />
        {album.artistName}
      </Link>

      {/* ------------------------------ header ---------------------------- */}
      <header className="flex flex-col gap-6 sm:flex-row sm:items-end animate-fade-up">
        <CoverImage
          id={album.id}
          name={album.name}
          hasCover={album.hasCover}
          size={640}
          eager
          rounded="rounded-2xl"
          className="aspect-square w-full max-w-[240px] shadow-lift"
        />

        <div className="min-w-0 flex-1 space-y-3">
          <div className="flex flex-wrap items-center gap-2">
            <span className="pill pill-accent">Album</span>
            {hiRes && <span className="pill border-amber-400/30 bg-amber-400/10 text-amber-300">Hi-Res</span>}
            {album.lossless && !hiRes && (
              <span className="pill border-emerald-400/30 bg-emerald-400/10 text-emerald-300">Lossless</span>
            )}
            {album.formats.map((format) => (
              <span key={format} className="pill">
                {format}
              </span>
            ))}
          </div>

          <h1 className="text-balance text-3xl font-extrabold leading-tight tracking-tight text-white sm:text-4xl">
            {album.name}
          </h1>

          <p className="text-sm text-zinc-400">
            <Link to={`/artists/${album.artistId}`} className="font-medium text-zinc-200 hover:underline">
              {album.artistName}
            </Link>
            {album.year ? ` · ${album.year}` : ''} · {album.trackCount} tracks ·{' '}
            {formatRuntime(album.duration)} · {formatBytes(totalSize)}
          </p>

          {album.genres.length > 0 && (
            <p className="text-xs text-zinc-600">{album.genres.join(' · ')}</p>
          )}

          <div className="flex flex-wrap items-center gap-1.5 pt-1 sm:gap-2">
            <button type="button" onClick={() => playTracks(tracks, 0)} className="btn-primary">
              <Play size={16} className="fill-current" />
              {/* Just "Play": the album's name is the heading directly above
                  the button, so the word only takes up room. */}
              Play
            </button>
            {/*
              Everything but "Play album" is icon-only, so the whole row fits
              on one line on a phone instead of wrapping onto three. Each keeps
              its name in the tooltip and in `aria-label`, which is where a
              screen reader was reading it from anyway.
            */}
            <button
              type="button"
              onClick={() => {
                if (!shuffle) toggleShuffle();
                playTracks(tracks, Math.floor(Math.random() * tracks.length));
              }}
              title="Shuffle"
              aria-label={`Shuffle ${album.name}`}
              className={action}
            >
              <Shuffle size={17} />
            </button>
            <button
              type="button"
              onClick={() => enqueue(tracks, 'end')}
              title="Add to queue"
              aria-label={`Add ${album.name} to the queue`}
              className={action}
            >
              <ListPlus size={17} />
            </button>
            {/* The size stays in the tooltip — a lossless album is often over a
                gigabyte, and finding that out after starting the download is
                too late. It is also in the line above this row, so dropping it
                from the button costs nothing. */}
            <a
              href={mediaUrl.downloadAlbum(album.id)}
              download
              className={action}
              title={`Download all ${tracks.length} tracks as one .zip · ${formatBytes(totalSize)}`}
              aria-label={`Download ${album.name}, ${formatBytes(totalSize)}`}
            >
              <Download size={17} />
            </a>
            {/* Digital booklets shipped with the release — Qobuz's liner notes,
                for anyone whose rips already carry the PDF. */}
            {album.booklets?.map((booklet, index) => (
              <a
                key={booklet}
                href={mediaUrl.booklet(album.id, index)}
                target="_blank"
                rel="noreferrer"
                title={album.booklets!.length > 1 ? `Booklet ${index + 1}` : 'Booklet'}
                aria-label={
                  album.booklets!.length > 1
                    ? `Open booklet ${index + 1} for ${album.name}`
                    : `Open the booklet for ${album.name}`
                }
                className={`${action} gap-0.5`}
              >
                <BookOpen size={17} />
                {/* Several booklets would otherwise be identical icons, so the
                    number stays visible where there is more than one. */}
                {album.booklets!.length > 1 && (
                  <span className="text-[10px] font-semibold tabular-nums">{index + 1}</span>
                )}
              </a>
            ))}
            <FavoriteButton kind="album" id={album.id} label={album.name} className={action} size={17} />
            <PinButton pin={{ kind: 'album', id: album.id, name: album.name, subtitle: album.artistName }} className={action} />
            <ShareButton
              attachment={{
                kind: 'album',
                id: album.id,
                name: album.name,
                subtitle: album.artistName,
              }}
              className={action}
              label=""
              size={17}
            />
          </div>
        </div>
      </header>

      {/* ---------------------------- track list -------------------------- */}
      {tracks.length > 1 && <TrackFilter value={filter} onChange={setFilter} placeholder="Search this album" />}
      <section className="surface p-1.5">
        {filter && shown.length === 0 && (
          <p className="px-4 py-8 text-center text-sm text-zinc-500">No songs match “{filter.trim()}”.</p>
        )}
        {[...discs.entries()]
          .sort((a, b) => a[0] - b[0])
          .map(([disc, discTracks]) => (
            <div key={disc}>
              {multiDisc && (
                <h2 className="px-3 pb-1 pt-4 text-[10px] font-bold uppercase tracking-[0.18em] text-zinc-600">
                  Disc {disc}
                </h2>
              )}
              <div className="divide-y divide-white/[0.03]">
                {discTracks.map((track) => (
                  <TrackRow
                    key={track.id}
                    track={track}
                    tracks={tracks}
                    index={tracks.indexOf(track)}
                    variant="album"
                  />
                ))}
              </div>
            </div>
          ))}
      </section>

      {/* Per-file details: the collection's technical fingerprint. */}
      <section className="surface overflow-hidden">
        <h2 className="border-b border-white/5 px-4 py-3 text-[10px] font-bold uppercase tracking-[0.18em] text-zinc-500">
          Files
        </h2>
        <div className="overflow-x-auto">
          <table className="w-full min-w-[640px] text-left text-xs">
            <thead className="text-zinc-600">
              <tr className="border-b border-white/5">
                <th className="px-4 py-2.5 font-medium">Track</th>
                <th className="px-4 py-2.5 font-medium">Format</th>
                <th className="px-4 py-2.5 font-medium">Bitrate</th>
                <th className="px-4 py-2.5 font-medium">Size</th>
                <th className="px-4 py-2.5 font-medium" />
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.03] text-zinc-400">
              {tracks.map((track) => (
                <tr key={track.id} className="transition-colors hover:bg-white/[0.02]">
                  <td className="max-w-xs truncate px-4 py-2.5 text-zinc-300">{track.title}</td>
                  <td className="px-4 py-2.5 font-mono">{qualityLabel(track)}</td>
                  <td className="px-4 py-2.5 tabular-nums">
                    {track.bitrate ? `${Math.round(track.bitrate / 1000)} kbps` : '—'}
                  </td>
                  <td className="px-4 py-2.5 tabular-nums">{formatBytes(track.size)}</td>
                  <td className="px-4 py-2.5 text-right">
                    <a
                      href={mediaUrl.download(track.id)}
                      download
                      aria-label={`Download ${track.title}`}
                      className="inline-flex items-center gap-1 text-zinc-500 transition-colors hover:text-accent-300"
                    >
                      <Download size={13} />
                    </a>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
