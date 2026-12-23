import { Search, X } from 'lucide-react';

/** Case- and accent-insensitive, so "beyonce" finds "Beyoncé". */
export function foldForFilter(value: string): string {
  return value.normalize('NFD').replace(/\p{Mn}+/gu, '').toLowerCase().trim();
}

/** True when every word of the query appears somewhere in the fields. */
export function matchesFilter(query: string, ...fields: (string | null | undefined)[]): boolean {
  const needle = foldForFilter(query);
  if (!needle) return true;
  const haystack = foldForFilter(fields.filter(Boolean).join(' '));
  return needle.split(/\s+/).every((word) => haystack.includes(word));
}

/**
 * The song search on album and playlist pages. It only narrows what's shown:
 * playing a match still queues the whole album or playlist from that song.
 */
export function TrackFilter({
  value,
  onChange,
  placeholder,
}: {
  value: string;
  onChange: (value: string) => void;
  placeholder: string;
}) {
  return (
    <div className="relative">
      <Search size={15} className="pointer-events-none absolute left-3.5 top-1/2 -translate-y-1/2 text-zinc-500" />
      <input
        type="search"
        value={value}
        maxLength={100}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === 'Escape') onChange('');
        }}
        placeholder={placeholder}
        aria-label={placeholder}
        // 16px on touch screens, so iOS doesn't zoom into the field.
        className="h-10 w-full rounded-full border border-white/10 bg-white/[0.04] pl-10 pr-10 text-base text-zinc-100 placeholder:text-zinc-600 transition-colors focus:border-accent-500/50 focus:bg-white/[0.07] focus:outline-none sm:text-sm [&::-webkit-search-cancel-button]:hidden"
      />
      {value && (
        <button
          type="button"
          onClick={() => onChange('')}
          aria-label="Clear search"
          className="absolute right-1.5 top-1/2 flex h-7 w-7 -translate-y-1/2 items-center justify-center rounded-full text-zinc-500 transition-colors hover:bg-white/10 hover:text-white"
        >
          <X size={14} />
        </button>
      )}
    </div>
  );
}
