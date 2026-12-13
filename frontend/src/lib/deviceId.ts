/**
 * This browser's id among the member's devices: made up once and kept. Used by
 * remote control (context/DevicesContext.tsx) and by the presence heartbeat, so
 * the server can tell the member's devices apart.
 */
const ID_KEY = 'boozie.device.id';
let cached: string | null = null;

export function getDeviceId(): string {
  if (cached) return cached;
  let saved: string | null = null;
  try {
    saved = localStorage.getItem(ID_KEY);
  } catch {
    // Storage off: a fresh id for this visit.
  }
  if (saved && /^[A-Za-z0-9_-]{12,64}$/.test(saved)) return (cached = saved);
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  const fresh = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  try {
    localStorage.setItem(ID_KEY, fresh);
  } catch {
    // Kept for this visit only.
  }
  return (cached = fresh);
}
