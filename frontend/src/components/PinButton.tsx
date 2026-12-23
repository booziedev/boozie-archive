import { Pin as PinIcon, PinOff } from 'lucide-react';

import { useLayout } from '../hooks/useLayout';
import type { Pin } from '../lib/types';

/**
 * Pins an album, playlist or artist to Home's Pinned section and the top of
 * the Library — the same list in both places, on the site and in the app.
 */
export function PinButton({ pin, className = '' }: { pin: Pin; className?: string }) {
  const { layout, isPinned, togglePin } = useLayout();
  if (!layout) return null;
  const on = isPinned(pin.kind, pin.id);
  return (
    <button
      type="button"
      onClick={() => togglePin(pin)}
      aria-pressed={on}
      aria-label={on ? 'Unpin' : 'Pin to Home and Library'}
      title={on ? 'Unpin' : 'Pin to Home and Library'}
      className={`icon-btn ${on ? 'text-accent-300' : ''} ${className}`}
    >
      {on ? <PinOff size={18} /> : <PinIcon size={18} />}
    </button>
  );
}
