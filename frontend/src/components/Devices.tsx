import { useEffect, useState } from 'react';
import { ArrowDownToLine, Globe, Laptop, MonitorSpeaker, Smartphone, Volume1, Volume2, X } from 'lucide-react';

import { usePlayer } from '../context/PlayerContext';

import { useDevices } from '../context/DevicesContext';
import type { Device, DeviceKind } from '../lib/types';
import { CoverImage } from './CoverImage';
import { Portal } from './Portal';

export function DeviceIcon({ kind, size = 18, className }: { kind: DeviceKind; size?: number; className?: string }) {
  const Icon = kind === 'android' ? Smartphone : kind === 'windows' ? Laptop : Globe;
  return <Icon size={size} className={className} />;
}

function nowLine(device: Device): string {
  if (!device.controllable) return 'Not controllable';
  const s = device.state;
  if (!s?.trackId) return 'Nothing playing';
  return `${s.playing ? 'Playing' : 'Paused'} · ${s.title || 'Untitled'}${s.artist ? ` — ${s.artist}` : ''}`;
}

/** The list of the member's devices: pick one to control it, or bring its music here. */
export function DevicesDialog({ onClose }: { onClose: () => void }) {
  const { deviceId, deviceName, kind, devices, watchDevices, controlling, control, playHere, lastError } = useDevices();

  useEffect(() => {
    watchDevices(true);
    return () => watchDevices(false);
  }, [watchDevices]);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => event.key === 'Escape' && onClose();
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [onClose]);

  const others = devices.filter((d) => d.id !== deviceId);

  return (
    <Portal>
      <div className="fixed inset-0 z-50 flex items-end justify-center p-0 sm:items-center sm:p-4">
        <div role="presentation" onClick={onClose} className="fixed inset-0 bg-black/70 backdrop-blur-sm animate-fade-in" />
        <div className="surface-dialog relative w-full max-w-md overflow-hidden rounded-b-none sm:rounded-2xl animate-scale-in">
          <header className="flex items-center justify-between border-b border-white/5 px-4 py-3">
            <span className="flex items-center gap-2 text-sm font-semibold text-zinc-200">
              <MonitorSpeaker size={16} className="text-accent-400" />
              Play on
            </span>
            <button type="button" onClick={onClose} aria-label="Close" className="icon-btn h-8 w-8">
              <X size={16} />
            </button>
          </header>

          <ul className="max-h-[60vh] space-y-1 overflow-y-auto p-2">
            <li>
              <button
                type="button"
                onClick={() => {
                  control(null);
                  onClose();
                }}
                className={`flex w-full items-center gap-3 rounded-xl px-3 py-2.5 text-left transition-colors hover:bg-white/5 ${
                  !controlling ? 'bg-accent-500/10' : ''
                }`}
              >
                <DeviceIcon kind={kind} className={!controlling ? 'text-accent-400' : 'text-zinc-400'} />
                <span className="min-w-0 flex-1">
                  <span className={`block truncate text-sm font-semibold ${!controlling ? 'text-accent-200' : 'text-zinc-100'}`}>
                    {deviceName}
                  </span>
                  <span className="block text-xs text-zinc-500">This device</span>
                </span>
              </button>
            </li>

            {others.map((device) => {
              const active = controlling?.id === device.id;
              const canPlayHere = device.controllable && !!device.state?.trackId;
              return (
                <li key={device.id} className="flex items-center gap-1">
                  <button
                    type="button"
                    disabled={!device.controllable}
                    onClick={() => {
                      control(device.id);
                      onClose();
                    }}
                    className={`flex min-w-0 flex-1 items-center gap-3 rounded-xl px-3 py-2.5 text-left transition-colors hover:bg-white/5 disabled:cursor-not-allowed disabled:opacity-50 ${
                      active ? 'bg-accent-500/10' : ''
                    }`}
                  >
                    {device.state?.coverId ? (
                      <CoverImage id={device.state.coverId} name={device.state.title} size={128} rounded="rounded-lg" className="h-9 w-9 shrink-0" />
                    ) : (
                      <DeviceIcon kind={device.kind} className={active ? 'text-accent-400' : 'text-zinc-400'} />
                    )}
                    <span className="min-w-0 flex-1">
                      <span className={`flex items-center gap-1.5 truncate text-sm font-semibold ${active ? 'text-accent-200' : 'text-zinc-100'}`}>
                        {device.state?.coverId && <DeviceIcon kind={device.kind} size={13} className="shrink-0 text-zinc-500" />}
                        <span className="truncate">{device.name}</span>
                      </span>
                      <span className="block truncate text-xs text-zinc-500">{nowLine(device)}</span>
                    </span>
                  </button>
                  {canPlayHere && (
                    <button
                      type="button"
                      onClick={() => {
                        void playHere(device);
                        onClose();
                      }}
                      title="Move playback here"
                      aria-label={`Move playback from ${device.name} to this device`}
                      className="icon-btn h-9 w-9 shrink-0"
                    >
                      <ArrowDownToLine size={17} />
                    </button>
                  )}
                </li>
              );
            })}
          </ul>

          {controlling && <RemoteVolume />}

          <p className="border-t border-white/5 px-4 py-3 text-xs leading-relaxed text-zinc-500">
            {lastError ??
              (others.length === 0
                ? 'Open Boozie Archive on another device with this account and it shows up here.'
                : 'Pick a device to control it from here, or use the arrow to move its music to this device.')}
          </p>
        </div>
      </div>
    </Portal>
  );
}

