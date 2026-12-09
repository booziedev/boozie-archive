//! Offline downloads: the original file, byte for byte.
//!
//! Files are fetched from `/api/stream/:id`, the same direct-play route the
//! player uses, because it honours Range — so a download cut off by a lost
//! signal picks up where it stopped instead of starting a 200 MB hi-res FLAC
//! again. Nothing is transcoded anywhere on the way.

use std::fs::{self, OpenOptions};
use std::io::{Read, Write};
use std::path::PathBuf;
use std::time::Duration;

use serde::Serialize;

use crate::{http, CoreError, Inner};

#[derive(Clone, Serialize)]
pub(crate) struct DownloadState {
    received: u64,
    total: Option<u64>,
    state: &'static str,
    error: Option<String>,
}

#[derive(serde::Deserialize)]
struct TrackFile {
    ext: Option<String>,
}

/// Library ids are `tr_<hash>`; anything else is refused before it can
/// become part of a file name.
fn safe_id(id: &str) -> bool {
    !id.is_empty() && id.len() <= 128 && id.chars().all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-')
}

fn safe_ext(ext: &str) -> String {
    let cleaned: String = ext.chars().filter(|c| c.is_ascii_alphanumeric()).take(8).collect();
    if cleaned.is_empty() { "audio".into() } else { cleaned.to_ascii_lowercase() }
}

fn set_state(inner: &Inner, id: &str, state: DownloadState) {
    inner.downloads.lock().unwrap().insert(id.to_string(), state);
}

pub(crate) fn download(inner: &Inner, track_id: &str, track_json: &str) -> Result<String, CoreError> {
    if !safe_id(track_id) || track_id.starts_with("rd_") {
        return Err(CoreError::Api { status: 0, code: "bad_id".into(), detail: "This can't be downloaded.".into() });
    }
    let ext = serde_json::from_str::<TrackFile>(track_json)
        .ok()
        .and_then(|t| t.ext)
        .map(|e| safe_ext(&e))
        .unwrap_or_else(|| "audio".into());

    let dir = inner.data_dir.join("downloads");
    fs::create_dir_all(&dir).map_err(CoreError::storage)?;
    let final_path: PathBuf = dir.join(format!("{track_id}.{ext}"));
    let part_path: PathBuf = dir.join(format!("{track_id}.{ext}.part"));

    inner.cancelled.lock().unwrap().remove(track_id);
    let result = fetch(inner, track_id, &part_path);
    match result {
        Ok(bytes) => {
            fs::rename(&part_path, &final_path).map_err(CoreError::storage)?;
            let path = final_path.to_string_lossy().to_string();
            inner.store.lock().unwrap().add_download(track_id, &path, bytes, track_json)?;
            set_state(inner, track_id, DownloadState { received: bytes, total: Some(bytes), state: "done", error: None });
            Ok(path)
        }
        Err(e) => {
            let cancelled = inner.cancelled.lock().unwrap().remove(track_id);
            if cancelled {
                let _ = fs::remove_file(&part_path);
            }
            let received = fs::metadata(&part_path).map(|m| m.len()).unwrap_or(0);
            set_state(
                inner,
                track_id,
                DownloadState {
                    received,
                    total: None,
                    state: if cancelled { "cancelled" } else { "failed" },
                    error: Some(e.to_string()),
                },
            );
            Err(e)
        }
    }
}

fn fetch(inner: &Inner, track_id: &str, part_path: &PathBuf) -> Result<u64, CoreError> {
    let (server, cookies) = {
        let s = inner.session.lock().unwrap();
        (s.server.clone(), s.cookies.clone())
    };
    let server = server.ok_or_else(|| CoreError::Api { status: 0, code: "no_server".into(), detail: "No archive set.".into() })?;
    let existing = fs::metadata(part_path).map(|m| m.len()).unwrap_or(0);

    // Long reads are normal for a big file on a slow link; only a stall fails.
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(15))
        .timeout_read(Duration::from_secs(60))
        .build();
    let mut req = agent
        .get(&format!("{server}/api/stream/{track_id}"))
        .set("X-Requested-With", "boozie-archive")
        .set("Accept-Encoding", "identity");
    if let Some(cookie) = http::cookie_header(&cookies) {
        req = req.set("Cookie", &cookie);
    }
    if existing > 0 {
        req = req.set("Range", &format!("bytes={existing}-"));
    }

    let response = match req.call() {
        Ok(r) => r,
        // 416: the partial file is already whole (or the file changed on the
        // server). Start clean once.
        Err(ureq::Error::Status(416, _)) if existing > 0 => {
            let _ = fs::remove_file(part_path);
            return fetch(inner, track_id, part_path);
        }
        Err(ureq::Error::Status(status, _)) => {
            return Err(CoreError::Api {
                status: status as i32,
                code: String::new(),
                detail: match status {
                    401 => "Your session ended — sign in again.".into(),
                    403 => "Playback is on hold for this account right now.".into(),
                    404 => "That track isn't in the archive any more.".into(),
                    _ => format!("Download failed ({status})."),
                },
            })
        }
        Err(ureq::Error::Transport(t)) => {
            return Err(CoreError::Network { detail: format!("Couldn't reach the archive ({}).", t.kind()) })
        }
    };

    let resumed = response.status() == 206 && existing > 0;
    let start = if resumed { existing } else { 0 };
    let total = if resumed {
        response
            .header("content-range")
            .and_then(|v| v.rsplit('/').next())
            .and_then(|t| t.trim().parse::<u64>().ok())
    } else {
        response.header("content-length").and_then(|v| v.parse::<u64>().ok())
    };

    let mut file = OpenOptions::new()
        .create(true)
        .write(true)
        .append(resumed)
        .truncate(!resumed)
        .open(part_path)
        .map_err(CoreError::storage)?;

    let mut reader = response.into_reader();
    let mut buf = vec![0u8; 256 * 1024];
    let mut received = start;
    let mut last_report = 0u64;
    set_state(inner, track_id, DownloadState { received, total, state: "running", error: None });
    loop {
        if inner.cancelled.lock().unwrap().contains(track_id) {
            return Err(CoreError::Network { detail: "Cancelled.".into() });
        }
        let n = reader
            .read(&mut buf)
            .map_err(|e| CoreError::Network { detail: format!("The download was interrupted ({e}).") })?;
        if n == 0 {
            break;
        }
        file.write_all(&buf[..n]).map_err(CoreError::storage)?;
        received += n as u64;
        if received - last_report >= 512 * 1024 {
            last_report = received;
            set_state(inner, track_id, DownloadState { received, total, state: "running", error: None });
        }
    }
    file.flush().map_err(CoreError::storage)?;
    if let Some(expected) = total {
        if received != expected {
            return Err(CoreError::Network { detail: "The download ended early; try again to resume.".into() });
        }
    }
    Ok(received)
}

pub(crate) fn delete(inner: &Inner, track_id: &str) -> Result<(), CoreError> {
    if !safe_id(track_id) {
        return Ok(());
    }
    let path = inner.store.lock().unwrap().download_path(track_id);
    if let Some(path) = path {
        // Only ever delete inside our own downloads folder.
        let dir = inner.data_dir.join("downloads");
        let p = PathBuf::from(&path);
        if p.starts_with(&dir) {
            let _ = fs::remove_file(&p);
        }
    }
    inner.store.lock().unwrap().remove_download(track_id)?;
    inner.downloads.lock().unwrap().remove(track_id);
    Ok(())
}
