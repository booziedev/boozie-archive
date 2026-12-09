//! The app's own SQLite database: settings and the session cookie, the
//! offline copy of library pages, downloaded tracks, and plays waiting to be
//! sent.

use std::path::Path;

use rusqlite::{params, Connection, OptionalExtension};

use crate::CoreError;

/// Kept library pages older than this are dropped at start-up. The archive
/// rescans every six hours, so a month-old page is a guess, not a cache.
const CACHE_MAX_AGE_SECS: i64 = 30 * 24 * 3600;

pub(crate) struct Store {
    db: Connection,
}

fn now() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

impl Store {
    pub(crate) fn open(path: &Path) -> Result<Self, CoreError> {
        let db = Connection::open(path).map_err(CoreError::storage)?;
        // journal_mode answers with a row, which execute_batch would refuse.
        let _ = db.query_row("PRAGMA journal_mode = WAL", [], |_| Ok(()));
        let _ = db.pragma_update(None, "synchronous", "NORMAL");
        db.execute_batch(
            "CREATE TABLE IF NOT EXISTS kv (
               key TEXT PRIMARY KEY,
               value TEXT NOT NULL
             );
             CREATE TABLE IF NOT EXISTS cache (
               path TEXT PRIMARY KEY,
               body TEXT NOT NULL,
               saved_at INTEGER NOT NULL
             );
             CREATE TABLE IF NOT EXISTS downloads (
               track_id TEXT PRIMARY KEY,
               file_path TEXT NOT NULL,
               bytes INTEGER NOT NULL,
               track_json TEXT NOT NULL,
               added_at INTEGER NOT NULL
             );
             CREATE TABLE IF NOT EXISTS pending_plays (
               id INTEGER PRIMARY KEY AUTOINCREMENT,
               body TEXT NOT NULL,
               created_at INTEGER NOT NULL
             );",
        )
        .map_err(CoreError::storage)?;
        let _ = db.execute("DELETE FROM cache WHERE saved_at < ?1", params![now() - CACHE_MAX_AGE_SECS]);
        Ok(Store { db })
    }

    pub(crate) fn get_kv(&self, key: &str) -> Option<String> {
        self.db
            .query_row("SELECT value FROM kv WHERE key = ?1", params![key], |row| row.get(0))
            .optional()
            .ok()
            .flatten()
    }

    pub(crate) fn set_kv(&self, key: &str, value: &str) -> Result<(), CoreError> {
        self.db
            .execute(
                "INSERT INTO kv (key, value) VALUES (?1, ?2)
                 ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                params![key, value],
            )
            .map(|_| ())
            .map_err(CoreError::storage)
    }

    pub(crate) fn put_cache(&self, path: &str, body: &str) -> Result<(), CoreError> {
        self.db
            .execute(
                "INSERT INTO cache (path, body, saved_at) VALUES (?1, ?2, ?3)
                 ON CONFLICT(path) DO UPDATE SET body = excluded.body, saved_at = excluded.saved_at",
                params![path, body, now()],
            )
            .map(|_| ())
            .map_err(CoreError::storage)
    }

    pub(crate) fn get_cache(&self, path: &str) -> Option<String> {
        self.db
            .query_row("SELECT body FROM cache WHERE path = ?1", params![path], |row| row.get(0))
            .optional()
            .ok()
            .flatten()
    }

    /// Signing out drops every kept page: the next account on this phone
    /// should not browse the last one's library, playlists or messages.
    pub(crate) fn clear_cache(&self) -> Result<(), CoreError> {
        self.db.execute("DELETE FROM cache", []).map(|_| ()).map_err(CoreError::storage)
    }

    pub(crate) fn add_download(&self, track_id: &str, file_path: &str, bytes: u64, track_json: &str) -> Result<(), CoreError> {
        self.db
            .execute(
                "INSERT INTO downloads (track_id, file_path, bytes, track_json, added_at)
                 VALUES (?1, ?2, ?3, ?4, ?5)
                 ON CONFLICT(track_id) DO UPDATE SET file_path = excluded.file_path,
                   bytes = excluded.bytes, track_json = excluded.track_json",
                params![track_id, file_path, bytes as i64, track_json, now()],
            )
            .map(|_| ())
            .map_err(CoreError::storage)
    }

    pub(crate) fn download_path(&self, track_id: &str) -> Option<String> {
        self.db
            .query_row("SELECT file_path FROM downloads WHERE track_id = ?1", params![track_id], |row| row.get(0))
            .optional()
            .ok()
            .flatten()
    }

    pub(crate) fn remove_download(&self, track_id: &str) -> Result<(), CoreError> {
        self.db
            .execute("DELETE FROM downloads WHERE track_id = ?1", params![track_id])
            .map(|_| ())
            .map_err(CoreError::storage)
    }

    pub(crate) fn downloaded_tracks(&self) -> String {
        let rows: Vec<String> = self
            .db
            .prepare("SELECT track_json FROM downloads ORDER BY added_at DESC")
            .and_then(|mut stmt| {
                stmt.query_map([], |row| row.get::<_, String>(0))?.collect::<Result<Vec<_>, _>>()
            })
            .unwrap_or_default();
        // Each row is already a JSON object; join rather than re-parse.
        format!("[{}]", rows.join(","))
    }

    pub(crate) fn downloaded_ids(&self) -> String {
        let ids: Vec<String> = self
            .db
            .prepare("SELECT track_id FROM downloads")
            .and_then(|mut stmt| stmt.query_map([], |row| row.get::<_, String>(0))?.collect::<Result<Vec<_>, _>>())
            .unwrap_or_default();
        serde_json::to_string(&ids).unwrap_or_else(|_| "[]".into())
    }

    pub(crate) fn downloads_bytes(&self) -> u64 {
        self.db
            .query_row("SELECT COALESCE(SUM(bytes), 0) FROM downloads", [], |row| row.get::<_, i64>(0))
            .map(|n| n.max(0) as u64)
            .unwrap_or(0)
    }

    pub(crate) fn queue_play(&self, body: &str) -> Result<(), CoreError> {
        self.db
            .execute("INSERT INTO pending_plays (body, created_at) VALUES (?1, ?2)", params![body, now()])
            .map(|_| ())
            .map_err(CoreError::storage)
    }

    pub(crate) fn pending_plays(&self) -> Vec<(i64, String)> {
        self.db
            .prepare("SELECT id, body FROM pending_plays ORDER BY id LIMIT 200")
            .and_then(|mut stmt| {
                stmt.query_map([], |row| Ok((row.get::<_, i64>(0)?, row.get::<_, String>(1)?)))?
                    .collect::<Result<Vec<_>, _>>()
            })
            .unwrap_or_default()
    }

    pub(crate) fn drop_pending_play(&self, id: i64) {
        let _ = self.db.execute("DELETE FROM pending_plays WHERE id = ?1", params![id]);
    }
}
