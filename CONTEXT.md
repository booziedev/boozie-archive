# Boozie Archive — Project Context

> Reference document for humans and coding agents. It describes how the project is built, deployed and
> reasoned about. Code is the source of truth; when this file and the code disagree, trust the code and
> update this file.
>
> Snapshot: 2026-11-23 · branch `claude/music-archive-webapp-q2m06s` · ~32k lines of TypeScript.

---

## 1. What it is

Boozie Archive is a **private, invite-only music streaming site** for a small community, self-hosted on a
Raspberry Pi 5. It serves a personal, lossless-first music collection from a USB SSD and adds the social
layer around it: accounts, friends, DMs, profiles, live "listening now" statuses, listen-along, playlists,
radio, a yearly recap, and an admin panel.

It is one Node process. A Fastify backend (TypeScript) serves the JSON API, the audio (with HTTP range
requests) **and** the built React SPA on one port. PostgreSQL holds accounts and social data. The music
library itself is not in the database: it lives in an **in-memory index** that is persisted as JSON.

| Fact | Value |
|---|---|
| Public URL | `https://raspi5.tail6dc6a1.ts.net` (Tailscale **Funnel**, port 443, via `~/funnel-switch`) |
| Process | pm2 `boozie-archive-api` → `backend/dist/index.js`, fork mode, **exactly 1 instance** |
| Listener | `0.0.0.0:1981` (LAN + tailnet + Funnel through the switch) |
| Runtime | Node 20.19 (engines `>=20`), ESM everywhere |
| Database | PostgreSQL on the same Pi, `127.0.0.1:5432/boozie_archive`, role `boozie` |
| Music root | `/home/admin/ssd/mediausb/music/` (`MUSIC_ROOT`) |
| Data dir | `backend/data/` (index JSON, cover cache, uploads), ~38 MB, git-ignored |
| Remote | `github.com/booziedev/boozie-archive`, working branch `claude/music-archive-webapp-q2m06s` |

---

## 2. Repository layout

```
boozie-archive/
├── backend/                 Fastify API + media server (TypeScript, NodeNext ESM)
│   ├── src/
│   │   ├── index.ts         bootstrap: plugins, global hooks (auth/CSRF/maintenance/admin), route
│   │   │                    registration, SPA serving, scan + scrobble + cleanup timers, shutdown
│   │   ├── config.ts        every env var, parsed + defaulted; media/art host allowlists; audio
│   │   │                    extensions, MIME map, lossless set, cover filenames
│   │   ├── types.ts         library data model (Track, Album, Artist, LibraryIndex, Credits, ReplayGain…)
│   │   ├── db/pool.ts       pg Pool (narrow), assertDatabaseReachable, runMigrations, closePool
│   │   ├── db/schema.ts     ordered SQL migrations 001–019 (append-only)
│   │   ├── routes/*.ts      thin HTTP layer, one file per domain (see §5)
│   │   ├── lib/*.ts         all domain logic (see §4)
│   │   └── cli/             admin.ts (create/promote admin), scan.ts (one-shot full scan)
│   ├── data/                runtime only (git-ignored): library-index.json, covers/, avatars/,
│   │                        playlist-covers/, station-covers/, external-art/, suggestions/ (quarantine)
│   └── .env                 real config + secrets (git-ignored). Template: .env.example
├── frontend/                React 18 + Vite 6 + Tailwind 3 SPA (TypeScript, strict)
│   ├── src/
│   │   ├── main.tsx         providers, service-worker registration, pinch-zoom guard
│   │   ├── App.tsx          gate order (loading → timed out → maintenance → sign-in) + routes
│   │   ├── context/         Auth, Player (1.3k lines), Presence, Favorites, Theme
│   │   ├── pages/           one file per route
│   │   ├── components/      UI pieces (Player bar, NowPlayingScreen, Admin*, editors, dialogs…)
│   │   ├── hooks/           react-query wrappers (useLibrary), URL list state, debounce, PWA detection
│   │   └── lib/             api.ts (typed client), types.ts (mirrors backend), theme, palette,
│   │                        crossfade, radio, audioSettings, format, config, images, showcase
│   └── public/              sw.js, manifest.webmanifest, icons/, _headers/_redirects (static hosts)
├── scripts/                 doctor.mjs (setup diagnostics), make-icons.mjs (logo → PWA icons)
├── deploy/                  systemd unit + cloudflared example (alternatives to pm2/Funnel; unused live)
├── ecosystem.config.cjs     pm2 definition (production + `--env development` via tsx)
├── README.md · SECURITY.md · POSTGRES.md · FEATURES.md (owner's open requests)
└── logs/                    pm2 logs, date-rotated (git-ignored)
```

