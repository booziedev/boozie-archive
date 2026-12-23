import { useEffect } from 'react';
import { X } from 'lucide-react';

import { useLinerNotes } from '../hooks/useLinerNotes';
import { useLyrics } from '../hooks/useLibrary';
import { formatBytes, formatDuration, qualityLabel } from '../lib/format';
import { Portal } from './Portal';
import type { Credits, LinerNotesSource, RelationKind, SongRelation, Track } from '../lib/types';

/** Credit fields in the order a sleeve would print them. */
const CREDIT_ORDER: { key: keyof Credits; label: string }[] = [
  { key: 'composer', label: 'Composer' },
  { key: 'writer', label: 'Writer' },
  { key: 'lyricist', label: 'Lyricist' },
  { key: 'producer', label: 'Producer' },
  { key: 'engineer', label: 'Engineer' },
  { key: 'conductor', label: 'Conductor' },
  { key: 'remixer', label: 'Remixer' },
  { key: 'label', label: 'Label' },
  { key: 'catalogNumber', label: 'Catalogue' },
];

/** Songs this one is tied to, in the order a sleeve would print them. */
const RELATION_ORDER: { kind: RelationKind; label: string }[] = [
  { kind: 'samples', label: 'Samples' },
  { kind: 'interpolates', label: 'Interpolates' },
  { kind: 'sampledIn', label: 'Sampled in' },
  { kind: 'coverOf', label: 'Cover of' },
  { kind: 'coveredBy', label: 'Covered by' },
  { kind: 'remixOf', label: 'Remix of' },
  { kind: 'remixedBy', label: 'Remixed by' },
];

const SOURCE_NAMES: Record<LinerNotesSource, string> = {
  tags: 'file tags',
  musicbrainz: 'MusicBrainz',
  genius: 'Genius',
};

/** "file tags, MusicBrainz and Genius" */
function sourceLine(sources: LinerNotesSource[]): string {
  const names = sources.map((source) => SOURCE_NAMES[source]);
  const last = names.pop() ?? '';
  return names.length > 0 ? `${names.join(', ')} and ${last}` : last;
}

/** A cover nearly always shares the song's title, so only the artist is worth saying. */
function relationText({ kind, title, artist }: SongRelation): string {
  if (kind === 'coveredBy' && artist) return artist;
  return artist ? `${title}, ${artist}` : title;
}

function Row({ label, value }: { label: string; value: React.ReactNode }) {
  return (
    <div className="grid grid-cols-[6.5rem_1fr] gap-3 py-1.5">
      <dt className="text-[10px] font-bold uppercase tracking-[0.16em] text-zinc-600">{label}</dt>
      <dd className="min-w-0 text-sm text-zinc-300">{value}</dd>
    </div>
  );
}

/**
 * Everything the file says about a track — *Tidal credits*, plus lyrics and
 * the technical detail that was previously buried in a tooltip. Credits the
 * tags leave empty, and songs this one samples or covers, come from the
 * server's liner notes.
 *
 * Only sections with something in them are drawn: a track with no credits
 * shows no empty "Credits" heading, because a blank field reads as missing
 * data rather than as an untagged file.
 */