/** Opens the devices dialog; lit up while another device is being controlled. */
export function DevicesButton({ size = 18, className = '' }: { size?: number; className?: string }) {
  const { controlling } = useDevices();
  const [open, setOpen] = useState(false);
  return (
    <>
      <button
        type="button"
        onClick={() => setOpen(true)}
        aria-label={controlling ? `Playing on ${controlling.name}` : 'Play on another device'}
        title={controlling ? `Playing on ${controlling.name}` : 'Play on another device'}
        className={`icon-btn ${controlling ? 'text-accent-400' : ''} ${className}`}
      >
        <MonitorSpeaker size={size} />
      </button>
      {open && <DevicesDialog onClose={() => setOpen(false)} />}
    </>
  );
}

/** The strip on the player while it's a remote for another device. */
export function RemoteStrip() {
  const { controlling, control, playHere } = useDevices();
  if (!controlling) return null;
  return (
    <div className="flex items-center justify-center gap-2 bg-accent-500/15 px-4 py-1.5 text-xs text-accent-100">
      <DeviceIcon kind={controlling.kind} size={13} className="shrink-0" />
      <span className="min-w-0 truncate">
        Playing on <strong className="font-semibold">{controlling.name}</strong>
      </span>
      {controlling.state?.trackId && (
        <button type="button" onClick={() => void playHere(controlling)} className="shrink-0 font-semibold underline-offset-2 hover:underline">
          Play here
        </button>
      )}
      <button type="button" onClick={() => control(null)} className="shrink-0 text-accent-200/70 underline-offset-2 hover:underline">
        Back to this device
      </button>
    </div>
  );
}

