//! Lightweight foreground-window blocker for Windows.

pub const OWN_WINDOW_TITLE: &str = "Focus English";
pub const DEFAULT_POLL_INTERVAL_MS: u64 = 2_000;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BlockerEvent {
    pub app_name: String,
    pub window_title: String,
    pub minimized: bool,
}

#[derive(Clone, Debug)]
pub struct Blocker {
    enabled: bool,
    interval_ms: u64,
    last_check_ms: Option<u64>,
    distractions: Vec<String>,
    last_warning: Option<String>,
    last_event: Option<BlockerEvent>,
    minimized_count: u64,
}

impl Blocker {
    pub fn new(enabled: bool) -> Self {
        Self {
            enabled,
            interval_ms: DEFAULT_POLL_INTERVAL_MS,
            last_check_ms: None,
            distractions: default_distractions(),
            last_warning: None,
            last_event: None,
            minimized_count: 0,
        }
    }

    pub fn is_enabled(&self) -> bool {
        self.enabled
    }

    pub fn set_enabled(&mut self, enabled: bool) {
        self.enabled = enabled;
        if !enabled {
            self.last_warning = None;
        } else {
            // Allow immediate fresh check when re-enabled.
            self.last_check_ms = None;
        }
    }

    pub fn clear_warning(&mut self) {
        self.last_warning = None;
        self.last_event = None;
    }

    pub fn last_warning(&self) -> Option<&str> {
        self.last_warning.as_deref()
    }

    pub fn last_event(&self) -> Option<&BlockerEvent> {
        self.last_event.as_ref()
    }

    pub fn minimized_count(&self) -> u64 {
        self.minimized_count
    }

    pub fn distractions(&self) -> &[String] {
        &self.distractions
    }

    pub fn add_distraction(&mut self, keyword: &str) -> bool {
        let normalized = keyword.trim().to_ascii_lowercase();
        if normalized.is_empty() || self.distractions.iter().any(|d| d == &normalized) {
            return false;
        }
        self.distractions.push(normalized);
        true
    }

    pub fn remove_distraction(&mut self, keyword: &str) -> bool {
        let normalized = keyword.trim().to_ascii_lowercase();
        let before = self.distractions.len();
        self.distractions.retain(|d| d != &normalized);
        self.distractions.len() != before
    }

    /// Returns true if enough time (`>= interval_ms`) has elapsed since the previous check.
    pub fn should_poll(&self, now_ms: u64) -> bool {
        if !self.enabled {
            return false;
        }
        match self.last_check_ms {
            None => true,
            Some(prev) => now_ms.saturating_sub(prev) >= self.interval_ms,
        }
    }

    /// Poll at most once every two seconds. OS errors are ignored to keep the UI responsive.
    pub fn poll(&mut self, now_ms: u64) -> Option<String> {
        if !self.enabled {
            self.last_warning = None;
            return None;
        }
        if !self.should_poll(now_ms) {
            return self.last_warning.clone();
        }
        self.last_check_ms = Some(now_ms);

        #[cfg(windows)]
        {
            let (hwnd, title) = foreground_window();
            self.evaluate_foreground(hwnd.0 != 0, &title, || unsafe {
                windows::Win32::UI::WindowsAndMessaging::ShowWindow(
                    hwnd,
                    windows::Win32::UI::WindowsAndMessaging::SW_MINIMIZE,
                );
            })
        }
        #[cfg(not(windows))]
        {
            None
        }
    }

    /// Evaluates a foreground window title against configured distractions and invokes `minimize_fn`
    /// when a distraction should be minimized.
    pub fn evaluate_foreground<F>(
        &mut self,
        has_window: bool,
        title: &str,
        minimize_fn: F,
    ) -> Option<String>
    where
        F: FnOnce(),
    {
        if !self.enabled {
            self.last_warning = None;
            return None;
        }

        if let Some(matched) = find_distraction(title, &self.distractions) {
            let app_name = matched.to_owned();
            let minimized = if has_window {
                minimize_fn();
                self.minimized_count += 1;
                true
            } else {
                false
            };
            let warning = if minimized {
                format!("Distraction minimized: {app_name}")
            } else {
                format!("Distraction detected: {app_name}")
            };
            self.last_warning = Some(warning.clone());
            self.last_event = Some(BlockerEvent {
                app_name,
                window_title: title.trim().to_owned(),
                minimized,
            });
            return Some(warning);
        }

        self.last_warning = None;
        None
    }
}

