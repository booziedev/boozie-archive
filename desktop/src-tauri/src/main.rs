//! Boozie Archive for Windows.
//!
//! A native Rust window around the archive's own web app, so the desktop app
//! is the site — same screens, same player, same updates the moment the Pi
//! rebuilds — with what a browser tab can't give: its own window and taskbar
//! icon, media keys, a tray icon that keeps the music playing with the window
//! closed, and a remembered server and window size.
//!
//! Only the small local start screen (`ui/`) can call into the app. The
//! archive is loaded as an ordinary remote page with no access to it, and the
//! window never wanders off to another site: links elsewhere open in the
//! default browser.

#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use std::sync::Mutex;
use std::time::Duration;

use serde::{Deserialize, Serialize};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Manager, Url, WebviewUrl, WebviewWindowBuilder, WindowEvent};
use tauri_plugin_opener::OpenerExt;
use tauri_plugin_window_state::{AppHandleExt, StateFlags, WindowExt};

const MAIN: &str = "main";

/// Where the local start screen is served from inside WebView2.
const START_PAGE: &str = "http://tauri.localhost/index.html";

/*
 * WebView2 flags. Setting any replaces Tauri's own defaults, so those are
 * repeated first. Hardware media keys (and the Windows media flyout) are
 * driven by the site's Media Session metadata. Autoplay is allowed so a
 * command from your phone can start music here even before anyone has
 * clicked in this window; a browser tab would refuse until then.
 */
const BROWSER_ARGS: &str = "--disable-features=msWebOOUI,msPdfOOUI,msSmartScreenProtection \
    --enable-features=HardwareMediaKeyHandling,MediaSessionService \
    --autoplay-policy=no-user-gesture-required";

/*
 * Tells the archive's pages they're in the Windows app, so it lists itself to
 * your other devices as one (frontend context/DevicesContext.tsx). A plain
 * flag: it grants the page nothing.
 */
const DESKTOP_FLAG: &str = "window.__BOOZIE_DESKTOP__ = true;";

#[derive(Default)]
struct Shared {
    /// The archive's origin once connected; the only remote origin the window may show.
    server: Mutex<Option<Url>>,
}

#[derive(Serialize, Deserialize, Default)]
struct Config {
    server: Option<String>,
}

fn config_path(app: &AppHandle) -> Option<std::path::PathBuf> {
    app.path().app_config_dir().ok().map(|dir| dir.join("config.json"))
}

fn load_config(app: &AppHandle) -> Config {
    config_path(app)
        .and_then(|path| std::fs::read_to_string(path).ok())
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default()
}

fn save_config(app: &AppHandle, config: &Config) {
    let Some(path) = config_path(app) else { return };
    if let Some(dir) = path.parent() {
        let _ = std::fs::create_dir_all(dir);
    }
    if let Ok(raw) = serde_json::to_string_pretty(config) {
        let _ = std::fs::write(path, raw);
    }
}

/// "raspi.example.net" → "https://raspi.example.net/". Only the origin is kept.
fn normalise(input: &str) -> Result<Url, String> {
    // Slashes stay until after parsing: trimming "https://" first would leave "https:".
    let trimmed = input.trim();
    if trimmed.is_empty() {
        return Err("Type the address of your archive.".into());
    }
    let with_scheme = if trimmed.contains("://") { trimmed.to_string() } else { format!("https://{trimmed}") };
    let mut url = Url::parse(&with_scheme).map_err(|_| "That doesn't look like a web address.".to_string())?;
    if !matches!(url.scheme(), "http" | "https") || url.host_str().map_or(true, str::is_empty) {
        return Err("That doesn't look like a web address.".into());
    }
    url.set_path("/");
    url.set_query(None);
    url.set_fragment(None);
    Ok(url)
}

/// Asks the server whether it's a Boozie Archive, without a browser in the way.
fn check_server(base: &Url) -> Result<(), String> {
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(6))
        .timeout(Duration::from_secs(10))
        .build();
    let health = base.join("api/health").map_err(|_| "That doesn't look like a web address.".to_string())?;
    let response = agent.get(health.as_str()).call().map_err(|e| match e {
        ureq::Error::Status(code, _) => format!("The server answered, but not like an archive ({code})."),
        ureq::Error::Transport(_) => "Can't reach that address. Check it, and that you're online.".to_string(),
    })?;
    let body: serde_json::Value = response
        .into_json()
        .map_err(|_| "The server answered, but it isn't a Boozie Archive.".to_string())?;
    if body.get("status").and_then(|s| s.as_str()) == Some("ok") && body.get("indexed").is_some() {
        Ok(())
    } else {
        Err("The server answered, but it isn't a Boozie Archive.".into())
    }
}

fn same_origin(a: &Url, b: &Url) -> bool {
    a.scheme() == b.scheme() && a.host_str() == b.host_str() && a.port_or_known_default() == b.port_or_known_default()
}

fn is_local(url: &Url) -> bool {
    matches!(url.scheme(), "tauri" | "about" | "blob" | "data") || url.host_str() == Some("tauri.localhost")
}

fn show_main(app: &AppHandle) {
    if let Some(window) = app.get_webview_window(MAIN) {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
    }
}