/** Settings › Devices: this device's name and whether it can be controlled, and the others. */
export function DevicesSettingsSection() {
  const { deviceId, deviceName, kind, controllable, setControllable, devices, watchDevices, rename, forget } = useDevices();
  const [draft, setDraft] = useState(deviceName);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => setDraft(deviceName), [deviceName]);
  useEffect(() => {
    watchDevices(true);
    return () => watchDevices(false);
  }, [watchDevices]);

  const others = devices.filter((d) => d.id !== deviceId);

  const saveName = async () => {
    const name = draft.trim();
    if (!name || name === deviceName) return;
    setSaving(true);
    setError(null);
    try {
      await rename(deviceId, name);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setSaving(false);
    }
  };

  return (
    <section id="devices" className="surface space-y-4 p-5">
      <div className="flex items-center gap-2">
        <MonitorSpeaker size={17} className="text-accent-400" />
        <h2 className="text-sm font-semibold uppercase tracking-widest text-zinc-300">Devices</h2>
      </div>
      <p className="text-xs leading-relaxed text-zinc-500">
        Control music on your other devices signed in to this account, or move it to this one.
      </p>

      <div className="flex items-center gap-2">
        <DeviceIcon kind={kind} className="shrink-0 text-zinc-400" />
        <input
          value={draft}
          maxLength={60}
          onChange={(event) => setDraft(event.target.value)}
          onBlur={() => void saveName()}
          onKeyDown={(event) => event.key === 'Enter' && (event.target as HTMLInputElement).blur()}
          aria-label="This device's name"
          className="h-10 min-w-0 flex-1 rounded-full border border-white/10 bg-white/[0.04] px-4 text-base text-zinc-100 focus:border-accent-500/50 focus:outline-none sm:text-sm"
        />
        <span className="shrink-0 text-xs text-zinc-500">{saving ? 'Saving…' : 'This device'}</span>
      </div>
      {error && <p className="text-xs text-red-300">{error}</p>}

      <label className="flex cursor-pointer items-start gap-3">
        <input
          type="checkbox"
          checked={controllable}
          onChange={(event) => setControllable(event.target.checked)}
          className="mt-0.5 h-4 w-4 shrink-0 accent-accent-500"
        />
        <span>
          <span className="block text-sm text-zinc-200">Let my other devices control this one</span>
          <span className="block text-xs leading-relaxed text-zinc-500">
            When off, this device is hidden from your other devices and ignores their controls.
          </span>
        </span>
      </label>

      {others.length > 0 && (
        <ul className="space-y-1 border-t border-white/5 pt-3">
          {others.map((device) => (
            <li key={device.id} className="flex items-center gap-3 py-1">
              <DeviceIcon kind={device.kind} className="shrink-0 text-zinc-500" />
              <span className="min-w-0 flex-1">
                <span className="block truncate text-sm text-zinc-200">{device.name}</span>
                <span className="block truncate text-xs text-zinc-500">{nowLine(device)}</span>
              </span>
              <button
                type="button"
                onClick={() => {
                  const name = window.prompt('Rename this device', device.name)?.trim();
                  if (name) void rename(device.id, name).catch((e: Error) => setError(e.message));
                }}
                className="shrink-0 text-xs text-zinc-400 hover:text-zinc-200"
              >
                Rename
              </button>
              <button
                type="button"
                onClick={() => void forget(device.id).catch((e: Error) => setError(e.message))}
                className="shrink-0 text-xs text-zinc-500 hover:text-red-300"
              >
                Forget
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

/**
 * The controlled device's volume. The player bar's slider does the same on a
 * wide screen; this is the one a phone browser can reach.
 */
function RemoteVolume() {
  const { volume, setVolume } = usePlayer();
  const { controlling } = useDevices();
  const [draft, setDraft] = useState<number | null>(null);
  const shown = draft ?? volume;
  return (
    <div className="flex items-center gap-3 border-t border-white/5 px-4 py-3">
      <Volume1 size={16} className="shrink-0 text-zinc-500" />
      <input
        type="range"
        min={0}
        max={1}
        step={0.01}
        value={shown}
        aria-label={`Volume on ${controlling?.name ?? 'the other device'}`}
        onChange={(event) => setDraft(Number(event.target.value))}
        onPointerUp={() => {
          if (draft !== null) setVolume(draft);
          setDraft(null);
        }}
        onKeyUp={() => {
          if (draft !== null) setVolume(draft);
          setDraft(null);
        }}
        className="h-1 flex-1 cursor-pointer accent-accent-500"
      />
      <Volume2 size={16} className="shrink-0 text-zinc-500" />
      <span className="w-9 shrink-0 text-right text-xs tabular-nums text-zinc-400">{Math.round(shown * 100)}%</span>
    </div>
  );
}
