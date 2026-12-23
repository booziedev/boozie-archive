import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Check, Download, ListMusic, Loader2, X } from 'lucide-react';
import { navidrome } from '../lib/api';
import { Portal } from './Portal';
import type { NavidromeImportResult, NavidromePlaylist } from '../lib/types';

const inputClass =
  'w-full rounded-xl border border-white/10 bg-white/[0.04] px-3 py-2 text-sm text-zinc-100 placeholder:text-zinc-600 focus:border-accent-500/50 focus:outline-none';

function errorText(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : fallback;
}

/**
 * Sign in to Navidrome, pick playlists, import them.
 *
 * The Navidrome password lives only in this component's state while the
 * dialog is open — it's sent with each of the two requests and forgotten when
 * the dialog closes. The server doesn't keep it either.
 */
export function NavidromeImportDialog({ onClose }: { onClose: () => void }) {
  const queryClient = useQueryClient();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [found, setFound] = useState<NavidromePlaylist[] | null>(null);
  const [chosen, setChosen] = useState<Set<string>>(new Set());
  const [results, setResults] = useState<NavidromeImportResult[] | null>(null);
  const [openMissing, setOpenMissing] = useState<string | null>(null);

  const list = useMutation({
    mutationFn: () => navidrome.list({ username: username.trim(), password }),
    onSuccess: (data) => {
      setFound(data.playlists);
      // Everything not yet imported starts ticked; smart playlists are left
      // for the member to choose, since they're rules rather than a list.
      setChosen(new Set(data.playlists.filter((p) => !p.imported && !p.smart).map((p) => p.id)));
    },
  });

  const run = useMutation({
    mutationFn: () => navidrome.import({ username: username.trim(), password }, [...chosen]),
    onSuccess: (data) => {
      setResults(data.results);
      setPassword('');
      void queryClient.invalidateQueries({ queryKey: ['playlists'] });
    },
  });

  const toggle = (id: string) =>
    setChosen((current) => {
      const next = new Set(current);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });

  const totals = results && {
    playlists: results.filter((r) => !r.error).length,
    tracks: results.reduce((n, r) => n + r.matched, 0),
    missing: results.reduce((n, r) => n + r.missingCount, 0),
  };

  return (
    <Portal>
      <div className="fixed inset-0 z-50 flex items-end justify-center p-0 sm:items-center sm:p-4">
        <div
          role="presentation"
          onClick={onClose}
          className="fixed inset-0 bg-black/70 backdrop-blur-sm animate-fade-in"
        />
        <div className="surface-dialog relative flex max-h-[90vh] w-full max-w-lg flex-col overflow-hidden rounded-b-none sm:rounded-2xl animate-scale-in">
          <header className="flex items-center justify-between border-b border-white/5 px-4 py-3">
            <span className="flex items-center gap-2 text-sm font-semibold text-zinc-200">
              <Download size={16} className="text-accent-400" />
              Import from Navidrome
            </span>
            <button type="button" onClick={onClose} aria-label="Close" className="icon-btn h-8 w-8">
              <X size={16} />
            </button>
          </header>

          {results && totals ? (
            <div className="space-y-3 overflow-y-auto p-4">
              <p className="text-sm text-zinc-200">
                Imported {totals.playlists} playlist{totals.playlists === 1 ? '' : 's'} ·{' '}
                {totals.tracks.toLocaleString()} tracks
                {totals.missing > 0 && <span className="text-zinc-400"> · {totals.missing} not found</span>}
              </p>
              <ul className="space-y-2">
                {results.map((r) => (
                  <li key={r.navidromeId} className="rounded-xl bg-white/[0.03] p-3">
                    <div className="flex items-center gap-2">
                      {r.error ? <X size={15} className="shrink-0 text-red-400" /> : <Check size={15} className="shrink-0 text-accent-400" />}
                      {r.playlistId ? (
                        <Link to={`/playlists/${r.playlistId}`} onClick={onClose} className="min-w-0 flex-1 truncate text-sm font-medium text-zinc-100 hover:underline">
                          {r.name}
                        </Link>
                      ) : (
                        <span className="min-w-0 flex-1 truncate text-sm font-medium text-zinc-100">{r.name}</span>
                      )}
                      <span className="shrink-0 text-xs text-zinc-500">
                        {r.error ? 'failed' : `${r.matched}/${r.total}${r.updated ? ' · updated' : ''}`}
                      </span>
                    </div>
                    {r.error && <p className="mt-1 text-xs text-red-400">{r.error}</p>}
                    {r.truncated && <p className="mt-1 text-xs text-amber-300">Stopped at 2,000 tracks, the most a playlist holds.</p>}
                    {r.missingCount > 0 && (
                      <>
                        <button
                          type="button"
                          onClick={() => setOpenMissing(openMissing === r.navidromeId ? null : r.navidromeId)}
                          className="mt-1 text-xs text-accent-300 hover:underline"
                        >
                          {openMissing === r.navidromeId ? 'Hide' : 'Show'} {r.missingCount} not found
                        </button>
                        {openMissing === r.navidromeId && (
                          <ul className="mt-1 max-h-40 space-y-0.5 overflow-y-auto text-xs text-zinc-400">
                            {r.missing.map((m, i) => (
                              <li key={i} className="truncate">
                                {m.title}
                                {m.artist && <span className="text-zinc-600"> — {m.artist}</span>}
                              </li>
                            ))}
                            {r.missingCount > r.missing.length && <li className="text-zinc-600">…and {r.missingCount - r.missing.length} more</li>}
                          </ul>
                        )}
                      </>
                    )}
                  </li>
                ))}
              </ul>
              <div className="flex gap-2 pt-1">
                <button type="button" onClick={onClose} className="btn-primary">Done</button>
              </div>
            </div>
          ) : found ? (
            <div className="flex min-h-0 flex-col">
              <div className="flex items-center justify-between px-4 pt-3 text-xs text-zinc-500">
                <span>{found.length} playlist{found.length === 1 ? '' : 's'} in Navidrome</span>
                {found.length > 0 && (
                  <button
                    type="button"
                    className="text-accent-300 hover:underline"
                    onClick={() => setChosen(chosen.size === found.length ? new Set() : new Set(found.map((p) => p.id)))}
                  >
                    {chosen.size === found.length ? 'Select none' : 'Select all'}
                  </button>
                )}
              </div>
              <ul className="min-h-0 flex-1 space-y-1 overflow-y-auto p-2">
                {found.length === 0 && <li className="p-4 text-sm text-zinc-500">No playlists in that Navidrome account.</li>}
                {found.map((p) => (
                  <li key={p.id}>
                    <label className="flex cursor-pointer items-center gap-3 rounded-xl px-2 py-2 hover:bg-white/[0.04]">
                      <input
                        type="checkbox"
                        checked={chosen.has(p.id)}
                        onChange={() => toggle(p.id)}
                        className="h-4 w-4 accent-accent-500"
                      />
                      <ListMusic size={16} className="shrink-0 text-zinc-500" />
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-sm text-zinc-100">{p.name}</span>
                        <span className="block truncate text-xs text-zinc-500">
                          {p.songCount} songs
                          {p.ownerName && p.ownerName !== username.trim() ? ` · by ${p.ownerName}` : ''}
                          {p.smart ? ' · smart playlist' : ''}
                          {p.imported ? ' · imported before, will update' : ''}
                        </span>
                      </span>
                    </label>
                  </li>
                ))}
              </ul>
              <div className="space-y-2 border-t border-white/5 p-3">
                {run.isError && <p className="text-xs text-red-400">{errorText(run.error, 'The import failed.')}</p>}
                <div className="flex gap-2">
                  <button type="button" disabled={chosen.size === 0 || run.isPending} onClick={() => run.mutate()} className="btn-primary">
                    {run.isPending && <Loader2 size={15} className="animate-spin" />}
                    {run.isPending ? 'Importing…' : `Import ${chosen.size || ''}`.trim()}
                  </button>
                  <button type="button" onClick={() => setFound(null)} className="btn-ghost">Back</button>
                </div>
                <p className="text-xs text-zinc-600">Imported playlists start private. Songs are matched by file, so they play from this archive.</p>
              </div>
            </div>
          ) : (
            <form
              className="space-y-3 p-4"
              onSubmit={(event) => {
                event.preventDefault();
                if (username.trim() && password) list.mutate();
              }}
            >
              <p className="text-sm text-zinc-400">
                Sign in with your Navidrome account to pick playlists. Your password is only used for this import and isn’t saved.
              </p>
              {/* eslint-disable-next-line jsx-a11y/no-autofocus -- the dialog just opened */}
              <input autoFocus value={username} onChange={(e) => setUsername(e.target.value)} placeholder="Navidrome username" autoComplete="off" className={inputClass} />
              <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} placeholder="Navidrome password" autoComplete="off" className={inputClass} />
              {list.isError && <p className="text-xs text-red-400">{errorText(list.error, 'Couldn’t sign in to Navidrome.')}</p>}
              <div className="flex gap-2 pt-1">
                <button type="submit" disabled={!username.trim() || !password || list.isPending} className="btn-primary">
                  {list.isPending && <Loader2 size={15} className="animate-spin" />}
                  {list.isPending ? 'Signing in…' : 'Find my playlists'}
                </button>
                <button type="button" onClick={onClose} className="btn-ghost">Cancel</button>
              </div>
            </form>
          )}
        </div>
      </div>
    </Portal>
  );
}
