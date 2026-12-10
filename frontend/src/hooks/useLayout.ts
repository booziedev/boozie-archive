import { useCallback, useEffect, useRef } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { home } from '../lib/api';
import { useAuth } from '../context/AuthContext';
import type { Layout, Pin } from '../lib/types';

const KEY = ['layout'] as const;
/** Wait this long after the last change before saving, so a drag is one save. */
const SAVE_DELAY_MS = 800;

/**
 * The member's Home and Library layout, shared with the app through the
 * account.
 *
 * Edits apply to the cached copy at once and are saved shortly after the last
 * one, so rearranging feels instant and a burst of changes is one request.
 * The server's normalised answer then replaces the cache.
 */
export function useLayout() {
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const query = useQuery({
    queryKey: KEY,
    queryFn: async () => (await home.layout()).layout,
    enabled: Boolean(user),
    staleTime: 60_000,
  });

  const timer = useRef<number | null>(null);
  const save = useMutation({
    mutationFn: (layout: Layout) => home.saveLayout(layout),
    onSuccess: (data) => queryClient.setQueryData(KEY, data.layout),
  });

  // A pending save still goes out if the page is left mid-edit.
  useEffect(
    () => () => {
      if (timer.current !== null) {
        window.clearTimeout(timer.current);
        const latest = queryClient.getQueryData<Layout>(KEY);
        if (latest) void home.saveLayout(latest);
      }
    },
    [queryClient],
  );

  const update = useCallback(
    (change: (current: Layout) => Layout) => {
      const current = queryClient.getQueryData<Layout>(KEY);
      if (!current) return;
      const next = change(structuredClone(current));
      queryClient.setQueryData(KEY, next);
      if (timer.current !== null) window.clearTimeout(timer.current);
      timer.current = window.setTimeout(() => {
        timer.current = null;
        save.mutate(next);
      }, SAVE_DELAY_MS);
    },
    [queryClient, save],
  );

  const reset = useMutation({
    mutationFn: () => home.resetLayout(),
    onSuccess: (data) => queryClient.setQueryData(KEY, data.layout),
  });

  const layout = query.data;
  const isPinned = useCallback(
    (kind: Pin['kind'], id: string) => Boolean(layout?.pins.some((p) => p.kind === kind && p.id === id)),
    [layout],
  );
  const togglePin = useCallback(
    (pin: Pin) =>
      update((l) => {
        const has = l.pins.some((p) => p.kind === pin.kind && p.id === pin.id);
        l.pins = has ? l.pins.filter((p) => !(p.kind === pin.kind && p.id === pin.id)) : [pin, ...l.pins].slice(0, 60);
        return l;
      }),
    [update],
  );

  return {
    layout,
    isLoading: query.isLoading,
    isError: query.isError,
    saving: save.isPending || timer.current !== null,
    saveError: save.error,
    update,
    reset: () => reset.mutate(),
    resetting: reset.isPending,
    isPinned,
    togglePin,
  };
}
