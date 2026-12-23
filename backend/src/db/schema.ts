/**
 * Database migrations.
 *
 * Migrations are plain SQL kept in TypeScript so they are part of the compiled
 * output — no file copying step, and `dist/` is self-contained. Each entry runs
 * once, inside a transaction, and is recorded in `schema_migrations`.
 *
 * Never edit a migration that has shipped; add a new one.
 */
export interface Migration {
  id: string;
  sql: string;
}

export const migrations: Migration[] = [
  {
    id: '001_auth',
    sql: /* sql */ `
      -- gen_random_uuid() is built in from PostgreSQL 13; the extension keeps
      -- this working on older servers too.
      CREATE EXTENSION IF NOT EXISTS pgcrypto;

      CREATE TABLE IF NOT EXISTS invites (
        id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        code         text NOT NULL UNIQUE,
        label        text,
        created_by   uuid,
        created_at   timestamptz NOT NULL DEFAULT now(),
        -- NULL means "never expires" / "unlimited uses", as in Discord.
        expires_at   timestamptz,
        max_uses     integer CHECK (max_uses IS NULL OR max_uses > 0),
        uses         integer NOT NULL DEFAULT 0,
        disabled     boolean NOT NULL DEFAULT false
      );

      CREATE TABLE IF NOT EXISTS users (
        id             uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        username       text NOT NULL,
        password_hash  text NOT NULL,
        role           text NOT NULL DEFAULT 'user' CHECK (role IN ('user', 'admin')),
        disabled       boolean NOT NULL DEFAULT false,
        created_at     timestamptz NOT NULL DEFAULT now(),
        last_login_at  timestamptz,
        invite_id      uuid REFERENCES invites(id) ON DELETE SET NULL
      );

      -- Usernames are compared case-insensitively: "Boozie" and "boozie" are
      -- the same account, and only one of them can exist.
      CREATE UNIQUE INDEX IF NOT EXISTS users_username_lower_key
        ON users (lower(username));

      ALTER TABLE invites
        DROP CONSTRAINT IF EXISTS invites_created_by_fkey;
      ALTER TABLE invites
        ADD CONSTRAINT invites_created_by_fkey
        FOREIGN KEY (created_by) REFERENCES users(id) ON DELETE SET NULL;

      CREATE TABLE IF NOT EXISTS invite_redemptions (
        id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        invite_id  uuid NOT NULL REFERENCES invites(id) ON DELETE CASCADE,
        user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        created_at timestamptz NOT NULL DEFAULT now(),
        ip         text
      );

      CREATE INDEX IF NOT EXISTS invite_redemptions_invite_idx
        ON invite_redemptions (invite_id);

      CREATE TABLE IF NOT EXISTS sessions (
        id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        user_id      uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        -- Only the SHA-256 of the token is stored: a database dump can never be
        -- replayed as a live session.
        token_hash   text NOT NULL UNIQUE,
        created_at   timestamptz NOT NULL DEFAULT now(),
        expires_at   timestamptz NOT NULL,
        last_seen_at timestamptz NOT NULL DEFAULT now(),
        user_agent   text,
        ip           text
      );

      CREATE INDEX IF NOT EXISTS sessions_user_idx ON sessions (user_id);
      CREATE INDEX IF NOT EXISTS sessions_expires_idx ON sessions (expires_at);
    `,
  },
  {
    id: '002_social',
    sql: /* sql */ `
      -- Profile customisation. Avatars are URLs on an allowlisted host (the
      -- same providers the GIF picker searches), so animated avatars work
      -- without this server storing or proxying user uploads.
      ALTER TABLE users ADD COLUMN IF NOT EXISTS display_name text;
      ALTER TABLE users ADD COLUMN IF NOT EXISTS bio text;
      ALTER TABLE users ADD COLUMN IF NOT EXISTS avatar_url text;
      ALTER TABLE users ADD COLUMN IF NOT EXISTS accent_color text;
      ALTER TABLE users ADD COLUMN IF NOT EXISTS profile_updated_at timestamptz;

      CREATE TABLE IF NOT EXISTS friendships (
        id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        requester_id  uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        addressee_id  uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        status        text NOT NULL CHECK (status IN ('pending', 'accepted', 'blocked')),
        -- Who pressed block; NULL unless status = 'blocked'.
        blocked_by    uuid REFERENCES users(id) ON DELETE CASCADE,
        created_at    timestamptz NOT NULL DEFAULT now(),
        updated_at    timestamptz NOT NULL DEFAULT now(),
        CONSTRAINT friendships_not_self CHECK (requester_id <> addressee_id)
      );

      -- One row per pair of people, whichever direction the request went.
      CREATE UNIQUE INDEX IF NOT EXISTS friendships_pair_key
        ON friendships (least(requester_id, addressee_id), greatest(requester_id, addressee_id));
      CREATE INDEX IF NOT EXISTS friendships_addressee_idx ON friendships (addressee_id, status);
      CREATE INDEX IF NOT EXISTS friendships_requester_idx ON friendships (requester_id, status);

      -- Direct message threads. user_a < user_b keeps one canonical row per
      -- pair, so looking a thread up never depends on who opened it.
      CREATE TABLE IF NOT EXISTS dm_threads (
        id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        user_a          uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        user_b          uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        created_at      timestamptz NOT NULL DEFAULT now(),
        last_message_at timestamptz,
        CONSTRAINT dm_threads_ordered CHECK (user_a < user_b)
      );

      CREATE UNIQUE INDEX IF NOT EXISTS dm_threads_pair_key ON dm_threads (user_a, user_b);

      CREATE TABLE IF NOT EXISTS dm_messages (
        id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        thread_id  uuid NOT NULL REFERENCES dm_threads(id) ON DELETE CASCADE,
        sender_id  uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        body       text,
        -- A shared album/artist/track, or a GIF/emoji from the picker.
        attachment jsonb,
        created_at timestamptz NOT NULL DEFAULT now(),
        deleted_at timestamptz,
        CONSTRAINT dm_messages_not_empty CHECK (body IS NOT NULL OR attachment IS NOT NULL)
      );

      CREATE INDEX IF NOT EXISTS dm_messages_thread_idx
        ON dm_messages (thread_id, created_at DESC);

      -- Read state per person per thread, for the unread badge.
      CREATE TABLE IF NOT EXISTS dm_reads (
        thread_id    uuid NOT NULL REFERENCES dm_threads(id) ON DELETE CASCADE,
        user_id      uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        last_read_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (thread_id, user_id)
      );
    `,
  },
  {
    id: '003_site_settings_and_suggestions',
    sql: /* sql */ `
      -- Small key/value store for things an admin flips at runtime:
      -- maintenance mode and the global announcement.
      CREATE TABLE IF NOT EXISTS app_settings (
        key        text PRIMARY KEY,
        value      jsonb NOT NULL,
        updated_at timestamptz NOT NULL DEFAULT now(),
        updated_by uuid REFERENCES users(id) ON DELETE SET NULL
      );

      -- Member suggestions: a feature idea, or an audio file proposed for the
      -- collection. Uploaded files are quarantined outside MUSIC_ROOT until an
      -- admin accepts them, so nothing unreviewed is ever scanned or served.
      CREATE TABLE IF NOT EXISTS suggestions (
        id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        user_id     uuid REFERENCES users(id) ON DELETE SET NULL,
        kind        text NOT NULL CHECK (kind IN ('feature', 'track')),
        body        text,
        -- What the member called it, kept only for display.
        file_name   text,
        -- Random name in the quarantine directory; never user-controlled.
        stored_file text,
        mime        text,
        bytes       bigint,
        status      text NOT NULL DEFAULT 'pending'
                    CHECK (status IN ('pending', 'accepted', 'denied')),
        review_note text,
        reviewed_by uuid REFERENCES users(id) ON DELETE SET NULL,
        reviewed_at timestamptz,
        -- Where it landed in the library once accepted.
        library_path text,
        created_at  timestamptz NOT NULL DEFAULT now(),
        CONSTRAINT suggestions_has_content
          CHECK (body IS NOT NULL OR stored_file IS NOT NULL)
      );

      CREATE INDEX IF NOT EXISTS suggestions_status_idx
        ON suggestions (status, created_at DESC);
      CREATE INDEX IF NOT EXISTS suggestions_user_idx ON suggestions (user_id);
    `,
  },
  {
    id: '004_suggestion_content_check',
    sql: /* sql */ `
      -- Denying an upload deletes the file and clears stored_file, which left a
      -- track suggestion carrying neither a body nor a file. A track row is
      -- meaningful on its own — it still records who proposed what, and when —
      -- so the constraint now allows it.
      ALTER TABLE suggestions DROP CONSTRAINT IF EXISTS suggestions_has_content;
      ALTER TABLE suggestions ADD CONSTRAINT suggestions_has_content
        CHECK (body IS NOT NULL OR stored_file IS NOT NULL OR kind = 'track');
    `,
  },
  {
    id: '005_presence_and_parties',
    sql: /* sql */ `
      -- Who may see what you are listening to. 'friends' is the default: the
      -- feature is for friends, and an account that never opens settings should
      -- not end up broadcasting to the whole invite list.
      ALTER TABLE users ADD COLUMN IF NOT EXISTS status_visibility text NOT NULL DEFAULT 'friends';
      ALTER TABLE users DROP CONSTRAINT IF EXISTS users_status_visibility_check;
      ALTER TABLE users ADD CONSTRAINT users_status_visibility_check
        CHECK (status_visibility IN ('everyone', 'friends', 'nobody'));

      -- Opt out of listen-along invites without hiding your status.
      ALTER TABLE users ADD COLUMN IF NOT EXISTS allow_party_invites boolean NOT NULL DEFAULT true;

      /*
       * The current track, one row per person, overwritten on every heartbeat.
       *
       * The track is denormalised rather than joined against the library: the
       * index lives in memory in the API process and is rebuilt by a rescan, so
       * a status that outlived a re-tag still renders instead of going blank.
       * Staleness is decided at read time from updated_at, so a browser that
       * disappears (closed lid, dead battery) simply stops being "live" —
       * nothing has to run to clean up after it.
       */
      CREATE TABLE IF NOT EXISTS listening_status (
        user_id    uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
        track_id   text NOT NULL,
        title      text NOT NULL,
        artist     text NOT NULL,
        album      text,
        album_id   text,
        cover_id   text,
        duration   double precision,
        position   double precision NOT NULL DEFAULT 0,
        is_playing boolean NOT NULL DEFAULT false,
        updated_at timestamptz NOT NULL DEFAULT now()
      );

      CREATE INDEX IF NOT EXISTS listening_status_updated_idx ON listening_status (updated_at DESC);

      -- A listen-along session. The host's player is the source of truth; the
      -- row is the mirror everyone else reads.
      CREATE TABLE IF NOT EXISTS listen_parties (
        id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        host_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        track_id    text,
        title       text,
        artist      text,
        album       text,
        album_id    text,
        cover_id    text,
        duration    double precision,
        position    double precision NOT NULL DEFAULT 0,
        is_playing  boolean NOT NULL DEFAULT false,
        -- When the position above was sampled, so a guest can work out where
        -- the host is now, rather than where they were when the row was written.
        position_at timestamptz NOT NULL DEFAULT now(),
        created_at  timestamptz NOT NULL DEFAULT now(),
        updated_at  timestamptz NOT NULL DEFAULT now(),
        ended_at    timestamptz
      );

      -- At most one live party per host; ended ones keep their row for the
      -- invite messages that point at them.
      CREATE UNIQUE INDEX IF NOT EXISTS listen_parties_one_live_per_host
        ON listen_parties (host_id) WHERE ended_at IS NULL;

      CREATE TABLE IF NOT EXISTS listen_party_members (
        party_id     uuid NOT NULL REFERENCES listen_parties(id) ON DELETE CASCADE,
        user_id      uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        joined_at    timestamptz NOT NULL DEFAULT now(),
        last_seen_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (party_id, user_id)
      );

      CREATE INDEX IF NOT EXISTS listen_party_members_user_idx ON listen_party_members (user_id);
    `,
  },
  {
    id: '006_listen_along_visibility',
    sql: /* sql */ `
      /*
       * Listening along is now something people join from your profile rather
       * than something you invite them to, so the yes/no invite switch becomes
       * an audience — the same shape as the status setting next to it.
       */
      ALTER TABLE users ADD COLUMN IF NOT EXISTS listen_along_visibility text NOT NULL DEFAULT 'friends';
      ALTER TABLE users DROP CONSTRAINT IF EXISTS users_listen_along_visibility_check;
      ALTER TABLE users ADD CONSTRAINT users_listen_along_visibility_check
        CHECK (listen_along_visibility IN ('everyone', 'friends', 'nobody'));

      -- Anyone who had turned invites off had said no; keep them at no.
      UPDATE users SET listen_along_visibility = 'nobody'
       WHERE allow_party_invites = false;

      ALTER TABLE users DROP COLUMN IF EXISTS allow_party_invites;
    `,
  },
  {
    id: '007_play_history',
    sql: /* sql */ `
      /*
       * One row per play, the way a scrobble works.
       *
       * The track labels are denormalised on purpose. The library index is
       * rebuilt from the files on every rescan, and ids are derived from the
       * path — so a re-tag, a rename or a reorganise would leave a history of
       * rows pointing at nothing. Keeping what was playing at the time means
       * the log stays readable whatever happens to the files afterwards.
       */
      CREATE TABLE IF NOT EXISTS play_history (
        id         bigserial PRIMARY KEY,
        user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        track_id   text NOT NULL,
        title      text NOT NULL,
        artist     text NOT NULL,
        album      text,
        album_id   text,
        -- How far they actually got, and whether the track ran to its end.
        ms_played  integer NOT NULL DEFAULT 0,
        completed  boolean NOT NULL DEFAULT false,
        played_at  timestamptz NOT NULL DEFAULT now()
      );

      -- "What did I play recently" and the recap both read this way.
      CREATE INDEX IF NOT EXISTS play_history_user_time_idx
        ON play_history (user_id, played_at DESC);
      -- Play counts per track, and "how often have I played this".
      CREATE INDEX IF NOT EXISTS play_history_user_track_idx
        ON play_history (user_id, track_id);
      CREATE INDEX IF NOT EXISTS play_history_user_artist_idx
        ON play_history (user_id, artist);
    `,
  },
  {
    id: '008_playlists',
    sql: /* sql */ `
      CREATE TABLE IF NOT EXISTS playlists (
        id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        owner_id      uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        name          text NOT NULL,
        description   text,
        /*
         * Who can open it. 'friends' is the default for the same reason the
         * status setting defaults there: an archive this small is social, but
         * nothing should become visible without someone choosing it.
         */
        visibility    text NOT NULL DEFAULT 'friends'
                      CHECK (visibility IN ('everyone', 'friends', 'private')),
        /** When true, the owner's friends may add and remove tracks too. */
        collaborative boolean NOT NULL DEFAULT false,
        /*
         * Generated playlists — Blend — are rebuilt from listening history
         * rather than edited by hand, so they are marked and their second
         * member is recorded.
         */
        kind          text NOT NULL DEFAULT 'manual' CHECK (kind IN ('manual', 'blend')),
        blend_with    uuid REFERENCES users(id) ON DELETE CASCADE,
        created_at    timestamptz NOT NULL DEFAULT now(),
        updated_at    timestamptz NOT NULL DEFAULT now()
      );

      CREATE INDEX IF NOT EXISTS playlists_owner_idx ON playlists (owner_id, updated_at DESC);
      -- One blend per pair, so opening it twice doesn't make a second copy.
      CREATE UNIQUE INDEX IF NOT EXISTS playlists_blend_pair_key
        ON playlists (least(owner_id, blend_with), greatest(owner_id, blend_with))
        WHERE kind = 'blend';

      CREATE TABLE IF NOT EXISTS playlist_tracks (
        playlist_id uuid NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
        /*
         * Track ids come from the library index, not a table, so there is no
         * foreign key to hang this on — the labels are kept alongside for the
         * same reason the play log keeps them: a rescan can change an id.
         */
        track_id    text NOT NULL,
        title       text NOT NULL,
        artist      text NOT NULL,
        album       text,
        album_id    text,
        duration    double precision,
        position    integer NOT NULL,
        added_by    uuid REFERENCES users(id) ON DELETE SET NULL,
        added_at    timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (playlist_id, track_id)
      );

      CREATE INDEX IF NOT EXISTS playlist_tracks_order_idx
        ON playlist_tracks (playlist_id, position);
    `,
  },
  {
    id: '009_radio',
    sql: /* sql */ `
      /*
       * Internet radio stations.
       *
       * Curated rather than mirrored: an admin adds a station and everyone
       * sees it. There is no per-user list, and nothing here is derived from
       * the library index — a station is a URL that plays forever, not a file.
       */
      CREATE TABLE IF NOT EXISTS radio_stations (
        id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        name         text NOT NULL,
        stream_url   text NOT NULL,
        homepage_url text,
        favicon_url  text,
        /* What the stream said it was when it was added, for the badge. */
        codec        text,
        bitrate      integer,
        country      text,
        tags         text[] NOT NULL DEFAULT '{}',
        /* Hand-ordered by the admin; ties fall back to the name. */
        sort_order   integer NOT NULL DEFAULT 0,
        disabled     boolean NOT NULL DEFAULT false,
        added_by     uuid REFERENCES users(id) ON DELETE SET NULL,
        created_at   timestamptz NOT NULL DEFAULT now(),
        updated_at   timestamptz NOT NULL DEFAULT now()
      );

      -- The same stream added twice would be two tiles playing the same thing.
      CREATE UNIQUE INDEX IF NOT EXISTS radio_stations_url_key
        ON radio_stations (stream_url);

      CREATE INDEX IF NOT EXISTS radio_stations_order_idx
        ON radio_stations (sort_order, name);

      /*
       * One example station, so a fresh install has something to press.
       * Only on an empty table — deleting it should not bring it back.
       */
      INSERT INTO radio_stations (name, stream_url, homepage_url, codec, bitrate, country, tags)
      SELECT 'Willy', 'https://audio-streaming.willy.radio/willy.mp3',
             'https://www.willy.radio/', 'MP3', 128, 'Belgium',
             ARRAY['rock', 'pop', 'belgian']
      WHERE NOT EXISTS (SELECT 1 FROM radio_stations);
    `,
  },
  {
    id: '010_playlist_members',
    sql: /* sql */ `
      /*
       * Who has been let into a playlist, and what they may do there.
       *
       * This replaces the old collaborative flag, which meant "any friend of
       * mine can edit this" — one switch covering everyone, with no way to let
       * one person listen and another person contribute. Membership is now
       * named: a viewer can open and download it, a collaborator can also
       * change what is in it.
       *
       * Visibility still decides who can find it at all; a member is an
       * explicit grant on top, which is how somebody gets into a private list.
       */
      CREATE TABLE IF NOT EXISTS playlist_members (
        playlist_id uuid NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
        user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        role        text NOT NULL DEFAULT 'viewer'
                    CHECK (role IN ('viewer', 'collaborator')),
        added_by    uuid REFERENCES users(id) ON DELETE SET NULL,
        added_at    timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (playlist_id, user_id)
      );

      CREATE INDEX IF NOT EXISTS playlist_members_user_idx
        ON playlist_members (user_id);

      /* An uploaded cover. Null falls back to the first track's album art. */
      ALTER TABLE playlists ADD COLUMN IF NOT EXISTS cover_url text;

      /*
       * Anyone who had a collaborative playlist keeps it, but its friends have
       * to be invited by name now. There is no honest automatic conversion:
       * "all my friends" is not a list of people, and inventing one would hand
       * out edit rights nobody asked for.
       */
      ALTER TABLE playlists DROP COLUMN IF EXISTS collaborative;
    `,
  },
  {
    id: '011_wrapped',
    sql: /* sql */ `
      /*
       * Generated "your listening" playlists — the Wrapped/Replay idea, built
       * from the play log rather than by hand.
       *
       * They are ordinary playlists with a generator recorded, so they share
       * everything: sharing, covers, the player, the download button. What the
       * generator column buys is knowing which one to rebuild and when.
       *
       * generator_key pins a generator to a period where that matters — the
       * year for a time capsule — so next year's is a new playlist rather than
       * this one being overwritten.
       */
      ALTER TABLE playlists DROP CONSTRAINT IF EXISTS playlists_kind_check;
      ALTER TABLE playlists
        ADD CONSTRAINT playlists_kind_check
        CHECK (kind IN ('manual', 'blend', 'wrapped'));

      ALTER TABLE playlists ADD COLUMN IF NOT EXISTS generator text;
      ALTER TABLE playlists ADD COLUMN IF NOT EXISTS generator_key text;

      -- One per person per generator per period, so opening it twice does not
      -- make a second copy.
      CREATE UNIQUE INDEX IF NOT EXISTS playlists_generator_key
        ON playlists (owner_id, generator, COALESCE(generator_key, ''))
        WHERE kind = 'wrapped';
    `,
  },
  {
    id: '012_moderation',
    sql: /* sql */ `
      /*
       * Temporary timeouts, as distinct from the permanent disabled flag.
       *
       * A disabled account is over; a timeout expires on its own, so nobody has
       * to remember to undo it. Null means no timeout — a past timestamp is the
       * same thing and costs nothing to leave lying around.
       */
      ALTER TABLE users ADD COLUMN IF NOT EXISTS timeout_until timestamptz;

      /*
       * When an admin last asked this account's player to stop.
       *
       * The client already polls its presence a few times a minute, so the
       * instruction rides along on a request that was happening anyway rather
       * than needing a socket of its own. The client acts on any stamp newer
       * than the last one it saw.
       */
      ALTER TABLE listening_status ADD COLUMN IF NOT EXISTS force_pause_at timestamptz;
    `,
  },
  {
    id: '013_drop_blend',
    sql: /* sql */ `
      /*
       * Blend is gone.
       *
       * The rows go with it: a generated playlist has nothing in it that was
       * not derived from the play log, so there is nothing to preserve and
       * leaving them would strand playlists nobody can open or rebuild.
       */
      DELETE FROM playlists WHERE kind = 'blend';

      DROP INDEX IF EXISTS playlists_blend_pair_key;

      ALTER TABLE playlists DROP CONSTRAINT IF EXISTS playlists_kind_check;
      ALTER TABLE playlists
        ADD CONSTRAINT playlists_kind_check
        CHECK (kind IN ('manual', 'wrapped'));

      ALTER TABLE playlists DROP COLUMN IF EXISTS blend_with;
    `,
  },
  {
    id: '014_playlist_saves',
    sql: /* sql */ `
      /*
       * Playlists somebody has kept.
       *
       * Until now a playlist appeared in your library the moment it was public,
       * or friends-only and made by a friend — you never chose it and could not
       * get rid of it. Being able to *open* something and wanting it *in your
       * library* are different things, and this is the second one.
       *
       * Visibility still decides what you can reach. This decides what you see
       * when you open Playlists.
       */
      CREATE TABLE IF NOT EXISTS playlist_saves (
        user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        playlist_id uuid NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
        saved_at    timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (user_id, playlist_id)
      );

      CREATE INDEX IF NOT EXISTS playlist_saves_user_idx
        ON playlist_saves (user_id, saved_at DESC);
    `,
  },
  {
    id: '015_station_cover',
    sql: /* sql */ `
      /*
       * Artwork an admin uploaded for a station.
       *
       * Separate from favicon_url, which is whatever a directory happened to
       * supply: that one is a remote URL that can rot or go missing, this one
       * is ours. It wins when both exist.
       */
      ALTER TABLE radio_stations ADD COLUMN IF NOT EXISTS cover_url text;
    `,
  },
  {
    id: '016_scrobbles',
    sql: /* sql */ `
      /*
       * Listening that happened somewhere else.
       *
       * Last.fm is the bridge: whatever someone scrobbles from Spotify, Apple
       * Music, Tidal or a desktop player lands in one place we can read with
       * nothing but an API key. One connection per person per provider, so a
       * second bridge can be added later without touching this schema.
       *
       * last_scrobble_at is the watermark the poller asks from, so a restart
       * picks up where it left off instead of re-reading a whole history.
       */
      CREATE TABLE IF NOT EXISTS scrobble_accounts (
        user_id          uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        provider         text NOT NULL,
        username         text NOT NULL,
        label            text NOT NULL DEFAULT 'Last.fm',
        enabled          boolean NOT NULL DEFAULT true,
        connected_at     timestamptz NOT NULL DEFAULT now(),
        last_polled_at   timestamptz,
        last_scrobble_at timestamptz,
        last_error       text,
        PRIMARY KEY (user_id, provider)
      );

      /*
       * Outside plays are their own table, not a column on play_history.
       *
       * Top Tracks, the recap and every generated playlist read play_history
       * and expect a library id they can open. A source column would mean
       * every one of those queries needs a filter, and the day one is missed
       * a Wrapped playlist fills with tracks nobody here can play. A separate
       * table makes that impossible rather than merely unlikely.
       *
       * The unique key is what lets the poller overlap its window: asking for
       * the last few minutes again re-inserts nothing.
       */
      CREATE TABLE IF NOT EXISTS external_plays (
        id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        provider   text NOT NULL,
        title      text NOT NULL,
        artist     text NOT NULL,
        album      text,
        image_url  text,
        played_at  timestamptz NOT NULL,
        UNIQUE (user_id, provider, played_at, title)
      );

      CREATE INDEX IF NOT EXISTS external_plays_user_idx
        ON external_plays (user_id, played_at DESC);

      /*
       * Where a status came from. The archive's own player knows exactly what
       * it is doing right now; a polled scrobble is up to a minute stale, so
       * the two need telling apart to decide which one wins.
       */
      ALTER TABLE listening_status
        ADD COLUMN IF NOT EXISTS source text NOT NULL DEFAULT 'archive';
    `,
  },
  {
    id: '017_profile_showcase',
    sql: /* sql */ `
      /*
       * The profile showcase: somebody's featured tracks, artists and albums.
       *
       * A pick is not limited to music this archive holds. Half the point of
       * saying what your favourite album is, is that it might be one nobody
       * here has a file for, so a row carries either a library id or a
       * reference into a public catalogue.
       *
       * Labels are stored alongside either way. For a catalogue pick there is
       * nowhere else for them to live, and for a library pick it means a
       * re-scan that moves an id leaves the showcase readable instead of
       * blank. Same reasoning as playlist_tracks and play_history.
       */
      CREATE TABLE IF NOT EXISTS profile_featured (
        id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        kind       text NOT NULL CHECK (kind IN ('track', 'artist', 'album')),
        position   integer NOT NULL,

        source     text NOT NULL CHECK (source IN ('archive', 'deezer')),
        -- An ar_/al_/tr_ id when source is 'archive'. No foreign key: ids come
        -- from the in-memory index, which is why playlist_tracks has none either.
        library_id text,
        -- The catalogue's own id when source is 'deezer', so a pick can be
        -- re-resolved later if its labels or artwork need refreshing.
        source_id  text,

        title      text NOT NULL,
        subtitle   text,

        /*
         * Artwork.
         *
         * art_ref is a reference, never a URL — something like
         * 'deezer:cover:<32 hex>' which this server turns into a request to
         * its own cache. Storing a remote URL would mean every viewer's
         * browser fetching it directly and handing their IP to the CDN, which
         * is the thing ALLOWED_MEDIA_HOSTS exists to prevent.
         *
         * custom_art_url is an upload of the owner's own, and wins over it.
         */
        art_ref        text,
        custom_art_url text,

        created_at timestamptz NOT NULL DEFAULT now()
      );

      /*
       * Ordering only, deliberately not unique on (user_id, kind, position):
       * a reorder rewrites every position in one statement, which would trip a
       * unique index halfway through. playlist_tracks_order_idx is the same.
       */
      CREATE INDEX IF NOT EXISTS profile_featured_order_idx
        ON profile_featured (user_id, kind, position);

      -- The same thing twice in one list is always a mistake.
      CREATE UNIQUE INDEX IF NOT EXISTS profile_featured_archive_key
        ON profile_featured (user_id, kind, library_id) WHERE library_id IS NOT NULL;
      CREATE UNIQUE INDEX IF NOT EXISTS profile_featured_source_key
        ON profile_featured (user_id, kind, source_id) WHERE source_id IS NOT NULL;

      /*
       * How many of each to show. Three separate sizes rather than one, so a
       * top 10 of tracks can sit beside a top 3 of albums.
       *
       * Its own table rather than three more columns on users: these belong to
       * the showcase, and users has already collected one vestigial column
       * nobody reads. Rows are created on first edit, and every read
       * COALESCEs to the defaults, so nothing needs backfilling.
       */
      CREATE TABLE IF NOT EXISTS profile_showcase (
        user_id      uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
        track_slots  smallint NOT NULL DEFAULT 5 CHECK (track_slots IN (3, 5, 10)),
        artist_slots smallint NOT NULL DEFAULT 5 CHECK (artist_slots IN (3, 5, 10)),
        album_slots  smallint NOT NULL DEFAULT 5 CHECK (album_slots IN (3, 5, 10)),
        updated_at   timestamptz NOT NULL DEFAULT now()
      );
    `,
  },
  {
    id: '018_favourites',
    sql: /* sql */ `
      /*
       * Favourites, at last kept by the server.
       *
       * These lived in localStorage until now, which meant they were really
       * per-browser rather than per-person: hearting an album on a phone left
       * no trace on a laptop, and the page had to admit as much in its own
       * subtitle. Anything calling itself a library has to follow the account.
       *
       * Only ids are stored. They come from the in-memory index, so there is
       * no foreign key here for the same reason playlist_tracks has none, and
       * a row whose id stops resolving is kept rather than deleted — a rescan
       * that moves an id should not quietly throw away what somebody saved.
       *
       * The primary key is what makes hearting twice a no-op, and what lets
       * the one-time import from the browser be re-run safely.
       */
      CREATE TABLE IF NOT EXISTS favourites (
        user_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        kind       text NOT NULL CHECK (kind IN ('track', 'album', 'artist')),
        item_id    text NOT NULL,
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (user_id, kind, item_id)
      );

      CREATE INDEX IF NOT EXISTS favourites_user_idx
        ON favourites (user_id, kind, created_at DESC);
    `,
  },
  {
    id: '019_playback_holds',
    sql: /* sql */ `
      /*
       * Admin control over a listener's player, kept on the account.
       *
       * These live on users rather than listening_status, which is the whole
       * point of the change. A listening_status row only exists while somebody
       * is playing something, so the old force_pause_at could 404 on anyone
       * between tracks — most likely exactly when an admin reached for it,
       * since the panel they were looking at was up to twenty seconds stale.
       * An account always exists, so an admin can always act on a person.
       *
       * A hold is a state, not an event. force_pause_at was a single stamp the
       * client applied once and then forgot, so pressing play again defeated it
       * permanently and nothing would ever pause them a second time. A hold has
       * an end: the player stays paused until it passes, and it lifts itself so
       * nobody has to remember to undo it — the same reasoning as timeout_until
       * above it. The reason travels with it so the listener is told why rather
       * than left thinking the archive broke.
       */
      ALTER TABLE users ADD COLUMN IF NOT EXISTS playback_hold_until  timestamptz;
      ALTER TABLE users ADD COLUMN IF NOT EXISTS playback_hold_reason text;

      /*
       * One-shot instructions to a player: skip the track, or stop and clear.
       *
       * Unlike a hold these really are events, so they keep the stamp-based
       * shape force_pause_at used: the client acts on any stamp newer than the
       * last one it saw, which makes a repeated command idempotent within one
       * poll and replayable afterwards.
       */
      ALTER TABLE users ADD COLUMN IF NOT EXISTS playback_command    text;
      ALTER TABLE users ADD COLUMN IF NOT EXISTS playback_command_at timestamptz;

      /*
       * A note to one person, as opposed to the site-wide announcement.
       * Same stamp-and-dedupe shape, so it shows once rather than on every
       * poll for as long as it is set.
       */
      ALTER TABLE users ADD COLUMN IF NOT EXISTS admin_notice    text;
      ALTER TABLE users ADD COLUMN IF NOT EXISTS admin_notice_at timestamptz;

      /*
       * listening_status.force_pause_at is deliberately left in place. Nothing
       * writes it any more, but dropping a column is the one migration you
       * cannot walk back, and it costs nothing to keep until the hold path has
       * had some real use.
       */
    `,
  },
  {
    id: '020_playlist_imports',
    sql: /* sql */ `
      /*
       * Where an imported playlist came from, so importing it again updates
       * the same playlist instead of making a second copy. Both null for
       * every playlist made here. Nothing is dropped or rewritten.
       */
      ALTER TABLE playlists ADD COLUMN IF NOT EXISTS import_source text;
      ALTER TABLE playlists ADD COLUMN IF NOT EXISTS import_key    text;
      CREATE UNIQUE INDEX IF NOT EXISTS playlists_import_key_idx
        ON playlists (owner_id, import_source, import_key)
        WHERE import_key IS NOT NULL;
    `,
  },
  {
    id: '021_user_layouts',
    sql: /* sql */ `
      /*
       * Each member's own arrangement of Home and Library (lib/home.ts): one
       * small JSON document, kept on the account so the site and the app show
       * the same layout. Its own table rather than a column on users, because
       * the session lookup reads the whole users row on every request.
       */
      CREATE TABLE IF NOT EXISTS user_layouts (
        user_id    uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
        layout     jsonb NOT NULL,
        updated_at timestamptz NOT NULL DEFAULT now()
      );
    `,
  },
  {
    id: '022_user_devices',
    sql: /* sql */ `
      /*
       * Remote control between a member's own devices (lib/devices.ts). Each
       * signed-in app or browser reports itself and what it's playing; another
       * device of the same account can then send it commands. Polling only, like
       * presence: no sockets.
       */
      CREATE TABLE IF NOT EXISTS user_devices (
        user_id          uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        device_id        text NOT NULL,
        name             text NOT NULL,
        kind             text NOT NULL CHECK (kind IN ('android', 'windows', 'web')),
        controllable     boolean NOT NULL DEFAULT true,
        state            jsonb,
        seen_at          timestamptz NOT NULL DEFAULT now(),
        controlled_until timestamptz,
        PRIMARY KEY (user_id, device_id)
      );
      CREATE TABLE IF NOT EXISTS device_commands (
        id          bigserial PRIMARY KEY,
        user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        device_id   text NOT NULL,
        command     text NOT NULL,
        args        jsonb,
        created_at  timestamptz NOT NULL DEFAULT now()
      );
      CREATE INDEX IF NOT EXISTS device_commands_target ON device_commands (user_id, device_id, id);
    `,
  },
  {
    id: '023_status_device',
    sql: /* sql */ `
      /*
       * Which of the member's devices wrote their listening status. With one
       * row per account, an idle device's heartbeat used to overwrite the one
       * actually playing (lib/presence.ts heartbeat).
       */
      ALTER TABLE listening_status ADD COLUMN IF NOT EXISTS device_id text;
    `,
  },
  {
    id: '024_liner_notes',
    sql: /* sql */ `
      /*
       * What Genius and MusicBrainz said about a track (lib/linerNotes.ts), so
       * a song is looked up once a month rather than every time it's opened.
       * About songs, never about people. Track ids aren't rows anywhere, so
       * the title and artist asked about sit beside the id: a retagged file is
       * then noticed and asked about again.
       */
      CREATE TABLE IF NOT EXISTS liner_notes (
        track_id   text PRIMARY KEY,
        title      text NOT NULL,
        artist     text NOT NULL,
        payload    jsonb NOT NULL,
        status     text NOT NULL CHECK (status IN ('ok', 'none')),
        fetched_at timestamptz NOT NULL DEFAULT now()
      );
    `,
  },
];