export function TrackDetails({ track, onClose }: { track: Track; onClose: () => void }) {
  // Lyrics are a separate request: they can be long, and most tracks have none.
  const lyricsQuery = useLyrics(track.id);
  // So are the online credits. The tags are drawn at once; these follow.
  const online = useLinerNotes(track, true).data;

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose();
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [onClose]);

  // The server only sends fields the tags leave empty, but the file still has
  // the last word if the two ever disagree.
  const credits = { ...online?.credits, ...track.credits };
  const creditRows = CREDIT_ORDER.filter(({ key }) => (credits[key]?.length ?? 0) > 0);
  const relationRows = RELATION_ORDER.map(({ kind, label }) => ({
    label,
    songs: (online?.relations ?? []).filter((relation) => relation.kind === kind),
  })).filter(({ songs }) => songs.length > 0);
  const lyrics = lyricsQuery.data;

  return (
    <Portal>
      <div className="fixed inset-0 z-50 flex items-end justify-center p-0 sm:items-center sm:p-4">
        <div
          role="presentation"
          onClick={onClose}
          /* `fixed`, not `absolute`: the root has `sm:p-4`, so an absolutely
             positioned backdrop resolves against its padding box and leaves a
             16px frame of undimmed page around the dialog. */
          className="fixed inset-0 bg-black/70 backdrop-blur-sm animate-fade-in"
        />

        <div className="surface-dialog relative flex max-h-[85dvh] w-full max-w-lg flex-col overflow-hidden rounded-b-none sm:rounded-2xl animate-scale-in">
          <header className="flex items-start justify-between gap-3 border-b border-white/5 px-4 py-3">
            <span className="min-w-0">
              <span className="block truncate text-sm font-semibold text-zinc-100">{track.title}</span>
              <span className="block truncate text-xs text-zinc-500">{track.artist}</span>
            </span>
            <button type="button" onClick={onClose} aria-label="Close" className="icon-btn h-8 w-8 shrink-0">
              <X size={16} />
            </button>
          </header>

          <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain px-4 py-3">
            {(creditRows.length > 0 || relationRows.length > 0) && (
              <section className="pb-2">
                <h3 className="pb-1 text-[10px] font-bold uppercase tracking-[0.18em] text-accent-300">
                  Credits
                </h3>
                <dl className="divide-y divide-white/[0.03]">
                  {creditRows.map(({ key, label }) => (
                    <Row key={key} label={label} value={credits[key]!.join(', ')} />
                  ))}
                  {relationRows.map(({ label, songs }) => (
                    <Row
                      key={label}
                      label={label}
                      value={songs.map((song, i) => (
                        <span key={i} className="block">
                          {relationText(song)}
                        </span>
                      ))}
                    />
                  ))}
                </dl>
                {online && online.sources.length > 0 && (
                  <p className="pb-1 pt-2 text-xs text-zinc-500">From {sourceLine(online.sources)}</p>
                )}
              </section>
            )}

            <section className="border-t border-white/5 pt-2">
              <h3 className="pb-1 text-[10px] font-bold uppercase tracking-[0.18em] text-accent-300">
                File
              </h3>
              <dl className="divide-y divide-white/[0.03]">
                <Row label="Quality" value={qualityLabel(track)} />
                {track.bpm !== undefined && <Row label="Tempo" value={`${track.bpm} BPM`} />}
                {track.key && <Row label="Key" value={track.key} />}
                {track.mood && <Row label="Mood" value={track.mood} />}
                {track.work && <Row label="Work" value={track.work} />}
                {track.movement && <Row label="Movement" value={track.movement} />}
                <Row label="Length" value={formatDuration(track.duration)} />
                <Row label="Size" value={formatBytes(track.size)} />
                {track.replayGain?.trackGainDb !== undefined && (
                  <Row
                    label="ReplayGain"
                    value={`${track.replayGain.trackGainDb > 0 ? '+' : ''}${track.replayGain.trackGainDb.toFixed(2)} dB`}
                  />
                )}
              </dl>
            </section>

            {/* An instrumental has no words to print, so it gets no section —
                a "Lyrics" heading over nothing reads as a failed request. */}
            {lyrics && lyrics.text && (
              <section className="mt-2 border-t border-white/5 pt-2">
                <h3 className="flex items-center gap-2 pb-1.5 text-[10px] font-bold uppercase tracking-[0.18em] text-accent-300">
                  Lyrics
                  {lyrics.synced.length > 0 && (
                    <span className="rounded-full bg-white/5 px-1.5 py-0.5 text-[9px] tracking-normal text-zinc-500">
                      timed
                    </span>
                  )}
                  {lyrics.source === 'lrclib' && (
                    <span className="rounded-full bg-white/5 px-1.5 py-0.5 text-[9px] tracking-normal text-zinc-500">
                      LRCLIB
                    </span>
                  )}
                </h3>
                <p className="whitespace-pre-wrap text-sm leading-relaxed text-zinc-400">
                  {lyrics.text}
                </p>
              </section>
            )}
          </div>
        </div>
      </div>
    </Portal>
  );
}
