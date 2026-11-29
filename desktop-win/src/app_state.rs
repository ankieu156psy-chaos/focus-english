//! Pure application state, validation, focus timer state machine, and CoreEngine integration.

use core::{CoreEngine, FocusSession, TaskChunk, VocabItem};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

pub const DEFAULT_FOCUS_MINUTES: i32 = 25;
pub const QUERY_LIMIT: u32 = 50;

static ID_SEQUENCE: AtomicU64 = AtomicU64::new(1);

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TimerStatus {
    Idle,
    Running,
    Paused,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FinishedFocus {
    pub task_id: Option<String>,
    pub start_ts: i64,
    pub duration_seconds: i32,
    pub completed: bool,
}

/// Pure elapsed-time focus countdown state machine decoupled from OS wall-clock sleeps.
#[derive(Clone, Debug)]
pub struct FocusTimer {
    status: TimerStatus,
    default_minutes: i32,
    total_seconds: u64,
    accumulated_ms: u64,
    resumed_at_ms: Option<u64>,
    started_epoch_ts: Option<i64>,
    active_task_id: Option<String>,
    active_task_title: Option<String>,
    active_goal_title: Option<String>,
}

impl FocusTimer {
    pub fn new(default_minutes: i32) -> Self {
        let mins = default_minutes.clamp(1, 1440);
        Self {
            status: TimerStatus::Idle,
            default_minutes: mins,
            total_seconds: (mins as u64) * 60,
            accumulated_ms: 0,
            resumed_at_ms: None,
            started_epoch_ts: None,
            active_task_id: None,
            active_task_title: None,
            active_goal_title: None,
        }
    }

    pub fn status(&self) -> TimerStatus {
        self.status
    }

    pub fn total_seconds(&self) -> u64 {
        self.total_seconds
    }

    pub fn active_task_id(&self) -> Option<&str> {
        self.active_task_id.as_deref()
    }

    pub fn active_task_title(&self) -> Option<&str> {
        self.active_task_title.as_deref()
    }

    pub fn active_goal_title(&self) -> Option<&str> {
        self.active_goal_title.as_deref()
    }

    pub fn set_free_minutes(&mut self, minutes: i32) {
        let mins = minutes.clamp(1, 1440);
        self.default_minutes = mins;
        if self.status == TimerStatus::Idle && self.active_task_id.is_none() {
            self.total_seconds = (mins as u64) * 60;
        }
    }

    /// Binds a pending task chunk to the timer and resets countdown progress.
    pub fn select_task(&mut self, task: &TaskChunk) {
        let mins = task.duration_minutes.clamp(1, 1440);
        self.status = TimerStatus::Idle;
        self.total_seconds = (mins as u64) * 60;
        self.accumulated_ms = 0;
        self.resumed_at_ms = None;
        self.started_epoch_ts = None;
        self.active_task_id = Some(task.id.clone());
        self.active_task_title = Some(task.step_title.clone());
        self.active_goal_title = Some(task.parent_goal.clone());
    }

    pub fn clear_task(&mut self) {
        self.status = TimerStatus::Idle;
        self.total_seconds = (self.default_minutes as u64) * 60;
        self.accumulated_ms = 0;
        self.resumed_at_ms = None;
        self.started_epoch_ts = None;
        self.active_task_id = None;
        self.active_task_title = None;
        self.active_goal_title = None;
    }

    pub fn start(&mut self, now_ms: u64, now_epoch_ts: i64) {
        if self.status == TimerStatus::Running {
            return;
        }
        self.status = TimerStatus::Running;
        self.resumed_at_ms = Some(now_ms);
        if self.started_epoch_ts.is_none() {
            self.started_epoch_ts = Some(now_epoch_ts.max(0));
        }
    }

    pub fn pause(&mut self, now_ms: u64) {
        if self.status != TimerStatus::Running {
            return;
        }
        if let Some(started_ms) = self.resumed_at_ms.take() {
            self.accumulated_ms = self
                .accumulated_ms
                .saturating_add(now_ms.saturating_sub(started_ms));
        }
        self.status = TimerStatus::Paused;
    }

    pub fn reset(&mut self) {
        self.status = TimerStatus::Idle;
        self.accumulated_ms = 0;
        self.resumed_at_ms = None;
        self.started_epoch_ts = None;
    }

    pub fn elapsed_seconds(&self, now_ms: u64) -> u64 {
        let active_ms = match (self.status, self.resumed_at_ms) {
            (TimerStatus::Running, Some(started_ms)) => now_ms.saturating_sub(started_ms),
            _ => 0,
        };
        self.accumulated_ms.saturating_add(active_ms) / 1_000
    }

    pub fn remaining_seconds(&self, now_ms: u64) -> u64 {
        self.total_seconds
            .saturating_sub(self.elapsed_seconds(now_ms))
    }

    pub fn progress(&self, now_ms: u64) -> f32 {
        if self.total_seconds == 0 {
            return 1.0;
        }
        (self.elapsed_seconds(now_ms) as f32 / self.total_seconds as f32).clamp(0.0, 1.0)
    }

    pub fn should_auto_complete(&self, now_ms: u64) -> bool {
        self.status == TimerStatus::Running && self.remaining_seconds(now_ms) == 0
    }

    /// Finalizes the active session and resets the timer state.
    pub fn finish(&mut self, now_ms: u64, now_epoch_ts: i64, completed: bool) -> FinishedFocus {
        let elapsed = self.elapsed_seconds(now_ms).min(86_400) as i32;
        let start_ts = self.started_epoch_ts.unwrap_or_else(|| now_epoch_ts.max(0));
        let task_id = if completed {
            self.active_task_id.take()
        } else {
            self.active_task_id.clone()
        };

        self.status = TimerStatus::Idle;
        self.accumulated_ms = 0;
        self.resumed_at_ms = None;
        self.started_epoch_ts = None;
        if completed && task_id.is_some() {
            self.active_task_title = None;
            self.active_goal_title = None;
            self.total_seconds = (self.default_minutes as u64) * 60;
        }

        FinishedFocus {
            task_id,
            start_ts,
            duration_seconds: elapsed,
            completed,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DeltaStats {
    pub vocab_count: usize,
    pub task_count: usize,
    pub session_count: usize,
    pub max_updated_at: i64,
    pub pretty_json: String,
}

#[derive(Debug, Default, Serialize, Deserialize)]
#[serde(default)]
struct DeltaEnvelope {
    vocabs: Vec<VocabItem>,
    tasks: Vec<TaskChunk>,
    sessions: Vec<FocusSession>,
}

#[derive(Debug, Default, Serialize, Deserialize)]
struct SyncCursorFile {
    last_sync_ts: i64,
}

pub fn now_epoch_seconds() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

pub fn format_mm_ss(total_seconds: u64) -> String {
    format!("{:02}:{:02}", total_seconds / 60, total_seconds % 60)
}

fn generate_id(prefix: &str, now_ts: i64) -> String {
    let seq = ID_SEQUENCE.fetch_add(1, Ordering::Relaxed);
    format!("win-{prefix}-{}-{seq}", now_ts.max(0))
}

fn clamp_trimmed(text: &str, max_chars: usize) -> String {
    text.trim().chars().take(max_chars).collect()
}

/// Validates and constructs a `VocabItem` conforming to `SYNC_PROTOCOL.md` and Firestore bounds.
pub fn build_vocab_item(
    word: &str,
    phonetic: &str,
    meaning: &str,
    example: &str,
    now_ts: i64,
) -> Result<VocabItem, String> {
    let clean_word = clamp_trimmed(word, 200);
    if clean_word.is_empty() {
        return Err("Word is required.".to_owned());
    }
    let clean_meaning = clamp_trimmed(meaning, 1000);
    if clean_meaning.is_empty() {
        return Err("Meaning is required.".to_owned());
    }
    let ts = now_ts.max(0);
    Ok(VocabItem {
        id: generate_id("vocab", ts),
        word: clean_word,
        phonetic: clamp_trimmed(phonetic, 200),
        meaning: clean_meaning,
        example: clamp_trimmed(example, 2000),
        next_review_ts: ts,
        interval_days: 1,
        updated_at: ts,
        is_deleted: false,
    })
}

/// Validates and constructs a `TaskChunk` conforming to `SYNC_PROTOCOL.md` and Firestore bounds.
pub fn build_task_chunk(
    parent_goal: &str,
    step_title: &str,
    duration_minutes: i32,
    now_ts: i64,
) -> Result<TaskChunk, String> {
    let clean_step = clamp_trimmed(step_title, 500);
    if clean_step.is_empty() {
        return Err("Micro-task step is required.".to_owned());
    }
    let clean_goal = {
        let g = clamp_trimmed(parent_goal, 500);
        if g.is_empty() {
            "Daily Focus".to_owned()
        } else {
            g
        }
    };
    let ts = now_ts.max(0);
    Ok(TaskChunk {
        id: generate_id("task", ts),
        parent_goal: clean_goal,
        step_title: clean_step,
        duration_minutes: duration_minutes.clamp(1, 1440),
        is_completed: false,
        updated_at: ts,
        is_deleted: false,
    })
}

/// Constructs a `FocusSession` conforming to `SYNC_PROTOCOL.md` and Firestore bounds.
pub fn build_focus_session(
    task_id: Option<&str>,
    start_ts: i64,
    duration_seconds: i32,
    completed: bool,
    now_ts: i64,
) -> FocusSession {
    let ts = now_ts.max(0);
    FocusSession {
        id: generate_id("session", ts),
        task_id: task_id.map(|id| clamp_trimmed(id, 128)).unwrap_or_default(),
        start_ts: start_ts.max(0),
        duration_seconds: duration_seconds.clamp(0, 86_400),
        completed,
        updated_at: ts,
    }
}

/// Validates a Delta Sync JSON payload against the Section 1 schema and returns counts + pretty JSON.
pub fn inspect_delta_json(raw: &str) -> Result<DeltaStats, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("Delta JSON is empty.".to_owned());
    }
    let delta: DeltaEnvelope =
        serde_json::from_str(trimmed).map_err(|e| format!("Invalid Delta JSON: {e}"))?;
    let max_vocab = delta.vocabs.iter().map(|v| v.updated_at).max().unwrap_or(0);
    let max_task = delta.tasks.iter().map(|t| t.updated_at).max().unwrap_or(0);
    let max_session = delta
        .sessions
        .iter()
        .map(|s| s.updated_at)
        .max()
        .unwrap_or(0);
    let pretty_json = serde_json::to_string_pretty(&delta)
        .map_err(|e| format!("Failed to format Delta JSON: {e}"))?;
    Ok(DeltaStats {
        vocab_count: delta.vocabs.len(),
        task_count: delta.tasks.len(),
        session_count: delta.sessions.len(),
        max_updated_at: max_vocab.max(max_task).max(max_session),
        pretty_json,
    })
}

pub fn save_text_file(path: &Path, content: &str) -> Result<(), String> {
    if path.as_os_str().is_empty() {
        return Err("File path cannot be empty.".to_owned());
    }
    std::fs::write(path, content).map_err(|e| format!("Failed to write {}: {e}", path.display()))
}

pub fn load_text_file(path: &Path) -> Result<String, String> {
    if path.as_os_str().is_empty() {
        return Err("File path cannot be empty.".to_owned());
    }
    std::fs::read_to_string(path).map_err(|e| format!("Failed to read {}: {e}", path.display()))
}

pub fn load_sync_cursor(path: &Path) -> i64 {
    std::fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str::<SyncCursorFile>(&raw).ok())
        .map(|c| c.last_sync_ts.max(0))
        .unwrap_or(0)
}

pub fn save_sync_cursor(path: &Path, ts: i64) -> Result<(), String> {
    let payload = serde_json::to_string_pretty(&SyncCursorFile {
        last_sync_ts: ts.max(0),
    })
    .map_err(|e| format!("Failed to encode sync cursor: {e}"))?;
    save_text_file(path, &payload)
}

/// Stateful companion workspace coordinating `CoreEngine`, due lists, focus timer, and sync cursor.
pub struct FocusWorkspace {
    engine: Arc<CoreEngine>,
    pub due_vocab: Vec<VocabItem>,
    pub pending_tasks: Vec<TaskChunk>,
    pub timer: FocusTimer,
    pub last_sync_ts: i64,
    sync_cursor_path: Option<PathBuf>,
}

impl FocusWorkspace {
    pub fn open_default() -> Result<Self, String> {
        let engine = CoreEngine::new("focus.sqlite".to_owned())
            .map_err(|e| format!("Core DB error: {e}"))?;
        let cursor_path = PathBuf::from("focus_sync_state.json");
        let last_sync_ts = load_sync_cursor(&cursor_path);
        let mut ws = Self::from_engine(engine, Some(cursor_path), last_sync_ts);
        ws.refresh(now_epoch_seconds())?;
        Ok(ws)
    }

    pub fn from_engine(
        engine: Arc<CoreEngine>,
        sync_cursor_path: Option<PathBuf>,
        last_sync_ts: i64,
    ) -> Self {
        Self {
            engine,
            due_vocab: Vec::new(),
            pending_tasks: Vec::new(),
            timer: FocusTimer::new(DEFAULT_FOCUS_MINUTES),
            last_sync_ts: last_sync_ts.max(0),
            sync_cursor_path,
        }
    }

    pub fn refresh(&mut self, now_ts: i64) -> Result<(), String> {
        let ts = now_ts.max(0);
        self.due_vocab = self
            .engine
            .get_due_vocabs(ts, QUERY_LIMIT)
            .map_err(|e| e.to_string())?;
        self.pending_tasks = self
            .engine
            .get_pending_tasks(QUERY_LIMIT)
            .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn add_vocab(
        &mut self,
        word: &str,
        phonetic: &str,
        meaning: &str,
        example: &str,
        now_ts: i64,
    ) -> Result<VocabItem, String> {
        let item = build_vocab_item(word, phonetic, meaning, example, now_ts)?;
        self.engine
            .upsert_vocab(item.clone())
            .map_err(|e| e.to_string())?;
        self.refresh(now_ts)?;
        Ok(item)
    }

    pub fn review_vocab(
        &mut self,
        id: &str,
        quality: u8,
        now_ts: i64,
    ) -> Result<VocabItem, String> {
        let updated = self
            .engine
            .review_vocab(id.to_owned(), quality.min(5), now_ts.max(0))
            .map_err(|e| e.to_string())?;
        self.refresh(now_ts)?;
        Ok(updated)
    }

    pub fn add_task(
        &mut self,
        parent_goal: &str,
        step_title: &str,
        duration_minutes: i32,
        now_ts: i64,
    ) -> Result<TaskChunk, String> {
        let chunk = build_task_chunk(parent_goal, step_title, duration_minutes, now_ts)?;
        self.engine
            .upsert_task_chunks(vec![chunk.clone()])
            .map_err(|e| e.to_string())?;
        self.refresh(now_ts)?;
        Ok(chunk)
    }

    pub fn complete_task_direct(&mut self, task_id: &str, now_ts: i64) -> Result<(), String> {
        self.engine
            .complete_task_chunk(task_id.to_owned(), now_ts.max(0))
            .map_err(|e| e.to_string())?;
        if self.timer.active_task_id() == Some(task_id) {
            self.timer.clear_task();
        }
        self.refresh(now_ts)?;
        Ok(())
    }

    pub fn complete_timer_session(
        &mut self,
        now_ms: u64,
        now_ts: i64,
        completed: bool,
    ) -> Result<FocusSession, String> {
        let finished = self.timer.finish(now_ms, now_ts, completed);
        let session = build_focus_session(
            finished.task_id.as_deref(),
            finished.start_ts,
            finished.duration_seconds,
            finished.completed,
            now_ts,
        );
        self.engine
            .log_focus_session(session.clone())
            .map_err(|e| e.to_string())?;

        if finished.completed {
            if let Some(task_id) = finished.task_id.as_deref() {
                if let Err(err) = self
                    .engine
                    .complete_task_chunk(task_id.to_owned(), now_ts.max(0))
                {
                    let _ = self.refresh(now_ts);
                    return Err(err.to_string());
                }
            }
        }
        self.refresh(now_ts)?;
        Ok(session)
    }

    pub fn export_delta(&self, since_ts: i64) -> Result<DeltaStats, String> {
        let raw = self
            .engine
            .get_unsynced_changes(since_ts.max(0))
            .map_err(|e| e.to_string())?;
        inspect_delta_json(&raw)
    }

    pub fn import_delta(&mut self, raw_json: &str, now_ts: i64) -> Result<DeltaStats, String> {
        let stats = inspect_delta_json(raw_json)?;
        self.engine
            .apply_remote_changes(raw_json.trim().to_owned())
            .map_err(|e| e.to_string())?;
        self.refresh(now_ts)?;
        Ok(stats)
    }

    pub fn update_sync_cursor(&mut self, ts: i64) -> Result<(), String> {
        self.last_sync_ts = ts.max(0);
        if let Some(path) = &self.sync_cursor_path {
            save_sync_cursor(path, self.last_sync_ts)?;
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_workspace() -> FocusWorkspace {
        let engine = CoreEngine::new(":memory:".to_owned()).expect("in-memory core");
        FocusWorkspace::from_engine(engine, None, 0)
    }

    #[test]
    fn vocab_validation_and_bounds_match_protocol() {
        assert!(build_vocab_item("   ", "", "meaning", "", 100).is_err());
        assert!(build_vocab_item("focus", "", "   ", "", 100).is_err());

        let long_word = "a".repeat(250);
        let item = build_vocab_item(
            &long_word,
            " /ˈfəʊkəs/ ",
            "tập trung",
            "  Stay focused. ",
            -5,
        )
        .expect("valid vocab");
        assert_eq!(item.word.chars().count(), 200);
        assert_eq!(item.phonetic, "/ˈfəʊkəs/");
        assert_eq!(item.meaning, "tập trung");
        assert_eq!(item.example, "Stay focused.");
        assert_eq!(item.next_review_ts, 0);
        assert_eq!(item.interval_days, 1);
        assert_eq!(item.updated_at, 0);
        assert!(!item.is_deleted);
    }

    #[test]
    fn task_validation_defaults_goal_and_clamps_duration() {
        assert!(build_task_chunk("Goal", "   ", 15, 50).is_err());

        let chunk = build_task_chunk("  ", "Read 1 page", 5_000, 50).expect("valid task");
        assert_eq!(chunk.parent_goal, "Daily Focus");
        assert_eq!(chunk.step_title, "Read 1 page");
        assert_eq!(chunk.duration_minutes, 1440);

        let min_chunk = build_task_chunk("Learn Rust", "Open IDE", 0, 50).expect("valid min task");
        assert_eq!(min_chunk.duration_minutes, 1);
    }

    #[test]
    fn focus_timer_start_pause_resume_and_complete_cycle() {
        let mut timer = FocusTimer::new(25);
        let task = TaskChunk {
            id: "t1".to_owned(),
            parent_goal: "English".to_owned(),
            step_title: "Review 5 words".to_owned(),
            duration_minutes: 2,
            is_completed: false,
            updated_at: 100,
            is_deleted: false,
        };
        timer.select_task(&task);
        assert_eq!(timer.total_seconds(), 120);
        assert_eq!(timer.remaining_seconds(0), 120);

        timer.start(1_000, 1_000);
        assert_eq!(timer.status(), TimerStatus::Running);
        assert_eq!(timer.elapsed_seconds(31_000), 30);
        assert_eq!(timer.remaining_seconds(31_000), 90);

        timer.pause(31_000);
        assert_eq!(timer.status(), TimerStatus::Paused);
        assert_eq!(timer.elapsed_seconds(99_000), 30);

        timer.start(100_000, 1_100);
        assert_eq!(timer.elapsed_seconds(190_000), 120);
        assert!(timer.should_auto_complete(190_000));

        let finished = timer.finish(190_000, 1_190, true);
        assert_eq!(finished.task_id.as_deref(), Some("t1"));
        assert_eq!(finished.start_ts, 1_000);
        assert_eq!(finished.duration_seconds, 120);
        assert!(finished.completed);
        assert_eq!(timer.status(), TimerStatus::Idle);
        assert_eq!(timer.active_task_id(), None);
        assert_eq!(timer.total_seconds(), 25 * 60);
    }

    #[test]
    fn workspace_vocab_add_and_sm2_review_updates_due_list() {
        let mut ws = test_workspace();
        let added = ws
            .add_vocab(
                "resilient",
                "/rɪˈzɪliənt/",
                "kiên cường",
                "Be resilient.",
                1_000,
            )
            .expect("add vocab");
        assert_eq!(ws.due_vocab.len(), 1);

        let reviewed_good = ws
            .review_vocab(&added.id, 4, 1_010)
            .expect("review quality 4");
        assert_eq!(reviewed_good.interval_days, 6);
        assert!(ws.due_vocab.is_empty());

        // Later when due again, rating 1 ("Again") resets interval to 1 day.
        let future_ts = reviewed_good.next_review_ts;
        ws.refresh(future_ts).expect("refresh future due");
        assert_eq!(ws.due_vocab.len(), 1);
        let reviewed_again = ws
            .review_vocab(&added.id, 1, future_ts)
            .expect("review quality 1");
        assert_eq!(reviewed_again.interval_days, 1);
    }

    #[test]
    fn workspace_task_timer_logs_session_and_completes_task() {
        let mut ws = test_workspace();
        let task = ws
            .add_task("Ship MVP", "Write 5 tests", 5, 2_000)
            .expect("add task");
        assert_eq!(ws.pending_tasks.len(), 1);

        ws.timer.select_task(&task);
        ws.timer.start(0, 2_010);
        let session = ws
            .complete_timer_session(45_000, 2_055, true)
            .expect("complete focus session");
        assert_eq!(session.task_id, task.id);
        assert_eq!(session.duration_seconds, 45);
        assert!(session.completed);
        assert!(ws.pending_tasks.is_empty());

        // Free focus (no active task) also logs cleanly without failing task completion.
        ws.timer.start(50_000, 2_100);
        let free_session = ws
            .complete_timer_session(65_000, 2_115, true)
            .expect("complete free focus");
        assert_eq!(free_session.task_id, "");
        assert_eq!(free_session.duration_seconds, 15);
    }

    #[test]
    fn delta_sync_roundtrip_and_validation_work() {
        let mut win_ws = test_workspace();
        win_ws
            .add_vocab("iterate", "/ˈɪtəreɪt/", "lặp lại", "Iterate fast.", 100)
            .expect("add vocab");
        let task = win_ws
            .add_task("English", "Shadow 3 sentences", 5, 110)
            .expect("add task");
        win_ws.timer.select_task(&task);
        win_ws.timer.start(0, 120);
        win_ws
            .complete_timer_session(30_000, 150, true)
            .expect("log session");

        let exported = win_ws.export_delta(0).expect("export delta");
        assert_eq!(exported.vocab_count, 1);
        assert_eq!(exported.task_count, 1);
        assert_eq!(exported.session_count, 1);
        assert!(exported.max_updated_at >= 150);

        let mut peer_ws = test_workspace();
        let imported = peer_ws
            .import_delta(&exported.pretty_json, 200)
            .expect("import delta");
        assert_eq!(imported.vocab_count, 1);
        assert_eq!(peer_ws.due_vocab.len(), 1);
        assert_eq!(peer_ws.due_vocab[0].word, "iterate");
        assert!(peer_ws.pending_tasks.is_empty());

        assert!(inspect_delta_json("").is_err());
        assert!(inspect_delta_json("{bad json").is_err());

        // Sparse payload without optional sections also imports cleanly.
        let mut sparse_ws = test_workspace();
        let sparse = r#"{"vocabs":[{"id":"v_sparse","word":"anchor","phonetic":"","meaning":"mỏ neo","example":"","next_review_ts":50,"interval_days":1,"updated_at":100}]}"#;
        let sparse_stats = sparse_ws
            .import_delta(sparse, 200)
            .expect("sparse delta import");
        assert_eq!(sparse_stats.vocab_count, 1);
        assert_eq!(sparse_stats.task_count, 0);
        assert_eq!(sparse_ws.due_vocab.len(), 1);
    }

    #[test]
    fn delta_file_and_sync_cursor_roundtrip() {
        assert!(save_text_file(Path::new(""), "{}").is_err());
        assert!(load_text_file(Path::new("")).is_err());

        let dir = std::env::temp_dir().join(format!("focus_win_test_{}", now_epoch_seconds()));
        std::fs::create_dir_all(&dir).expect("create temp dir");
        let delta_path = dir.join("delta.json");
        let cursor_path = dir.join("cursor.json");

        save_text_file(&delta_path, "{\"vocabs\":[],\"tasks\":[],\"sessions\":[]}")
            .expect("save delta");
        let loaded = load_text_file(&delta_path).expect("load delta");
        let stats = inspect_delta_json(&loaded).expect("inspect loaded");
        assert_eq!(stats.vocab_count, 0);

        assert_eq!(load_sync_cursor(&cursor_path), 0);
        save_sync_cursor(&cursor_path, 1_700_000_123).expect("save cursor");
        assert_eq!(load_sync_cursor(&cursor_path), 1_700_000_123);

        let _ = std::fs::remove_dir_all(&dir);
    }
}
