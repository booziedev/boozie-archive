//! The Boozie Archive Android app's core.
//!
//! Everything that is about talking to the archive lives here rather than in
//! Kotlin: the HTTP client and its cookie jar, the offline copy of every
//! library page the app has seen, track downloads, and the rule for when a
//! play counts. The Kotlin side owns the screen and the speaker — Android's
//! media stack (Media3, MediaSession) only exists there — and calls in through
//! the UniFFI bindings generated from this crate.
//!
//! The interface is deliberately narrow and JSON-shaped. The API's response
//! types already have one canonical definition (backend/src/types.ts, mirrored
//! in frontend/src/lib/types.ts and, for this app, in Kotlin), so this layer
//! passes bodies through rather than keeping a fourth copy that could drift.

uniffi::setup_scaffolding!();

mod downloads;
mod http;
mod store;
mod tracker;

use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};

use downloads::DownloadState;
use store::Store;
use tracker::PlaySession;

/// Everything that can go wrong, in the three shapes the app reacts to
/// differently: the server said no, the server could not be reached, or the
/// phone's own storage failed.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    /// A non-2xx answer. `code` is the API's machine code (`unauthenticated`,
    /// `maintenance`, `timed_out`…), empty when it sent none.
    #[error("{detail}")]
    Api { status: i32, code: String, detail: String },
    #[error("{detail}")]
    Network { detail: String },
    #[error("{detail}")]
    Storage { detail: String },
}

impl CoreError {
    pub(crate) fn storage(e: impl std::fmt::Display) -> Self {
        CoreError::Storage { detail: e.to_string() }
    }
}

pub(crate) struct Inner {
    data_dir: PathBuf,
    agent: ureq::Agent,
    store: Mutex<Store>,
    /// Server base URL (no trailing slash) and the cookie jar, mirrored from
    /// the store so every request doesn't need the database lock.
    session: Mutex<Session>,
    downloads: Mutex<HashMap<String, DownloadState>>,
    cancelled: Mutex<HashSet<String>>,
    play: Mutex<Option<PlaySession>>,
}

#[derive(Default, Clone)]
pub(crate) struct Session {
    server: Option<String>,
    cookies: Vec<(String, String)>,
}

/// The one object Kotlin holds. Cheap to call from any thread; every method
/// that touches the network blocks, so Kotlin calls those off the main thread.
#[derive(uniffi::Object)]
pub struct BoozieCore {
    inner: Arc<Inner>,
}

#[uniffi::export]
impl BoozieCore {
    /// Opens (or creates) the app's state under `data_dir`, the app's private
    /// files directory.
    #[uniffi::constructor]
    pub fn new(data_dir: String) -> Result<Arc<Self>, CoreError> {
        let data_dir = PathBuf::from(data_dir);
        std::fs::create_dir_all(data_dir.join("downloads")).map_err(CoreError::storage)?;
        let store = Store::open(&data_dir.join("boozie.db"))?;
        let session = Session {
            server: store.get_kv("server"),
            cookies: store
                .get_kv("cookies")
                .and_then(|raw| serde_json::from_str(&raw).ok())
                .unwrap_or_default(),
        };
        let inner = Arc::new(Inner {
            data_dir,
            agent: http::agent(),
            store: Mutex::new(store),
            session: Mutex::new(session),
            downloads: Mutex::new(HashMap::new()),
            cancelled: Mutex::new(HashSet::new()),
            play: Mutex::new(None),
        });
        Ok(Arc::new(BoozieCore { inner }))
    }

    // ------------------------------------------------------------ server

    pub fn server(&self) -> Option<String> {
        self.inner.session.lock().unwrap().server.clone()
    }

    /// Points the app at an archive. Accepts what a person would type —
    /// "raspi5.tail6dc6a1.ts.net", a full URL, a LAN address with a port —
    /// and normalises it. Changing server drops the session: a cookie for
    /// one archive means nothing to another.
    pub fn set_server(&self, url: String) -> Result<String, CoreError> {
        let normalised = http::normalise_server(&url).ok_or_else(|| CoreError::Api {
            status: 0,
            code: "bad_url".into(),
            detail: "That doesn't look like a web address.".into(),
        })?;
        let mut session = self.inner.session.lock().unwrap();
        if session.server.as_deref() != Some(normalised.as_str()) {
            session.cookies.clear();
        }
        session.server = Some(normalised.clone());
        let store = self.inner.store.lock().unwrap();
        store.set_kv("server", &normalised)?;
        store.set_kv("cookies", &serde_json::to_string(&session.cookies).unwrap_or_default())?;
        Ok(normalised)
    }

    /// Whether a session cookie is held. Not proof it is still valid — the
    /// app confirms with `/api/auth/me` and falls back to this offline.
    pub fn has_session(&self) -> bool {
        !self.inner.session.lock().unwrap().cookies.is_empty()
    }

    /// The `Cookie` header for requests Kotlin makes itself (the audio stream
    /// in ExoPlayer, cover art in the image loader).
    pub fn cookie_header(&self) -> Option<String> {
        http::cookie_header(&self.inner.session.lock().unwrap().cookies)
    }

    /// An absolute URL on the archive for an `/api/...` path.
    pub fn url(&self, path: String) -> String {
        let server = self.server().unwrap_or_default();
        format!("{server}{path}")
    }

    /// Drops the session locally (after a 401, or on sign-out).
    pub fn clear_session(&self) {
        self.inner.clear_session();
    }

    // ------------------------------------------------------------ requests

