# Agent Instructions — Boozie Archive

You are working on **Boozie Archive**, a private, invite-only music streaming site that runs **live** on
the owner's Raspberry Pi 5 and is used by real people through Tailscale Funnel. Read `CONTEXT.md` first.
It's the full map of the backend, frontend, data model and deployment. These rules say how to work here.

## 1. Ground rules

1. **Production is this machine.** The working tree is what pm2 serves (`boozie-archive-api`, :1981,
   public via Funnel). A broken build or restart takes the site down for every member. Build and
   typecheck **before** restarting, and never leave the service stopped.
2. **Plan before building features.** For anything beyond a small fix: brainstorm options, ask the
   owner the questions that change the design, propose a plan, then build after approval. Bug fixes
   and small, clearly scoped changes can go straight ahead.
3. **Security and privacy are not negotiable.** Read `SECURITY.md` before touching auth, sessions,
   CORS/CSRF, uploads, file serving, outbound fetches or admin features. Don't weaken an existing
   protection to make something work; find another way or ask.
4. **Don't touch what isn't yours:** the Funnel/serve config and `~/funnel-switch` (shared with Veil's
   coturn and Cardstock), other pm2 apps, Postgres server config, `/etc`, and the music files themselves.
5. **Secrets stay put.** Never print, log, commit or copy values from `backend/.env` (DB password, API
   keys) into code, docs, commits or messages. Refer to variables by name.

## 2. Workflow

```bash
npm run typecheck                         # must pass, both packages
npm run build                             # backend tsc + frontend tsc -b && vite build
pm2 restart boozie-archive-api            # only after a clean build
pm2 logs boozie-archive-api --lines 50    # confirm a clean boot (DB reachable, bundle served)
curl -s http://127.0.0.1:1981/api/health  # smoke test
```

- There's **no test suite**. Verify by typecheck, build, curl against the live API (use a test account
  cookie; never someone else's) and checking the UI. Say plainly what you could and couldn't verify.
  Anything touching playback or the PWA needs the owner to check on **iOS Safari / the installed
  app**; flag it.
- Frontend-only changes don't strictly need a restart: `frontend/dist` is read from disk per request,
  so a rebuild goes live immediately. The boot log's "serving bundle …" line only updates on restart,
  so restart when you want that confirmation.
- When a scanner change needs a re-parse, bump `INDEX_VERSION` and tell the owner a full scan is needed
  (`npm --prefix backend run scan`, or restart: `SCAN_ON_START=true`).
