import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { Check, ChevronDown } from 'lucide-react';

export interface DropdownOption<T extends string> {
  value: T;
  label: string;
  /** Right-aligned extra, e.g. a count. */
  hint?: string | number;
  /** Starts a new group with this heading above the option. */
  group?: string;
}

/**
 * The archive's dropdown: a pill that opens a small dark menu, in place of
 * the browser's native select (which ignores the theme on most systems and
 * looks like a form from 2009 on Windows).
 *
 * It behaves like a listbox — arrow keys move, Enter picks, Escape or a click
 * outside closes — and the pill takes the accent tint whenever it is set to
 * something other than its `neutral` value, so an active filter is visible at
 * a glance.
 */
export function Dropdown<T extends string>({
  value,
  options,
  onChange,
  label,
  neutral,
  icon,
  align = 'left',
  className = '',
}: {
  value: T;
  options: DropdownOption<T>[];
  onChange: (value: T) => void;
  /** Accessible name, and the pill's text prefix when nothing is chosen. */
  label: string;
  /** The "no filter" value; the pill is tinted when `value` differs from it. */
  neutral?: T;
  icon?: ReactNode;
  align?: 'left' | 'right';
  className?: string;
}) {
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const root = useRef<HTMLDivElement>(null);
  const list = useRef<HTMLUListElement>(null);
  const id = useId();
  const current = options.find((o) => o.value === value) ?? options[0];
  const tinted = neutral !== undefined && value !== neutral;

  useEffect(() => {
    if (!open) return;
    const close = (event: MouseEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener('mousedown', close);
    setActive(Math.max(0, options.findIndex((o) => o.value === value)));
    return () => document.removeEventListener('mousedown', close);
    // Only when it opens: re-centring on every option change would fight the keyboard.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  useEffect(() => {
    if (open) list.current?.querySelector<HTMLElement>(`[data-index="${active}"]`)?.scrollIntoView({ block: 'nearest' });
  }, [active, open]);

  const pick = (option: DropdownOption<T>) => {
    onChange(option.value);
    setOpen(false);
  };

  return (
    <div ref={root} className={`relative ${className}`}>
      <button
        type="button"
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? id : undefined}
        aria-label={`${label}: ${current?.label ?? ''}`}
        onClick={() => setOpen((v) => !v)}
        onKeyDown={(event) => {
          if (!open && (event.key === 'ArrowDown' || event.key === 'ArrowUp')) {
            event.preventDefault();
            setOpen(true);
            return;
          }
          if (!open) return;
          if (event.key === 'Escape') { event.preventDefault(); setOpen(false); }
          if (event.key === 'ArrowDown') { event.preventDefault(); setActive((i) => Math.min(options.length - 1, i + 1)); }
          if (event.key === 'ArrowUp') { event.preventDefault(); setActive((i) => Math.max(0, i - 1)); }
          if (event.key === 'Enter' || event.key === ' ') {
            event.preventDefault();
            const option = options[active];
            if (option) pick(option);
          }
        }}
        className={`inline-flex h-9 items-center gap-2 rounded-full border px-3.5 text-xs font-semibold transition-all duration-200 ${
          tinted
            ? 'border-accent-500/45 bg-accent-500/15 text-accent-100 shadow-[0_0_18px_-6px_rgb(var(--accent-500)/0.7)]'
            : 'border-white/10 bg-white/[0.04] text-zinc-300 hover:border-white/20 hover:bg-white/[0.07] hover:text-zinc-100'
        } ${open ? 'border-white/25 bg-white/[0.08]' : ''}`}
      >
        {icon}
        <span className="max-w-[14rem] truncate">{current?.label ?? label}</span>
        <ChevronDown size={14} className={`shrink-0 opacity-70 transition-transform duration-200 ${open ? 'rotate-180' : ''}`} />
      </button>

      {open && (
        <ul
          ref={list}
          id={id}
          role="listbox"
          aria-label={label}
          className={`absolute z-40 mt-2 max-h-80 min-w-[13rem] overflow-y-auto rounded-2xl border border-white/10 bg-ink-850/95 p-1.5 shadow-[0_24px_60px_-12px_rgba(0,0,0,0.8)] backdrop-blur-xl animate-scale-in ${
            align === 'right' ? 'right-0 origin-top-right' : 'left-0 origin-top-left'
          }`}
        >
          {options.map((option, index) => {
            const selected = option.value === value;
            return (
              <li key={option.value} role="presentation">
                {option.group && (
                  <p className={`px-3 pb-1 text-[10px] font-bold uppercase tracking-[0.16em] text-zinc-600 ${index > 0 ? 'mt-2 border-t border-white/5 pt-2.5' : 'pt-1'}`}>
                    {option.group}
                  </p>
                )}
                <button
                  type="button"
                  role="option"
                  aria-selected={selected}
                  data-index={index}
                  onMouseEnter={() => setActive(index)}
                  onClick={() => pick(option)}
                  className={`flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-left text-sm transition-colors ${
                    index === active ? 'bg-white/[0.06]' : ''
                  } ${selected ? 'text-accent-200' : 'text-zinc-200'}`}
                >
                  <span className="flex w-4 shrink-0 justify-center">{selected && <Check size={14} />}</span>
                  <span className="min-w-0 flex-1 truncate">{option.label}</span>
                  {option.hint !== undefined && <span className="shrink-0 text-xs tabular-nums text-zinc-500">{option.hint}</span>}
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}