pub fn default_distractions() -> Vec<String> {
    vec![
        "steam".into(),
        "epic games".into(),
        "minecraft".into(),
        "youtube".into(),
        "tiktok".into(),
    ]
}

/// Returns the matching distraction keyword for a window title, skipping empty titles
/// and this companion window itself.
pub fn find_distraction<'a>(title: &str, distractions: &'a [String]) -> Option<&'a str> {
    let trimmed = title.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case(OWN_WINDOW_TITLE) {
        return None;
    }
    let title_lc = trimmed.to_ascii_lowercase();
    distractions
        .iter()
        .find(|name| !name.is_empty() && title_lc.contains(name.as_str()))
        .map(String::as_str)
}

#[cfg(windows)]
fn foreground_window() -> (windows::Win32::Foundation::HWND, String) {
    use windows::Win32::UI::WindowsAndMessaging::{GetForegroundWindow, GetWindowTextW};
    unsafe {
        let hwnd = GetForegroundWindow();
        if hwnd.0 == 0 {
            return (hwnd, String::new());
        }
        let mut buf = [0u16; 512];
        let len = GetWindowTextW(hwnd, &mut buf);
        (hwnd, String::from_utf16_lossy(&buf[..len as usize]))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn poll_rate_limiting_respects_two_second_interval() {
        let mut blocker = Blocker::new(true);
        assert!(blocker.should_poll(0));
        blocker.last_check_ms = Some(0);
        assert!(!blocker.should_poll(500));
        assert!(!blocker.should_poll(1_999));
        assert!(blocker.should_poll(2_000));
        assert!(blocker.should_poll(4_500));
    }

    #[test]
    fn disabling_blocker_stops_polling_and_clears_active_warning() {
        let mut blocker = Blocker::new(true);
        let mut minimized_calls = 0;
        let warn = blocker.evaluate_foreground(true, "YouTube - Google Chrome", || {
            minimized_calls += 1;
        });
        assert_eq!(warn.as_deref(), Some("Distraction minimized: youtube"));
        assert_eq!(minimized_calls, 1);
        assert_eq!(blocker.minimized_count(), 1);

        blocker.set_enabled(false);
        assert!(!blocker.is_enabled());
        assert!(!blocker.should_poll(10_000));
        assert_eq!(blocker.last_warning(), None);
        assert_eq!(blocker.poll(10_000), None);

        let no_warn = blocker.evaluate_foreground(true, "Steam", || {
            minimized_calls += 1;
        });
        assert_eq!(no_warn, None);
        assert_eq!(minimized_calls, 1);
    }

    #[test]
    fn ignores_own_window_and_legitimate_browsers_while_clearing_clean_warning() {
        let mut blocker = Blocker::new(true);
        assert!(blocker.add_distraction("focus"));
        assert!(!blocker.add_distraction("FOCUS"));

        let mut minimized = false;
        assert_eq!(
            blocker.evaluate_foreground(true, "Focus English", || minimized = true),
            None
        );
        assert!(!minimized);

        // Legitimate browser study tabs are not blocked by default.
        assert_eq!(
            blocker.evaluate_foreground(true, "Cambridge Dictionary - Google Chrome", || {
                minimized = true
            }),
            None
        );
        assert!(!minimized);

        assert_eq!(
            blocker.evaluate_foreground(true, "TikTok - Mozilla Firefox", || minimized = true),
            Some("Distraction minimized: tiktok".to_owned())
        );
        assert!(minimized);
        assert_eq!(
            blocker.last_event(),
            Some(&BlockerEvent {
                app_name: "tiktok".to_owned(),
                window_title: "TikTok - Mozilla Firefox".to_owned(),
                minimized: true,
            })
        );

        // Switching to a clean editor clears the live warning while keeping last_event history.
        assert_eq!(
            blocker.evaluate_foreground(true, "VS Code - main.rs", || {}),
            None
        );
        assert_eq!(blocker.last_warning(), None);
        assert!(blocker.last_event().is_some());
    }

    #[test]
    fn add_and_remove_distractions_normalizes_keywords() {
        let mut blocker = Blocker::new(true);
        assert!(!blocker.add_distraction("   "));
        assert!(blocker.add_distraction("  Discord "));
        assert!(!blocker.add_distraction("discord"));
        assert!(blocker.remove_distraction("DISCORD"));
        assert!(!blocker.remove_distraction("discord"));
    }
}
