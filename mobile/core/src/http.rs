//! The HTTP client: one ureq agent, a tiny cookie jar, and the request shape
//! the archive expects from its own clients.

use std::io::Read;
use std::time::Duration;

use crate::CoreError;

/// Larger than any JSON page the API returns (the body limit on the server is
/// 256 KB inbound; outbound pages are a few hundred KB at most), small enough
/// that a misbehaving response can't exhaust the phone's memory.
const MAX_JSON_BYTES: u64 = 32 * 1024 * 1024;

pub(crate) fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(10))
        // Generous: a Navidrome import of many playlists answers only when it is done.
        .timeout_read(Duration::from_secs(180))
        .user_agent(concat!("BoozieArchiveAndroid/", env!("CARGO_PKG_VERSION")))
        .redirects(3)
        .build()
}

/// "raspi5.tail6dc6a1.ts.net/" → "https://raspi5.tail6dc6a1.ts.net".
/// A bare host gets https; an explicit http:// (a LAN address) is kept.
pub(crate) fn normalise_server(input: &str) -> Option<String> {
    let input = input.trim();
    if input.is_empty() || input.contains(char::is_whitespace) {
        return None;
    }
    let lower = input.to_ascii_lowercase();
    // Split the scheme off before trimming slashes, so "https://" on its
    // own is recognised as empty rather than becoming a host called "https:".
    let (scheme, rest) = if lower.starts_with("http://") {
        ("http", &input[7..])
    } else if lower.starts_with("https://") {
        ("https", &input[8..])
    } else {
        ("https", input)
    };
    let rest = rest.trim_end_matches('/');
    if rest.is_empty() || rest.starts_with('/') || rest.contains("://") {
        return None;
    }
    Some(format!("{scheme}://{rest}"))
}

pub(crate) fn cookie_header(cookies: &[(String, String)]) -> Option<String> {
    if cookies.is_empty() {
        return None;
    }
    Some(
        cookies
            .iter()
            .map(|(name, value)| format!("{name}={value}"))
            .collect::<Vec<_>>()
            .join("; "),
    )
}

/// Folds `Set-Cookie` headers into the jar. A cookie that is set empty, with
/// `Max-Age=0`, or with an expiry in 1970 (which is how the server's
/// `clearCookie` signs someone out) is removed.
pub(crate) fn apply_set_cookies(jar: &mut Vec<(String, String)>, headers: &[String]) {
    for header in headers {
        let mut parts = header.split(';');
        let Some(pair) = parts.next() else { continue };
        let Some((name, value)) = pair.split_once('=') else { continue };
        let name = name.trim().to_string();
        let value = value.trim().trim_matches('"').to_string();
        if name.is_empty() {
            continue;
        }
        let attrs = parts.map(|p| p.trim().to_ascii_lowercase()).collect::<Vec<_>>();
        let expired = value.is_empty()
            || attrs.iter().any(|a| a == "max-age=0" || (a.starts_with("expires=") && a.contains("1970")));
        jar.retain(|(existing, _)| existing != &name);
        if !expired {
            jar.push((name, value));
        }
    }
}

type Outcome = Result<(String, Vec<String>), (CoreError, Vec<String>)>;

/// Sends one request. Returns the body and any `Set-Cookie` headers — on
/// failure too, since a 401 may carry the cookie that clears the session.
pub(crate) fn request(
    agent: &ureq::Agent,
    server: &str,
    cookies: &[(String, String)],
    method: &str,
    path: &str,
    body: Option<&str>,
) -> Outcome {
    let url = format!("{server}{path}");
    let mut req = agent
        .request(method, &url)
        .set("Accept", "application/json")
        // The server's CSRF check: a cookie-authenticated write with no Origin
        // header (which no native client sends) must carry this marker. It is
        // the same opt-in the web client uses.
        .set("X-Requested-With", "boozie-archive");
    if let Some(cookie) = cookie_header(cookies) {
        req = req.set("Cookie", &cookie);
    }

    let result = match body {
        Some(json) => req.set("Content-Type", "application/json").send_string(json),
        None => req.call(),
    };

    match result {
        Ok(response) => {
            let set = set_cookies(&response);
            match read_body(response) {
                Ok(text) => Ok((text, set)),
                Err(e) => Err((e, set)),
            }
        }
        Err(ureq::Error::Status(status, response)) => {
            let set = set_cookies(&response);
            let text = read_body(response).unwrap_or_default();
            let (detail, code) = parse_error(&text, status);
            Err((CoreError::Api { status: status as i32, code, detail }, set))
        }
        Err(ureq::Error::Transport(transport)) => Err((
            CoreError::Network {
                detail: format!("Couldn't reach the archive ({}).", transport.kind()),
            },
            Vec::new(),
        )),
    }
}

fn set_cookies(response: &ureq::Response) -> Vec<String> {
    response.all("set-cookie").into_iter().map(str::to_string).collect()
}

fn read_body(response: ureq::Response) -> Result<String, CoreError> {
    let mut text = String::new();
    response
        .into_reader()
        .take(MAX_JSON_BYTES)
        .read_to_string(&mut text)
        .map_err(|e| CoreError::Network { detail: format!("The archive's answer was cut off ({e}).") })?;
    Ok(text)
}

/// The API's errors are `{ error, code? }`; anything else gets a plain message.
fn parse_error(text: &str, status: u16) -> (String, String) {
    #[derive(serde::Deserialize)]
    struct ApiErrorBody {
        error: Option<String>,
        code: Option<String>,
    }
    match serde_json::from_str::<ApiErrorBody>(text) {
        Ok(body) => (
            body.error.unwrap_or_else(|| format!("Request failed ({status})")),
            body.code.unwrap_or_default(),
        ),
        Err(_) => (format!("Request failed ({status})"), String::new()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalises_servers() {
        assert_eq!(normalise_server("raspi5.tail6dc6a1.ts.net/").as_deref(), Some("https://raspi5.tail6dc6a1.ts.net"));
        assert_eq!(normalise_server(" http://192.168.1.20:1981 ").as_deref(), Some("http://192.168.1.20:1981"));
        assert_eq!(normalise_server(""), None);
        assert_eq!(normalise_server("https://"), None);
    }

    #[test]
    fn cookie_jar_sets_and_clears() {
        let mut jar = Vec::new();
        apply_set_cookies(&mut jar, &["boozie_session=abc; Path=/; HttpOnly; SameSite=Lax".into()]);
        assert_eq!(cookie_header(&jar).as_deref(), Some("boozie_session=abc"));
        apply_set_cookies(&mut jar, &["boozie_session=; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT".into()]);
        assert!(jar.is_empty());
    }
}
