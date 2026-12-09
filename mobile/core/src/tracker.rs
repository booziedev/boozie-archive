//! When a play counts — the web player's rule, ported exactly
//! (frontend/src/context/PlayerContext.tsx), so the app's plays weigh the
//! same as the site's in top lists, the recap and the wrapped playlists.
//!
//! A play counts after min(4 minutes, half the track) of *continuous*
//! listening. Time is accumulated from the deltas between playhead samples,
//! not read off the playhead: jumping to the last thirty seconds of a track is
//! not listening to it, so any jump larger than two seconds is treated as a
//! seek and not counted. A track that ends by itself always counts (a short
//! one reaches the threshold and the end together). Radio is never logged.

use serde::{Deserialize, Serialize};

use crate::{CoreError, Inner};

const SCROBBLE_MS: f64 = 4.0 * 60.0 * 1000.0;
const SCROBBLE_FRACTION: f64 = 0.5;
const CONTINUOUS_GAP_MS: f64 = 2000.0;

#[derive(Deserialize, Clone)]
#[serde(rename_all = "camelCase")]
struct TrackRef {
    id: String,
    title: Option<String>,
    artist: Option<String>,
    album: Option<String>,
    album_id: Option<String>,
}

pub(crate) struct PlaySession {
    track: TrackRef,
    listened_ms: f64,
    last_position: f64,
    logged: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct PlayInput {
    track_id: String,
    title: String,
    artist: String,
    album: Option<String>,
    album_id: Option<String>,
    ms_played: i64,
    completed: bool,
}

pub(crate) fn begin(inner: &Inner, track_json: &str) {
    let Ok(track) = serde_json::from_str::<TrackRef>(track_json) else {
        *inner.play.lock().unwrap() = None;
        return;
    };
    *inner.play.lock().unwrap() = Some(PlaySession { track, listened_ms: 0.0, last_position: 0.0, logged: false });
}

pub(crate) fn tick(inner: &Inner, position_secs: f64, duration_secs: f64) {
    let ready = {
        let mut guard = inner.play.lock().unwrap();
        let Some(session) = guard.as_mut() else { return };
        let delta = (position_secs - session.last_position) * 1000.0;
        session.last_position = position_secs;
        if delta > 0.0 && delta < CONTINUOUS_GAP_MS {
            session.listened_ms += delta;
        }
        if session.logged {
            return;
        }
        let threshold = if duration_secs.is_finite() && duration_secs > 0.0 {
            SCROBBLE_MS.min(duration_secs * 1000.0 * SCROBBLE_FRACTION)
        } else {
            SCROBBLE_MS
        };
        if session.listened_ms >= threshold {
            session.logged = true;
            Some(input(session, false))
        } else {
            None
        }
    };
    if let Some(play) = ready {
        send_later(inner, play);
    }
}

pub(crate) fn end(inner: &Inner, completed: bool) {
    let ready = {
        let mut guard = inner.play.lock().unwrap();
        let ready = match guard.as_mut() {
            Some(session) if completed && !session.logged => {
                session.logged = true;
                Some(input(session, true))
            }
            _ => None,
        };
        *guard = None;
        ready
    };
    if let Some(play) = ready {
        send_later(inner, play);
    }
}

fn input(session: &PlaySession, completed: bool) -> Option<PlayInput> {
    if session.track.id.starts_with("rd_") {
        return None;
    }
    let t = &session.track;
    Some(PlayInput {
        track_id: t.id.clone(),
        title: t.title.clone().unwrap_or_default(),
        artist: t.artist.clone().unwrap_or_default(),
        album: t.album.clone().filter(|s| !s.is_empty()),
        album_id: t.album_id.clone().filter(|s| !s.is_empty()),
        ms_played: session.listened_ms.round() as i64,
        completed,
    })
}

/// Posts the play. Kotlin makes every core call off the main thread, so this
/// blocking request never stalls playback or the UI. Offline (a downloaded
/// track on a plane), the play is kept and sent by the next `flush_pending`.
fn send_later(inner: &Inner, play: Option<PlayInput>) {
    let Some(play) = play else { return };
    let body = serde_json::json!({ "play": play }).to_string();
    match inner.request("POST", "/api/history", Some(&body)) {
        Ok(_) => {}
        Err(CoreError::Network { .. }) => {
            let _ = inner.store.lock().unwrap().queue_play(&body);
        }
        // A refusal (bad id, signed out) would be refused again, so it is
        // dropped, as the web player drops a lost scrobble.
        Err(_) => {}
    }
}

pub(crate) fn flush_pending(inner: &Inner) {
    let pending = inner.store.lock().unwrap().pending_plays();
    for (id, body) in pending {
        match inner.request("POST", "/api/history", Some(&body)) {
            Ok(_) => inner.store.lock().unwrap().drop_pending_play(id),
            Err(CoreError::Network { .. }) => break,
            // The server refused it for good (e.g. the track was removed).
            Err(_) => inner.store.lock().unwrap().drop_pending_play(id),
        }
    }
}