fn open_start_page(app: &AppHandle, change: bool) {
    let Some(window) = app.get_webview_window(MAIN) else { return };
    let target = if change { format!("{START_PAGE}?change=1") } else { START_PAGE.to_string() };
    if let Ok(url) = Url::parse(&target) {
        let _ = window.navigate(url);
    }
    show_main(app);
}

// ------------------------------------------------------------ commands (start screen only)

#[tauri::command]
fn saved_server(app: AppHandle) -> Option<String> {
    load_config(&app).server
}

#[tauri::command]
async fn connect(app: AppHandle, url: String) -> Result<(), String> {
    let base = normalise(&url)?;
    let probe = base.clone();
    tauri::async_runtime::spawn_blocking(move || check_server(&probe))
        .await
        .map_err(|_| "Something went wrong. Try again.".to_string())??;

    *app.state::<Shared>().server.lock().unwrap() = Some(base.clone());
    save_config(&app, &Config { server: Some(base.to_string()) });
    let window = app.get_webview_window(MAIN).ok_or("The window went away.")?;
    window.navigate(base).map_err(|_| "Couldn't open the archive.".to_string())?;
    Ok(())
}

// ------------------------------------------------------------ app

fn main() {
    tauri::Builder::default()
        // First, so a second launch just brings the running window forward.
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| show_main(app)))
        .plugin(tauri_plugin_window_state::Builder::default().build())
        .plugin(tauri_plugin_opener::init())
        .manage(Shared::default())
        .invoke_handler(tauri::generate_handler![saved_server, connect])
        .setup(|app| {
            let handle = app.handle().clone();
            let nav_handle = handle.clone();
            let popup_handle = handle.clone();

            let window = WebviewWindowBuilder::new(app, MAIN, WebviewUrl::App("index.html".into()))
                .title("Boozie Archive")
                .inner_size(1280.0, 820.0)
                .min_inner_size(400.0, 560.0)
                .theme(Some(tauri::Theme::Dark))
                .visible(false)
                .additional_browser_args(BROWSER_ARGS)
                .initialization_script(DESKTOP_FLAG)
                .on_navigation(move |url| {
                    if is_local(url) {
                        return true;
                    }
                    let allowed = nav_handle
                        .state::<Shared>()
                        .server
                        .lock()
                        .unwrap()
                        .as_ref()
                        .is_some_and(|server| same_origin(server, url));
                    if !allowed && matches!(url.scheme(), "http" | "https" | "mailto") {
                        let _ = nav_handle.opener().open_url(url.as_str(), None::<&str>);
                    }
                    allowed
                })
                // Links meant for a new tab (booklets, outside sites) open in the default browser.
                .on_new_window(move |url, _features| {
                    if matches!(url.scheme(), "http" | "https") {
                        let _ = popup_handle.opener().open_url(url.as_str(), None::<&str>);
                    }
                    tauri::webview::NewWindowResponse::Deny
                })
                .build()?;

            let _ = window.restore_state(StateFlags::all());
            let _ = window.show();

            // Closing the window keeps the music going in the tray; Quit is in the tray menu.
            let hide_target = window.clone();
            window.on_window_event(move |event| {
                if let WindowEvent::CloseRequested { api, .. } = event {
                    api.prevent_close();
                    let _ = hide_target.app_handle().save_window_state(StateFlags::all());
                    let _ = hide_target.hide();
                }
            });

            let show = MenuItem::with_id(app, "show", "Show Boozie Archive", true, None::<&str>)?;
            let server = MenuItem::with_id(app, "server", "Change server…", true, None::<&str>)?;
            let quit = MenuItem::with_id(app, "quit", "Quit", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&show, &server, &quit])?;
            let mut tray = TrayIconBuilder::with_id("tray")
                .tooltip("Boozie Archive")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "show" => show_main(app),
                    "server" => open_start_page(app, true),
                    "quit" => {
                        let _ = app.save_window_state(StateFlags::all());
                        app.exit(0);
                    }
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = event {
                        show_main(tray.app_handle());
                    }
                });
            if let Some(icon) = handle.default_window_icon() {
                tray = tray.icon(icon.clone());
            }
            tray.build(app)?;
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("Boozie Archive couldn't start");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalises_addresses() {
        assert_eq!(normalise("raspi.example.net").unwrap().as_str(), "https://raspi.example.net/");
        assert_eq!(normalise(" https://a.b/c?d#e ").unwrap().as_str(), "https://a.b/");
        assert_eq!(normalise("http://10.0.0.2:1981/").unwrap().as_str(), "http://10.0.0.2:1981/");
        assert!(normalise("").is_err());
        assert!(normalise("ftp://a.b").is_err());
        assert!(normalise("https://").is_err());
    }

    #[test]
    fn origins() {
        let a = Url::parse("https://a.b/").unwrap();
        assert!(same_origin(&a, &Url::parse("https://a.b/albums/1").unwrap()));
        assert!(same_origin(&a, &Url::parse("https://a.b:443/x").unwrap()));
        assert!(!same_origin(&a, &Url::parse("https://evil.a.b/").unwrap()));
        assert!(!same_origin(&a, &Url::parse("http://a.b/").unwrap()));
        assert!(is_local(&Url::parse("http://tauri.localhost/index.html").unwrap()));
    }
}