    /// A GET returning the JSON body. With `cache`, a successful answer is
    /// kept, and when the archive can't be reached the last kept answer is
    /// returned instead — which is what lets the library browse offline.
    pub fn get(&self, path: String, cache: bool) -> Result<String, CoreError> {
        match self.inner.request("GET", &path, None) {
            Ok(body) => {
                if cache {
                    // A failed cache write must never fail the request.
                    let _ = self.inner.store.lock().unwrap().put_cache(&path, &body);
                }
                Ok(body)
            }
            Err(CoreError::Network { detail }) if cache => self
                .inner
                .store
                .lock()
                .unwrap()
                .get_cache(&path)
                .ok_or(CoreError::Network { detail }),
            Err(e) => Err(e),
        }
    }

    /// The kept copy of a GET, without touching the network — for drawing a
    /// screen instantly while the fresh copy loads.
    pub fn cached(&self, path: String) -> Option<String> {
        self.inner.store.lock().unwrap().get_cache(&path)
    }

    /// Any other method. `body` is a JSON string, or None to send no body at
    /// all (Fastify rejects a JSON content type with an empty body).
    pub fn send(&self, method: String, path: String, body: Option<String>) -> Result<String, CoreError> {
        self.inner.request(&method.to_uppercase(), &path, body.as_deref())
    }

    /// Signs out on the server (best effort) and forgets the session here.
    pub fn logout(&self) {
        let _ = self.inner.request("POST", "/api/auth/logout", None);
        self.inner.clear_session();
        let _ = self.inner.store.lock().unwrap().clear_cache();
    }

    // ------------------------------------------------------------ downloads

    /// Downloads a track's original file for offline play — the exact bytes
    /// on the archive's disk, never a re-encode. Blocks until done; resumes a
    /// partial file. Returns the local path.
    pub fn download_track(&self, track_id: String, track_json: String) -> Result<String, CoreError> {
        downloads::download(&self.inner, &track_id, &track_json)
    }

    pub fn cancel_download(&self, track_id: String) {
        self.inner.cancelled.lock().unwrap().insert(track_id);
    }

    /// Progress of every download in flight or finished this session, as JSON:
    /// `{ "<trackId>": { "received": n, "total": n|null, "state": "running"|"done"|"failed"|"cancelled", "error": str|null } }`.
    pub fn download_progress(&self) -> String {
        serde_json::to_string(&*self.inner.downloads.lock().unwrap()).unwrap_or_else(|_| "{}".into())
    }

    /// Where a downloaded track lives, if it has been downloaded and the file
    /// is still there.
    pub fn local_path(&self, track_id: String) -> Option<String> {
        let path = self.inner.store.lock().unwrap().download_path(&track_id)?;
        std::path::Path::new(&path).exists().then_some(path)
    }

    /// Every downloaded track, newest first, as a JSON array of Track objects.
    pub fn downloaded_tracks(&self) -> String {
        self.inner.store.lock().unwrap().downloaded_tracks()
    }

    /// Ids of every downloaded track, as a JSON array — cheap enough to check
    /// on every row.
    pub fn downloaded_ids(&self) -> String {
        self.inner.store.lock().unwrap().downloaded_ids()
    }

    pub fn delete_download(&self, track_id: String) -> Result<(), CoreError> {
        downloads::delete(&self.inner, &track_id)
    }

    /// Bytes used by downloads.
    pub fn downloads_bytes(&self) -> u64 {
        self.inner.store.lock().unwrap().downloads_bytes()
    }

    // ------------------------------------------------------------ play counting

    /// A track started. `track_json` is the Track the player loaded.
    pub fn play_begin(&self, track_json: String) {
        tracker::begin(&self.inner, &track_json);
    }

    /// The playhead moved. Called about every half second while playing.
    pub fn play_tick(&self, position_secs: f64, duration_secs: f64) {
        tracker::tick(&self.inner, position_secs, duration_secs);
    }

    /// The track ended by itself (`completed`) or was replaced.
    pub fn play_end(&self, completed: bool) {
        tracker::end(&self.inner, completed);
    }

    /// Sends plays that were counted while offline. Safe to call any time.
    pub fn flush_pending_plays(&self) {
        tracker::flush_pending(&self.inner);
    }
}

impl Inner {
    pub(crate) fn clear_session(&self) {
        let mut session = self.session.lock().unwrap();
        session.cookies.clear();
        let _ = self.store.lock().unwrap().set_kv("cookies", "[]");
    }

    pub(crate) fn request(&self, method: &str, path: &str, body: Option<&str>) -> Result<String, CoreError> {
        let session = self.session.lock().unwrap().clone();
        let server = session.server.clone().ok_or_else(|| CoreError::Api {
            status: 0,
            code: "no_server".into(),
            detail: "Pick an archive server first.".into(),
        })?;
        let result = http::request(&self.agent, &server, &session.cookies, method, path, body);
        let (outcome, set_cookies) = match result {
            Ok((body, cookies)) => (Ok(body), cookies),
            Err((err, cookies)) => (Err(err), cookies),
        };
        if !set_cookies.is_empty() {
            self.absorb_cookies(&set_cookies);
        }
        outcome
    }

    fn absorb_cookies(&self, set_cookies: &[String]) {
        let mut session = self.session.lock().unwrap();
        http::apply_set_cookies(&mut session.cookies, set_cookies);
        let raw = serde_json::to_string(&session.cookies).unwrap_or_else(|_| "[]".into());
        let _ = self.store.lock().unwrap().set_kv("cookies", &raw);
    }
}