Root `package.json` only orchestrates: `npm run setup | build | typecheck | doctor | icons | pm2:*`.

---

## 3. Architecture

```
 Browser / iOS PWA ──HTTPS──▶ Tailscale Funnel :443 ──PROXY v1──▶ funnel-switch (127.0.0.1:8447)
                                                                     │ HTTP → :1981 (sets XFF/XFP)
                                                                     │ other → coturn :3479 (Veil)
                                                                     ▼
                          ┌──────────────── boozie-archive-api (Fastify, 1 process) ───────────────┐
                          │ onRequest hooks: session → CSRF → maintenance → auth gate → admin gate │
                          │ /api/* routes      /api/stream|download|cover (range, zip, cache)      │
                          │ static frontend/dist + SPA fallback                                    │
                          │ in-memory Library (maps + folded search strings) ◀── scanner ── SSD   │
                          │ timers: rescan (6 h) · scrobble poll (60 s) · session/throttle prune  │
                          └───────────────┬───────────────────────────────┬───────────────────────┘
                                          ▼                               ▼
                               PostgreSQL (accounts, social,       backend/data (index JSON,
                               history, playlists, presence…)      covers, uploads, quarantine)
                          Outbound (server-side only): LRCLIB (lyrics), Genius + MusicBrainz
                          (liner notes), Last.fm (scrobbles),
                          Deezer (catalogue + art proxy), radio-browser + station URLs, Giphy/Tenor/emoji.gg
```

Main design decisions, all documented in code comments:

- **Single process by design.** The library index lives in memory. A second instance or cluster mode
  would duplicate it and break scan state. Keep `instances: 1`.
- **No websockets.** Presence and listen-along use **polling plus heartbeats**, because iOS kills sockets
  when a PWA is backgrounded. "Liveness" is decided when a row is read (`updated_at` within the TTL), so
  no cron is needed.
- **Fail closed.** If `AUTH_ENABLED=true` and Postgres is unreachable, the server **exits**. It does not
  start without auth. pm2 backs off exponentially, up to 10 restarts.
- **IDs are content-derived and stable.** `xx_<hash>` from the relative path (tracks) or the normalised
  name (artists/albums), so favourites, links and caches survive a rescan. The prefixes include `ar_`,
  `al_` and `tr_`. `rd_` means a radio station (live, unseekable, never logged).
- **Rows survive missing IDs.** Playlists, history and favourites store title/artist next to the id. When
  the library no longer resolves an id after a rename, the row is still shown, but it can't be played.
- **Third-party calls are server-side only.** The browser never contacts Giphy, Deezer or LRCLIB
  directly. The server proxies the call, keeps the keys and hides users' IPs.

---

## 4. Backend domain modules (`backend/src/lib`)

