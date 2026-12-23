import { useSyncExternalStore } from 'react';

/**
 * Whether liner notes open under the lyrics, as the book button left it.
 *
 * Kept on the device, like the audio settings: reading along with notes suits
 * a laptop and gets in the way on a phone on the bus, so the choice shouldn't
 * follow anybody from one to the other. Off until asked for.
 */

const KEY = 'boozie.lyrics.notes';

function read(): boolean {
  try {
    return localStorage.getItem(KEY) === 'on';
  } catch {
    // Storage can be off; the default is fine.
    return false;
  }
}

let notesOn = typeof window === 'undefined' ? false : read();
const listeners = new Set<() => void>();

export function setNotesOn(next: boolean): void {
  notesOn = next;
  try {
    localStorage.setItem(KEY, next ? 'on' : 'off');
  } catch {
    // Not remembered, but still switched.
  }
  listeners.forEach((listener) => listener());
}

export function useNotesOn(): boolean {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    () => notesOn,
    () => notesOn,
  );
}
