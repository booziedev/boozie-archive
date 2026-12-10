import { ArrowDownUp, AudioWaveform, Calendar, Tag, X } from 'lucide-react';

import { Dropdown } from './Dropdown';
import { useAlbumQualities, useGenres, useYears } from '../hooks/useLibrary';
import { formatNumber } from '../lib/format';
import type { SortKey } from '../lib/types';

interface FilterBarProps {
  query: string;
  onQueryChange: (value: string) => void;
  placeholder?: string;

  sort: SortKey;
  onSortChange: (value: SortKey) => void;
  sortOptions: { value: SortKey; label: string }[];

  genre: string;
  onGenreChange: (value: string) => void;

  /** Year filter is only meaningful for albums and tracks. */
  year?: number | '';
  onYearChange?: (value: number | '') => void;

  /** Albums only: lossless groups and exact bit depth / sample rate. */
  quality?: string;
  onQualityChange?: (value: string) => void;

  total?: number;
  unit?: string;
}

/** Filter/sort row shared by the artists, albums and tracks pages. */
export function FilterBar({
  query,
  onQueryChange,
  placeholder = 'Filter…',
  sort,
  onSortChange,
  sortOptions,
  genre,
  onGenreChange,
  year,
  onYearChange,
  quality,
  onQualityChange,
  total,
  unit = 'results',
}: FilterBarProps) {
  const { data: genres } = useGenres();
  const { data: years } = useYears();
  const qualities = useAlbumQualities();
  const hasFilters = Boolean(query || genre || year || quality);

  return (
    <div className="mb-6 flex flex-wrap items-center gap-2.5">
      <div className="relative min-w-[12rem] flex-1 sm:max-w-xs">
        <input
          type="search"
          value={query}
          onChange={(event) => onQueryChange(event.target.value)}
          placeholder={placeholder}
          aria-label={placeholder}
          autoComplete="off"
          className="h-9 w-full rounded-full border border-white/10 bg-white/[0.04] px-4 text-sm text-zinc-100 placeholder:text-zinc-600 transition-colors focus:border-accent-500/50 focus:bg-white/[0.07] focus:outline-none [&::-webkit-search-cancel-button]:hidden"
        />
      </div>

      <Dropdown
        label="Sort by"
        icon={<ArrowDownUp size={13} className="opacity-70" />}
        value={sort}
        onChange={onSortChange}
        options={sortOptions.map((o) => ({ value: o.value, label: o.label }))}
      />

      <Dropdown
        label="Genre"
        icon={<Tag size={13} className="opacity-70" />}
        neutral=""
        value={genre}
        onChange={onGenreChange}
        options={[
          { value: '', label: 'All genres' },
          ...(genres ?? []).slice(0, 200).map((g) => ({ value: g.name, label: g.name, hint: formatNumber(g.count) })),
        ]}
      />

      {onYearChange && (
        <Dropdown
          label="Year"
          icon={<Calendar size={13} className="opacity-70" />}
          neutral=""
          value={year === undefined || year === '' ? '' : String(year)}
          onChange={(v) => onYearChange(v ? Number(v) : '')}
          options={[
            { value: '', label: 'All years' },
            ...(years ?? []).map((y) => ({ value: String(y.year), label: String(y.year), hint: formatNumber(y.count) })),
          ]}
        />
      )}

      {onQualityChange && (qualities.data?.length ?? 0) > 0 && (
        <Dropdown
          label="Quality"
          icon={<AudioWaveform size={13} className="opacity-70" />}
          neutral=""
          value={quality ?? ''}
          onChange={onQualityChange}
          options={[
            { value: '', label: 'Any quality' },
            ...(qualities.data ?? []).map((q, i, all) => ({
              value: q.key,
              label: q.label,
              hint: formatNumber(q.count),
              // Groups first, then the exact resolutions under their own heading.
              group: i === 0 ? 'Format' : q.key.includes('-') && !all[i - 1]?.key.includes('-') ? 'Bit depth / sample rate' : undefined,
            })),
          ]}
        />
      )}

      {hasFilters && (
        <button
          type="button"
          onClick={() => {
            onQueryChange('');
            onGenreChange('');
            onYearChange?.('');
            onQualityChange?.('');
          }}
          className="inline-flex h-9 items-center gap-1 rounded-full border border-white/10 px-3 text-xs font-semibold text-zinc-400 transition-colors hover:border-white/20 hover:text-zinc-200"
        >
          <X size={13} />
          Clear
        </button>
      )}

      {total !== undefined && (
        <span className="ml-auto text-xs tabular-nums text-zinc-600">
          {formatNumber(total)} {unit}
        </span>
      )}
    </div>
  );
}
