import { useQuery } from '@tanstack/react-query';

import { api } from '../lib/api';
import { isRadio } from '../lib/radio';
import type { LyricNote, Lyrics, Track } from '../lib/types';

/**
 * Liner notes for a track.
 *
 * Only ever asked for while somebody is looking at the lyrics or the track
 * details. The first time a song is opened the server may have to go and ask
 * two other sites, so this must never ride along with something that runs by
 * itself, like the presence heartbeat.
 *
 * No retries: a song without notes, or a server without the feature, looks the
 * same as before the feature existed, and that is the right failure.
 */
export function useLinerNotes(track: Track, enabled: boolean, lyricsKey = '') {
  return useQuery({
    queryKey: ['liner-notes', track.id, lyricsKey],
    queryFn: () => api.linerNotes(track.id),
    enabled: enabled && !isRadio(track),
    retry: false,
    staleTime: 5 * 60 * 1000,
    // The first look at a song can be answered before every source has been.
    refetchInterval: (query) => (query.state.data?.pending ? 3000 : false),
  });
}

const NONE: LyricNote[] = [];

/**
 * The notes for the lyrics on screen, or an empty list.
 *
 * `lyrics` is whatever the lyrics query holds. Notes are pinned to those exact
 * lines, so they wait for them, and are asked for again if an .lrc is swapped
 * mid-song.
 */
export function useLyricNotes(track: Track, lyrics: Lyrics | undefined, active: boolean): LyricNote[] {
  const synced = lyrics?.synced ?? [];
  const key = synced.map((line) => line.at).join(',');
  const query = useLinerNotes(track, active && synced.length > 0, key);
  return (synced.length > 0 && query.data?.notes) || NONE;
}