| Module | Responsibility | Notes |
|---|---|---|
| `library.ts` | `Library` singleton: index ⇄ lookup maps, folded search haystacks, genre/year/format counts, paging/sorting/filtering (`ListQuery`: q, genre, year, sort, bpmMin/Max, key), scan progress | `hydrate()` is the only rebuild path after a scan |
| `scanner.ts` | Walks `MUSIC_ROOT` (skips `@eadir`, `.git`, trash…), parses with `music-metadata` (concurrency `SCAN_CONCURRENCY`), incremental reuse by path+size+mtime, aggregates artists/albums | **Bump `INDEX_VERSION`** whenever `buildTrack` keeps a new field (currently 5, uncommitted, see §11) |
| `covers.ts` | Embedded/sidecar cover → disk cache keyed by id+size; `sharp` optional (resizes if present, raw bytes otherwise) | Sizes snap to `COVER_SIZES` |
| (track art) | `scanner.ts › assignTrackCovers`: each track's `coverId` = its own id when it has embedded art, else a shared `cv_<hash>` for `cover.jpg`/`cover.jpeg` in the file's own folder (or the album id if that is the album's cover file), else the album id. Album and artist covers are unchanged (folder image preferred over embedded) | Runs every scan, no `INDEX_VERSION` bump needed |
| `lyrics.ts` | `resolveLyrics`: `.lrc` sidecar → tags → LRCLIB fallback, shared by the lyrics and liner-notes routes; may **write `.lrc` into MUSIC_ROOT** (`LYRICS_SAVE_SIDECAR`), never overwrites | The only writer into the music folder |
| `linerNotes.ts` | Credits the tags leave empty, samples/covers/remixes, and notes under lyrics. Merges `genius.ts` (needs `GENIUS_ACCESS_TOKEN`) and `musicbrainz.ts` (keyless; one queue, one request a second), keeps answers in `liner_notes` | Tags win per field; never written to files or the index. Misses are kept 7 days; a failed source is never stored as a miss. See §16 |
| `noteMatch.ts` | Pure functions: is this the same song, and which timed lines is this Genius snippet about | Runs on every request, so a replaced `.lrc` can't strand a note |
| `archive.ts` | Album/playlist ZIP download via `yazl`: stored (no deflate), Zip64, filesystem-safe names | |
| `auth.ts` | Users, sessions, invites (Discord-style: expiry, max uses, disable), register/login/password, first-admin bootstrap | Races handled by transaction + row lock |
| `passwords.ts` | scrypt (N=16384, r=8, p=1), `scrypt$N$r$p$salt$hash`, constant-time verify; session tokens (32 random bytes, stored SHA-256); invite codes | No native modules on purpose |
| `social.ts` | Profiles, user search, friendships (request/accept/block), DM threads keyed by the **pair of users**, messages, attachments, read state, badges | Every read re-checks membership |
| `presence.ts` | Heartbeat → `listening_status`; visibility (`everyone/friends/nobody`); listen-along parties (created on demand, one live party per host) | TTLs: `PRESENCE_TTL_SECONDS`=70, `PARTY_TTL_SECONDS`=150 |
| `history.ts` | `play_history` rows (validated), recent, counts, top, recap, clear | The client decides *when* a play counts (§7) |
| `playlists.ts` | Manual + generated ("wrapped") playlists, visibility, members/roles, saves, ordering, covers | `generator`/`generator_key` mark generated lists |
| `favourites.ts` | Hearts on tracks/albums/artists, server-side; one-time import from old localStorage | Kind ↔ id-prefix checked |
| `showcase.ts` + `catalogue.ts` | Profile "featured" lists (3/5/10 slots) from the archive or from Deezer's public catalogue; art proxy (`/api/art/deezer/...`) restricted to `ALLOWED_ART_HOSTS` | |
| `radio.ts` | Stations: probe, SSRF-guarded URLs (`assertSafeUrl`), radio-browser directory search, stream proxy, covers. **No ICY metadata** on purpose | |
| `scrobbles.ts` | Last.fm bridge (API key only): polls connected accounts, `external_plays`, external now-playing in statuses, summaries | Off when `LASTFM_API_KEY` is empty (it is **set** live) |
| `suggestions.ts` | Feature ideas + audio uploads; audio quarantined in `data/suggestions` (magic-byte sniffed) until an admin accepts → moved to `MUSIC_ROOT/SUGGESTION_INBOX` under a server-generated name | |
| `moderation.ts` | Admin live view (ignores visibility settings, intentionally), playback holds, remote commands, notices, sign-out-everywhere, timeouts | |
| `settings.ts` | `app_settings`: maintenance + announcement, cached in memory, read on every request | |
| `images.ts` | Shared upload store for avatars, playlist and station covers: magic-byte type detection (PNG/JPEG/GIF/WebP, **no SVG**), random names, fixed Content-Type | |
| `paths.ts` | `safeJoin` (blocks path escape on every FS read), RFC 6266 `contentDisposition` | |
| `ids.ts`, `text.ts`, `cache.ts`, `build.ts` | Stable ids/normalisation; title/folder/genre/artist parsing + search folding; bounded TTL caches + in-flight dedupe; served-bundle identity for "why is my page stale" | |

---

## 5. HTTP API (all under `/api`)

Responses are JSON. Errors are `{ error, code? }`, with machine codes such as `unauthenticated`, `csrf`,
`maintenance`, `timed_out`, `forbidden` and `invite_expired`.

| Area | Routes |
|---|---|
| Public | `GET health` · `GET auth/context` · `GET auth/me` · `POST auth/login` · `POST auth/register` · `POST auth/logout` · `GET auth/invite/:code` |
| Library (`api.ts`) | `GET stats, scan/status, artists[/:id[/tracks]], albums[/:id], tracks[/:id], search, genres, keys, bpm-range, years, recent, library` · `POST rescan` (Bearer `ADMIN_TOKEN`; **disabled live**, token empty) |
| Media | `GET stream/:id` (range) · `download/:id` · `download/album/:id` · `download/playlist/:id` · `cover/:id?size=` · `lyrics/:id` · `booklet/:albumId/:index` |
| Account | `POST auth/password` · `GET/PATCH profile/me` · `POST/DELETE profile/me/avatar` · `GET avatar/:file` · `GET profile/:username` · `GET users/search` |
| Liner notes | `GET liner-notes/:trackId` (account only, rate-limited per member) |
| Social | `friends` (+ `requests`, `accept`, `block`) · `dm/threads[/:id/messages|read]` · `DELETE dm/messages/:id` · `GET social/badges` · `stickers/{providers,gifs,emojis}` |
| Presence | `PUT presence` (heartbeat) · `GET presence/live` · `GET/PATCH presence/privacy` · `parties/current`, `parties/listen-along`, `parties/:id[/join|leave]` |
| History | `POST history` · `GET history/{recent,counts,top,recap}` · `DELETE history` |
| Favourites | `GET favourites` · `PUT/DELETE favourites/:kind/:id` · `DELETE favourites` · `POST favourites/import` |
| Playlists | CRUD `playlists[/:id]` · tracks add/remove/move · members · save/unsave · cover · `playlists/wrapped[/:generator]` · `GET playlist-cover/:file` |
| Radio | `GET radio` · `POST radio/probe` · `GET radio/search` · CRUD `radio[/:id]` · `GET radio/:id/stream` · cover routes |
| Scrobbles | `GET/PUT/DELETE scrobbles/me` · `DELETE scrobbles/plays` · `GET scrobbles/{recent,top,summary}` |
| Showcase | `GET catalogue/search` · `GET featured/me` · `POST featured/:kind` · reorder/move/slots/art · `GET featured-art/:file` · `GET art/deezer/:type/:hash/:size` |
| Suggestions | `GET suggestions/mine` · `POST suggestions` · `POST suggestions/upload` |
| Admin (role = admin) | invites CRUD · users list/patch/delete · `settings` (+ `maintenance`, `announcement`) · `GET live` · per-user `hold`, `command`, `notice`, `signout`, `timeout` · suggestions list/file/accept/deny |

Social, presence, history, favourites, playlists, radio, scrobbles, showcase, stickers, suggestions and
admin routes are **only registered when `AUTH_ENABLED=true`**.

### Request pipeline (`index.ts`, order matters)
1. `request.user` comes from the `config.cookieName` cookie, using `resolveSession` (SHA-256 lookup).
2. **CSRF**: applies to cookie-authenticated non-GET/HEAD requests. `Origin` must equal self or an
   explicit `CORS_ORIGINS` entry. When there's no Origin, `X-Requested-With: boozie-archive` is required.
3. Non-`/api` requests (static assets, SPA shell) and public paths pass.
4. **Maintenance**: 503 `maintenance` for everyone except admins.
5. `ALLOW_PUBLIC_BROWSE` (off live) opens library GETs only, never `ACCOUNT_ONLY_PREFIXES`.
6. No user → 401. A user with `timeoutUntil` → 403 `timed_out` (they can still log out).
7. A separate hook guards `/api/admin*` on the parsed pathname.

Response headers: `nosniff`, `X-Frame-Options: DENY` and a strict referrer policy on everything. Every
non-media `/api` reply is `no-store` with `Vary: Origin, Cookie`; this fixed Safari showing a stale
signed-in state. Media routes are content-addressed and cached long.

Body limit: 256 KB JSON. Multipart: 1 file, max `SUGGESTION_MAX_BYTES` (150 MB), and each route sets
tighter limits. Connection and request timeouts are 0, so long downloads aren't cut off.

---

## 6. Data model

### Library (in memory, persisted to `data/library-index.json`)
`LibraryIndex { version, root, scannedAt, scanDurationMs, artists[], albums[], tracks[], covers{} }`.
A `Track` carries the path, title, artist(s), album/albumArtist ids, disc/track numbers, year, genres,
duration, format/codec/bitrate/sample rate/bit depth, size, mtime, `lossless`, BPM, key, ISRC, `Credits`,
`ReplayGain`, cover source, lyrics/booklet sidecars. The frontend mirrors it in
`frontend/src/lib/types.ts`; **keep both in sync**.

### PostgreSQL (migrations in `backend/src/db/schema.ts`, tracked in `schema_migrations`)
| Migration | Adds |
|---|---|
| 001_auth | `invites`, `users` (case-insensitive unique username, role user/admin, disabled), `invite_redemptions`, `sessions` |
| 002_social | profile columns; `friendships`; `dm_threads` (unique pair), `dm_messages`, `dm_reads` |
| 003/004 | `app_settings`; `suggestions` (+ content check) |
| 005/006 | `listening_status`, `listen_parties` (one live per host), `listen_party_members`; status + listen-along visibility |
| 007 | `play_history` (bigserial; indexes by user+time / track / artist) |
| 008/010/014 | `playlists`, `playlist_tracks`, `playlist_members`, `playlist_saves`, playlist covers |
| 009/015 | `radio_stations` (+ cover) |
| 011/013 | generated "wrapped" playlists (`generator`, `generator_key`); blend removed |
| 012/019 | moderation: `timeout_until`, `force_pause_at`, playback holds, commands, admin notices |
| 016 | `scrobble_accounts`, `external_plays`, external now-playing columns |
| 017 | `profile_featured`, `profile_showcase` |
| 018 | `favourites` |
| 020–023 | playlist imports, `user_layouts`, `user_devices`, the status's device |
| 024 | `liner_notes`: what Genius and MusicBrainz said about a track; nothing about people |

Each migration runs once, inside a transaction. **A shipped migration is never edited.** Add the next free number.
DDL is written idempotently (`IF NOT EXISTS`, drop and re-add constraints).

---

## 7. Frontend

**Stack:** React 18, react-router 6, TanStack Query 5, Tailwind 3 (custom `ink` palette; `accent-*` and
`glow` are driven by CSS variables written only by `lib/theme.ts`), lucide-react icons. There's no
state library: contexts plus react-query. Vite splits out `react` and `query` vendor chunks.

**Gate order in `App.tsx`:** session loading spinner → `TimedOutPage` → `MaintenancePage` → `AuthPage`
(also `/invite/:code`) → `Layout` with routes:
`/`, `/artists[/:id]`, `/albums[/:id]`, `/tracks`, `/search`, `/radio`, `/library`, `/library/liked`,
`/playlists/:id`, `/recap`, `/friends`, `/messages[/:friendId]`, `/profile`, `/u/:username`,
`/suggestions`, `/settings`, `/maintenance`, `/admin` (`RequireAdmin`). There are legacy redirects from
`/favourites`, `/favorites` and `/playlists` to `/library`; **keep them**, because old links point there.

**API client (`lib/api.ts`):** typed functions grouped by domain. They use `credentials: 'include'` and
set `X-Requested-With: boozie-archive`. Non-2xx responses throw `ApiError(message, status, code)`. Only
declare a JSON content type when a body is actually sent; an empty-body logout once returned 400. The base
URL comes from `VITE_API_BASE_URL`, can be overridden at runtime in Settings (localStorage), and is empty
(same origin) live.

**Player (`context/PlayerContext.tsx`), the most fragile part, tuned for iOS Safari:**
- **Exactly two `<audio>` elements** exist for the app's lifetime (decks A/B for crossfade). Their `src`
  is swapped. Both are unlocked on the first user gesture. `play()` must be reached synchronously from
  the click handler.
- **No Web Audio graph.** `createMediaElementSource` silenced playback on iPhones permanently and was
  removed (EQ and loudness went with it). Levels use `element.volume` (`lib/crossfade.ts`).
  **One owner-approved exception:** the visualizer's tap (`lib/visualizer.ts`). It runs only on
  computers (`visualizerSupported()`: never iOS/iPadOS or a phone browser), is created only inside a
  click on a visualizer button, and resumes its context whenever a deck plays. Don't widen that gate,
  create the tap outside a gesture, or hang processing (EQ, gain) on its graph.
- The Media Session API drives the lock screen. The queue, order and position are one atomic state object.
- **A play counts** after min(4 min, 50% of the duration) of *continuous* listening. Time is accumulated
  from `timeupdate` deltas, and gaps over 2 s count as seeks. Radio (`rd_`) is never logged.
- Device-only settings (crossfade, speed) live in localStorage (`lib/audioSettings.ts`).

**Presence (`context/PresenceContext.tsx`):** heartbeat every 20 s idle and 5 s when hosting a party;
followers poll every 3 s and steer their own player. When nothing is loaded, `now: null` retracts the
status.

**PWA (`public/sw.js`, cache `VERSION = 'v2'`):** navigations are network-first with a shell fallback.
Hashed assets are cache-first. Icons are stale-while-revalidate. Covers are cache-first with a 400-entry
limit. **Audio, downloads, range requests and API JSON are never cached.** Bump `VERSION` whenever the
caching strategy changes. The manifest is standalone with a dark `#06060a` theme. iOS tweaks are in
`index.css`: inputs are at least 16 px on coarse pointers to stop auto-zoom, and there's no overscroll or
double-tap zoom.

**Error containment:** a top-level `ErrorBoundary` handles bad data. Tag data is arbitrary user input, so
render defensively.

---

## 8. Security model (summary of `SECURITY.md`)

Threat model: a small invited community behind Funnel. A hostile *visitor* (a stranger with a link, or a
malicious site a member opens) must not be able to read the library or DMs, or act as a member.

- **CORS**: credentials only for origins explicitly listed. `*` means same-origin only when auth is on.
- **CSRF**: Origin check or the `X-Requested-With` opt-in (§5). The cookie is httpOnly, `SameSite=lax`,
  and `Secure=false` (TLS terminates at Funnel and is plain HTTP behind it).
- **Proxy trust**: `TRUST_PROXY=loopback`. Only `127.0.0.1` (funnel-switch) may set `X-Forwarded-For`,
  which is what keeps the login throttle (`LOGIN_MAX_ATTEMPTS`/`LOGIN_WINDOW_MINUTES`) and invite
  throttle honest.
- **Accounts**: scrypt, constant-time, uniform timing for unknown users. Sessions are random and stored
  as hashes. Admin queries list columns explicitly (never `SELECT u.*`).
- **Files**: `safeJoin` on every filesystem read. Uploads are typed by magic bytes, with no SVG, random
  names and fixed Content-Type. Suggested audio is quarantined outside `MUSIC_ROOT`.
- **Outbound**: media and art host allowlists (`ALLOWED_MEDIA_HOSTS`, `ALLOWED_ART_HOSTS`). The radio
  SSRF guard is `assertSafeUrl`. Redirects are not trusted blindly.
- **Known, accepted**: admins' live view ignores privacy settings (by design, and documented). DMs are
  not end-to-end encrypted. The Postgres password sits in `backend/.env`.

---

## 9. Configuration

All variables are parsed in `backend/src/config.ts`; `backend/.env.example` documents every one. The
live values that matter:

| Var | Live | Meaning |
|---|---|---|
| `HOST` / `PORT` | `0.0.0.0` / `1981` | Listener (pm2 env also sets these) |
| `MUSIC_ROOT` | `/home/admin/ssd/mediausb/music/` | Read-only except `.lrc` sidecars and accepted suggestions |
| `AUTH_ENABLED` | `true` | Requires Postgres; false = no accounts at all |
| `ALLOW_PUBLIC_BROWSE` | `false` | |
| `SERVE_FRONTEND` | `true` | Serves `frontend/dist` |
| `SCAN_ON_START` / `SCAN_INTERVAL_MINUTES` / `SCAN_CONCURRENCY` | `true` / `360` / `4` | |
| `COOKIE_SAMESITE` / `COOKIE_SECURE` | `lax` / `false` | |
| `TRUST_PROXY` | default `loopback` | |
| `LASTFM_API_KEY` | set | Scrobble bridge active |
| `GIPHY_API_KEY` / `TENOR_API_KEY` | empty | GIF tabs hidden; emoji.gg on |
| `ADMIN_TOKEN` | empty | `POST /api/rescan` disabled |
| `LYRICS_ONLINE_ENABLED` / `LYRICS_SAVE_SIDECAR` | default `true` | |
| `GENIUS_ACCESS_TOKEN` | empty until the owner adds it | Lyric notes, samples and covers. Empty = the book button never appears |
| `MUSICBRAINZ_ENABLED` / `LINER_NOTES_TTL_DAYS` | default `true` / `30` | Online credits; days an answer is kept (0 = memory only) |

Frontend build vars: `VITE_API_BASE_URL` (empty), `VITE_SITE_NAME`, `VITE_SITE_TAGLINE`.

---

## 10. Build, run, operate

```bash
# from the repo root
npm run setup                     # install both + build both (first time)
npm run build                     # backend (tsc) + frontend (tsc -b && vite build)
npm run typecheck                 # both, no emit — the main automated check
npm run doctor                    # diagnoses env, DB, music root, build; prints fixes
pm2 restart boozie-archive-api    # after any backend or frontend build
pm2 logs boozie-archive-api       # logs also in logs/api-{out,error}.log
npm --prefix backend run scan     # full re-parse (needed after INDEX_VERSION bumps on big libraries)
npm --prefix backend run admin -- <user> <password>   # create/promote admin (after build)

# development
npm run dev:backend               # tsx watch on :1981
npm run dev:frontend              # Vite :5173, proxies /api → :1981
```

- On boot the server logs which `frontend/dist` bundle it serves (`lib/build.ts`). Compare that bundle
  name with the one the browser loads to diagnose a stale page.
- Postgres backup and restore are covered in `POSTGRES.md`.
- **There is no automated test suite.** Verification is `npm run typecheck`, `npm run build`, curl
  against the running API, and manual checks in a browser, especially **iOS Safari / the installed PWA**
  for anything touching playback.

### Neighbouring services on this Pi (don't disturb)
- `funnel-switch` (pm2, `127.0.0.1:8447`) owns Funnel 443. It routes HTTP to Boozie and everything else
  to coturn for **Veil**. Funnel 8443 (Veil relay) and 10000 (Cardstock on :1980) are separate.
  **Never repoint Funnel ports.**
- Other pm2 apps share the 4 GB Pi. pm2 memory-restarts Boozie at 900 MB; a cold scan is the heaviest
  thing it does.

---

## 11. Current state and open work

- **Uncommitted work in progress** (multi-artist support): `splitArtists`/`ARTIST_JOINER` in `text.ts`;
  `Track.artists` in both `types.ts` files; the scanner uses every artist tag value; `INDEX_VERSION`
  goes 4 → 5 (forces a re-parse); `lyrics.ts` queries LRCLIB with the main artist only. It needs a
  build, a full rescan, and a check that the UI shows multiple artists.
- `FEATURES.md` (the owner's request queue) currently asks to **replace the admin "Listening Now"** with a
  per-user **listening history** (track and time), possibly as a full admin panel overhaul. It's
  brainstorm-first.
- `/api/rescan` is disabled (no `ADMIN_TOKEN`). Rescans happen at boot and every 6 h, or via the CLI.

---

## 12. Conventions observed in the codebase

- **Comments explain *why*, at length**, in plain prose, often recording the bug that motivated a
  decision. Keep that voice, and keep those comments when refactoring.
- **Commit messages**: one imperative sentence in sentence case, user-facing, no prefixes:
  "Stop a track change killing playback, and move the phone's two buttons". British spelling in prose
  and identifiers (`favourites`, `colour`); a US alias appears only where it's a route redirect.
- Route files stay thin; logic goes in `lib/`. Errors are thrown as `AuthError(status, code, message)`
  for an intentional status, and anything else becomes a generic 500.
- SQL is parameterised (`$1`), with explicit column lists. Every write is scoped by `user_id` as well as
  the row id, so a guessed id returns 404 rather than access.
- Strict TypeScript on both sides. Backend ESM imports use the `.js` suffix (NodeNext).
- Features that contact third parties are **opt-in or keyless**, run server-side, and are off when
  their key is missing.

---

## 13. Android app (`mobile/`, branch `claude/android-app`)

A native client for this API — not Navidrome/Subsonic — so tags read exactly as on the site. Details in
`mobile/README.md`.

- **Rust core** (`mobile/core`, UniFFI → Kotlin): ureq + rustls HTTP with a cookie jar, SQLite cache of
  library GETs (offline browse; cleared on sign-out), resumable downloads of the original file via
  `/api/stream/:id` + Range, and the web player's play-count rule (`tracker.rs`), with offline plays queued.
- **Kotlin/Compose UI + Media3** (`mobile/android`): ExoPlayer in a `MediaSessionService`, float output
  so 24-bit isn't truncated, optional bit-perfect USB DAC mode (Android 14+), ReplayGain off by default.
- **Backend contract**: cookie session like the browser; writes carry `X-Requested-With: boozie-archive`
  (the CSRF opt-in for clients with no Origin). Presence/listen-along/holds use the same polling as
  `PresenceContext`. **No backend changes** — but API shape changes now also need
  `mobile/android/.../data/Models.kt` (and `Api.kt`) updated, alongside `frontend/src/lib/types.ts`.
- **CI**: `.github/workflows/android.yml` tests the core, builds the APK, smoke-tests it on an emulator,
  and publishes a pre-release on the branch. The root `.gitignore`'s `data/` rule is overridden for the
  app's `data` package in `mobile/android/.gitignore`.
- **Visualizer**: `playback/AudioTap.kt` wraps the audio sink and only reads decoded buffers (a
  duplicate, never modified), filed by presentation time and read at the sink's playback position.
  Float output and bit-perfect mode are unaffected. Modes match the site (`ui/player/VisualizerMode.kt`).

## 14. Windows app (`desktop/`)

A Tauri 2 (Rust) window that loads the archive itself, so it is the site. Only the local start screen
(`desktop/ui`) can call the app's commands; the remote archive gets no IPC. Navigation is locked to the
saved server's origin, and anything else opens in the default browser. It closes to the tray. CI is
`.github/workflows/windows.yml`: tests, a release build, a smoke test against a stand-in server, and a
pre-release with the portable `.exe`. Site changes reach it without a new build.

Both apps are signed with one key, made by the owner and held in the `BOOZIE_KEYSTORE_*` repository secrets. For
Android it is what lets an update install over the last one, so losing it means everybody reinstalls. On Windows
it is only a mark of origin: the key is self-made, so SmartScreen still warns about an unknown publisher.

## 15. Remote control between a member's devices

`lib/devices.ts` + `routes/devices.ts` (migration `022_user_devices`). Each signed-in client (site, Windows
app, Android app) has a random device id and checks in with `PUT /api/devices/self`: its name, kind,
whether it may be controlled, and a capped snapshot of its playback (track, position, a ≤300-entry queue
window with `offset`). The same request claims the commands queued for it. Another device of the **same
account** lists devices (`GET /api/devices`) and queues commands (`POST /api/devices/:id/commands`,
rate-limited per account). No sockets: delivery is by **long-poll**. A device keeps
`GET /api/devices/self/commands` open and the server answers the moment a command lands (in-memory
waiters, safe because there is one process; ~20 s timeout, then it asks again). A remote long-polls
`GET /api/devices?since=<version>`, which any report bumps. "Play"/"add" commands carry the full tracks.
Devices report `ack` (last command carried out); remotes show a prediction of each action until the ack
arrives. Check-ins (15 s, and on every local change) remain the fallback.

- Site: `context/DevicesContext.tsx`. While remote-controlling, it supplies a stand-in player through
  `PlayerOverrideProvider`, so every `usePlayer()` drives the other device. Anything about this device's
  own audio uses `useLocalPlayer()` (presence, the visualizer, running received commands).
- Android: `playback/Devices.kt`; `Playback.state` shows the remote's state while controlling, and its
  actions route there. `Playback.localState` is always the phone's own.
- Windows app: marks its pages with `window.__BOOZIE_DESKTOP__` (so it names itself) and allows autoplay,
  so a command can start music there before anyone has clicked in the window.

## 16. Liner notes

Notes from Genius that open under the lyric they explain, plus fuller credits in the track details.

- **Matching** (`noteMatch.ts`): Genius gives a note and the snippet it was written on, never the lyrics. The
  snippet is slid over the song's timed words and accepted at 80% shared, in order. Up to four lines, the note
  opens with the first and sits under the last; a longer passage gets it under its first line. A repeated chorus
  repeats its note and number. Anything ambiguous is dropped: no note is better than one under the wrong line.
  Only notes Genius's editors accepted, or the artist verified, are used.
- **Slow sources**: a reply waits at most 2.5 s, then goes out with what there is and `pending: true`; the lookup
  carries on and clients ask again. MusicBrainz often says "busy" (503), so it is retried, within its queue.
- **No timed lyrics, no notes.** The book button is hidden then, for radio, and for songs without notes.
- **Site** (and so Windows): `hooks/useLinerNotes.ts`, `lib/lyricSettings.ts` (on/off, per device, default
  off), `LyricsView`'s `NoteBox`, the book in `NowPlayingScreen`'s actions row. When a box above the current
  line closes, `scrollTop` gives back its height first, so the words don't jump; the panel has
  `overflow-anchor: none` so browsers don't also try.
- **Reading a note** (`Held`, on the site and Android alike): with notes on screen, holding (400 ms), scrolling or
  "Show more" keeps the words and the open note still while the song plays on, until "Back to song", a tap on a
  line, the book or a new song lets go. A finger down holds from the first moment, so a note can't close before a
  touch has turned out to be a hold. Without notes the lyrics behave as they always did.
- **Android**: `LyricsMode.kt` (`NoteBox`, `NotesButton`), `TrackSheet.kt`, `Prefs.linerNotes`. Replies go through
  the core's cache, so what was seen once is there offline.
- **Testing without the real services**: point `GENIUS_API_BASE` and `MUSICBRAINZ_API_BASE` at a stub.