- **Git**: work on the current branch (`claude/music-archive-webapp-q2m06s`). Commit only when asked.
  Messages are one imperative, user-facing sentence in sentence case, no prefix (e.g. "Make the album
  header's actions icon-only"). Don't sweep the owner's unrelated uncommitted changes into your commit;
  stage files explicitly. Don't push unless asked.

## 3. Architecture rules

- **One process.** The library index is in memory. Never enable pm2 cluster mode or add a second
  instance, worker threads holding index state, or an external cache for it.
- **No websockets.** Presence and listen-along are deliberately polling and heartbeats, because iOS
  kills sockets in the background. Keep new real-time features on the same model.
- **Thin routes, logic in `lib/`.** New domain = `lib/<domain>.ts` + `routes/<domain>.ts`, registered in
  `index.ts` (inside the `authEnabled` block if it's about people). Add account-scoped prefixes to
  `ACCOUNT_ONLY_PREFIXES`, and immutable content-addressed media to the `isMedia` cache list.
- **Database changes = a new migration** appended to `backend/src/db/schema.ts` (`020_…`, idempotent
  DDL). Never edit or reorder a shipped migration. Consider the 4 GB Pi: add indexes for new query
  paths, and keep the pool narrow.
- **Types are mirrored.** A change to `backend/src/types.ts` or an API response shape needs the matching
  change in `frontend/src/lib/types.ts` and `frontend/src/lib/api.ts`.
- **Stable IDs.** Never change id derivation (`lib/ids.ts`). Favourites, playlists, history and shared
  links depend on it. Store title/artist alongside ids in new tables, as the existing ones do.

## 4. Security checklist (apply to every change that handles input)

- [ ] Parameterised SQL only, with explicit column lists (never `SELECT *` on `users`).
- [ ] Every read/write of a user-owned row is scoped by `user_id` as well as the row id; a foreign id
      returns 404.
- [ ] Filesystem paths go through `safeJoin`; never build a path from request input.
- [ ] Uploads go through `lib/images.ts` / `lib/suggestions.ts` (magic-byte sniffing, random names,
      size limits). No SVG, no trusting `Content-Type`.
- [ ] Outbound HTTP happens server-side only, to allowlisted hosts (`ALLOWED_MEDIA_HOSTS`,
      `ALLOWED_ART_HOSTS`, `assertSafeUrl` for user-supplied URLs), with timeouts, through `lib/cache.ts`
      when repeatable. New third-party integrations are **opt-in or keyless**, off without their key,
      and never expose users' IPs or keys to the provider or the browser.
- [ ] New state-changing endpoints use non-GET methods (CSRF protection depends on it).
- [ ] Admin-only features live under `/api/admin/` (the guard is path-based) and stay admin-only in the UI.
- [ ] Respect privacy settings (`status_visibility`, `listen_along_visibility`, friendships/blocks) in
      anything that exposes one member's data to another. Admin overrides must be explicit and documented.
- [ ] Don't touch `TRUST_PROXY`, CORS credentials, cookie flags or `no-store` headers without a
      written reason and the owner's agreement.
- [ ] Rate-limit anything a member can spam (follow the message/friend-request/upload limits).

## 5. Frontend rules

- **Player = handle with care** (`context/PlayerContext.tsx`). Keep exactly two persistent `<audio>`
  elements; call `play()` synchronously from the user gesture; **never introduce Web Audio
  (`createMediaElementSource`)**, which silenced iPhones permanently. Don't cache audio or range requests
  in `sw.js`.
- Bump `VERSION` in `public/sw.js` whenever caching rules change.
- Data from tags is arbitrary: render defensively (missing fields, huge strings, odd Unicode, multiple
  artists joined with ` • `).
- Fetch through `lib/api.ts` + react-query hooks; never call `fetch` ad hoc (you'd lose the CSRF header
  and `credentials: 'include'`).
- Styling: Tailwind with the existing `ink` palette and CSS-variable `accent-*`/`glow` tokens. Don't
  hard-code accent colours. Keep inputs ≥16 px on touch, and respect safe-area / `--player-height`.
- Check layouts at phone width (portrait **and** landscape, see the `short:` screen) and desktop.
- Keep legacy route redirects (`/favourites`, `/favorites`, `/playlists`). Members have those links.

## 6. Code style

- Strict TypeScript; no `any` without a comment saying why. Backend imports use `.js` suffixes (NodeNext ESM).
- Match the existing comment voice: block comments explain **why** (the constraint, or the bug that
  forced the design), in full sentences. Preserve such comments when refactoring; update them if the
  reason changes.
- British spelling in prose and new identifiers (`favourites`, `colour`), matching the codebase.
- User-facing copy: short, plain, friendly; no jargon in member-facing screens.
- Prefer small, focused changes. Don't reformat or reorganise files you aren't otherwise changing.

## 7. Communication

- Before risky or hard-to-reverse actions (migrations that drop data, deleting files under `data/`,
  restarts during likely listening hours, anything touching `MUSIC_ROOT`), state the impact and confirm.
- Report outcomes honestly: what changed, how it was verified, what still needs the owner (e.g. "check
  playback on your iPhone"), and any follow-ups. Don't claim something works when you only built it.
- Owner requests waiting in `FEATURES.md` follow the plan-first workflow in §1.2.

## 8. Known gotchas

- `backend/src/lib/lyrics.ts` has literal NUL bytes in a template string, so git shows it as binary.
  Use `\u0000` if you edit that line.
- The Postgres URL is in `backend/.env`; if the server exits at boot, it's almost always the DB: run
  `npm run doctor`.
- "My change isn't showing": check the boot log's served bundle versus the browser's, then the service
  worker (installed PWAs hold the old shell until the next navigation).
- `POST /api/rescan` is disabled (no `ADMIN_TOKEN`). Use the CLI or a restart to rescan.
- Funnel-side issues (site unreachable from outside, but `curl 127.0.0.1:1981` works) are
  `funnel-switch`/Tailscale, not this app. Report them; don't reconfigure.
