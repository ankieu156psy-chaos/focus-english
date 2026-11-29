use std::sync::{Arc, Mutex};

use thiserror::Error;

mod db;
mod srs;
mod sync;

/// Errors returned by the Rust core and exposed through UniFFI.
#[derive(Debug, Error, uniffi::Error)]
pub enum CoreError {
    #[error("database error: {msg}")]
    DbError { msg: String },
    #[error("JSON error: {msg}")]
    JsonError { msg: String },
    #[error("record not found: {id}")]
    NotFound { id: String },
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct VocabItem {
    pub id: String,
    pub word: String,
    pub phonetic: String,
    pub meaning: String,
    pub example: String,
    pub next_review_ts: i64,
    pub interval_days: i32,
    pub updated_at: i64,
    #[serde(default)]
    pub is_deleted: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct TaskChunk {
    pub id: String,
    pub parent_goal: String,
    pub step_title: String,
    pub duration_minutes: i32,
    #[serde(default)]
    pub is_completed: bool,
    pub updated_at: i64,
    #[serde(default)]
    pub is_deleted: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct FocusSession {
    pub id: String,
    pub task_id: String,
    pub start_ts: i64,
    pub duration_seconds: i32,
    #[serde(default)]
    pub completed: bool,
    pub updated_at: i64,
}

/// Thread-safe facade over the SQLite-backed core.
#[derive(uniffi::Object)]
pub struct CoreEngine {
    database: Mutex<db::Database>,
}

#[uniffi::export]
impl CoreEngine {
    #[uniffi::constructor]
    pub fn new(db_path: String) -> Result<Arc<Self>, CoreError> {
        Ok(Arc::new(Self {
            database: Mutex::new(db::Database::open(&db_path)?),
        }))
    }

    pub fn upsert_vocab(&self, item: VocabItem) -> Result<(), CoreError> {
        self.database
            .lock()
            .map_err(|_| lock_error())?
            .put_vocab(&item)
    }

    pub fn get_due_vocabs(&self, current_ts: i64, limit: u32) -> Result<Vec<VocabItem>, CoreError> {
        self.database
            .lock()
            .map_err(|_| lock_error())?
            .due_vocabs(current_ts, limit)
    }

    pub fn review_vocab(
        &self,
        id: String,
        quality: u8,
        current_ts: i64,
    ) -> Result<VocabItem, CoreError> {
        let database = self.database.lock().map_err(|_| lock_error())?;
        let mut item = database
            .vocab(&id)?
            .ok_or_else(|| CoreError::NotFound { id: id.clone() })?;
        // VocabItem intentionally keeps the wire contract small; use the standard
        // SM-2 starting ease (2.5) for each review and persist the new interval.
        let (interval_days, _ease) = srs::review(item.interval_days, 2.5, quality);
        item.interval_days = interval_days;
        item.next_review_ts = current_ts.saturating_add(i64::from(interval_days) * 86_400);
        // Keep updated_at deterministic and strictly advancing over prior/skewed timestamps
        // so LWW upserts accept the review and Delta Sync (`updated_at > last_sync_ts`) picks it up.
        item.updated_at = if current_ts > item.updated_at {
            current_ts
        } else {
            item.updated_at.saturating_add(1)
        };
        database.put_vocab(&item)?;
        Ok(item)
    }

    pub fn upsert_task_chunks(&self, chunks: Vec<TaskChunk>) -> Result<(), CoreError> {
        let mut database = self.database.lock().map_err(|_| lock_error())?;
        database.put_tasks(&chunks)
    }

    pub fn get_pending_tasks(&self, limit: u32) -> Result<Vec<TaskChunk>, CoreError> {
        self.database.lock().map_err(|_| lock_error())?.tasks(limit)
    }

    pub fn complete_task_chunk(&self, id: String, current_ts: i64) -> Result<(), CoreError> {
        self.database
            .lock()
            .map_err(|_| lock_error())?
            .complete_task(&id, current_ts)
    }

    pub fn log_focus_session(&self, session: FocusSession) -> Result<(), CoreError> {
        self.database
            .lock()
            .map_err(|_| lock_error())?
            .put_session(&session)
    }

    pub fn get_unsynced_changes(&self, last_sync_ts: i64) -> Result<String, CoreError> {
        let database = self.database.lock().map_err(|_| lock_error())?;
        let (vocabs, tasks, sessions) = database.changes(last_sync_ts)?;
        sync::encode(vocabs, tasks, sessions)
    }

    pub fn apply_remote_changes(&self, json_payload: String) -> Result<(), CoreError> {
        let delta = sync::decode(&json_payload)?;
        let mut database = self.database.lock().map_err(|_| lock_error())?;
        database.apply_delta(&delta)
    }
}

fn lock_error() -> CoreError {
    CoreError::DbError {
        msg: "database lock poisoned".to_owned(),
    }
}

#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_owned()
}

uniffi::setup_scaffolding!();

#[cfg(test)]
mod tests {
    use super::*;

    fn vocab(id: &str, updated_at: i64) -> VocabItem {
        VocabItem {
            id: id.to_owned(),
            word: "focus".to_owned(),
            phonetic: "fəʊkəs".to_owned(),
            meaning: "tập trung".to_owned(),
            example: "Focus on one task.".to_owned(),
            next_review_ts: 0,
            interval_days: 1,
            updated_at,
            is_deleted: false,
        }
    }

    fn task(id: &str, updated_at: i64) -> TaskChunk {
        TaskChunk {
            id: id.to_owned(),
            parent_goal: "goal".to_owned(),
            step_title: "Read".to_owned(),
            duration_minutes: 5,
            is_completed: false,
            updated_at,
            is_deleted: false,
        }
    }

    #[test]
    fn core_version_matches_package() {
        assert_eq!(core_version(), "0.1.0");
    }

    #[test]
    fn vocab_review_updates_schedule_and_delta() {
        let engine = CoreEngine::new(":memory:".to_owned()).expect("in-memory database");
        engine.upsert_vocab(vocab("v1", 10)).expect("insert vocab");
        assert_eq!(engine.get_due_vocabs(0, 10).expect("due query").len(), 1);

        let reviewed = engine
            .review_vocab("v1".to_owned(), 5, 100)
            .expect("review vocab");
        assert_eq!(reviewed.interval_days, 6);
        assert_eq!(reviewed.next_review_ts, 100 + 6 * 86_400);
        assert_eq!(reviewed.updated_at, 100);
        assert!(engine
            .get_due_vocabs(100, 10)
            .expect("due query")
            .is_empty());

        assert_eq!(
            sync::decode(&engine.get_unsynced_changes(100).expect("at ts 100"))
                .expect("decode")
                .vocabs
                .len(),
            0
        );

        let payload = engine.get_unsynced_changes(0).expect("encode delta");
        assert!(payload.contains("\"vocabs\""));
        let clone = CoreEngine::new(":memory:".to_owned()).expect("second database");
        clone.apply_remote_changes(payload).expect("apply delta");
        assert_eq!(
            clone
                .get_due_vocabs(i64::MAX, 10)
                .expect("query clone")
                .len(),
            1
        );
    }

    #[test]
    fn review_vocab_advances_timestamp_on_same_second_or_clock_skew_and_rejects_deleted() {
        let engine = CoreEngine::new(":memory:".to_owned()).expect("in-memory database");
        engine.upsert_vocab(vocab("v1", 200)).expect("insert vocab");

        let reviewed = engine
            .review_vocab("v1".to_owned(), 4, 150)
            .expect("review with older clock");
        assert_eq!(reviewed.updated_at, 201);
        assert_eq!(reviewed.next_review_ts, 150 + 6 * 86_400);
        let delta = sync::decode(&engine.get_unsynced_changes(200).expect("unsynced"))
            .expect("decode delta");
        assert_eq!(delta.vocabs.len(), 1);

        let mut deleted = vocab("v2", 10);
        deleted.is_deleted = true;
        engine.upsert_vocab(deleted).expect("insert deleted vocab");
        assert!(engine
            .get_due_vocabs(i64::MAX, 10)
            .expect("due excludes deleted")
            .iter()
            .all(|v| v.id != "v2"));
        assert!(matches!(
            engine.review_vocab("v2".to_owned(), 5, 50),
            Err(CoreError::NotFound { id }) if id == "v2"
        ));
    }

    #[test]
    fn task_completion_and_focus_session_are_persisted() {
        let engine = CoreEngine::new(":memory:".to_owned()).expect("in-memory database");
        engine
            .upsert_task_chunks(vec![task("t1", 10)])
            .expect("insert task");
        assert_eq!(
            engine.get_pending_tasks(10).expect("pending query").len(),
            1
        );
        engine
            .complete_task_chunk("t1".to_owned(), 20)
            .expect("complete task");
        assert!(engine
            .get_pending_tasks(10)
            .expect("pending query")
            .is_empty());
        let changes = sync::decode(&engine.get_unsynced_changes(10).expect("changes after 10"))
            .expect("decode");
        assert_eq!(changes.tasks.len(), 1);
        assert!(changes.tasks[0].is_completed);
        assert_eq!(changes.tasks[0].updated_at, 20);

        assert!(matches!(
            engine.complete_task_chunk("missing".to_owned(), 20),
            Err(CoreError::NotFound { .. })
        ));

        engine
            .log_focus_session(FocusSession {
                id: "s1".to_owned(),
                task_id: "t1".to_owned(),
                start_ts: 20,
                duration_seconds: 300,
                completed: true,
                updated_at: 20,
            })
            .expect("log focus session");
        let payload = engine.get_unsynced_changes(0).expect("session delta");
        assert!(payload.contains("\"sessions\""));
    }

    #[test]
    fn complete_task_never_regresses_timestamp_and_rejects_deleted() {
        let engine = CoreEngine::new(":memory:".to_owned()).expect("in-memory database");
        let mut deleted = task("t_del", 10);
        deleted.is_deleted = true;
        engine
            .upsert_task_chunks(vec![task("t_same", 100), task("t_skew", 200), deleted])
            .expect("insert tasks");

        // Deleted tasks must not appear in pending list and cannot be completed.
        let pending_ids: Vec<_> = engine
            .get_pending_tasks(10)
            .expect("pending")
            .into_iter()
            .map(|t| t.id)
            .collect();
        assert_eq!(pending_ids, vec!["t_same", "t_skew"]);
        assert!(matches!(
            engine.complete_task_chunk("t_del".to_owned(), 300),
            Err(CoreError::NotFound { id }) if id == "t_del"
        ));

        // Same-second and clock-skew completions must advance updated_at monotonically.
        engine
            .complete_task_chunk("t_same".to_owned(), 100)
            .expect("same-second completion");
        engine
            .complete_task_chunk("t_skew".to_owned(), 150)
            .expect("clock-skew completion");

        let delta_same =
            sync::decode(&engine.get_unsynced_changes(100).expect("after 100")).expect("decode");
        assert_eq!(
            delta_same
                .tasks
                .iter()
                .find(|t| t.id == "t_same")
                .expect("t_same synced")
                .updated_at,
            101
        );
        assert_eq!(
            delta_same
                .tasks
                .iter()
                .find(|t| t.id == "t_skew")
                .expect("t_skew synced")
                .updated_at,
            201
        );
    }

    #[test]
    fn lww_tie_breaking_tombstones_and_limits_work_as_specified() {
        let engine = CoreEngine::new(":memory:".to_owned()).expect("in-memory database");
        let mut v_old = vocab("v1", 100);
        v_old.meaning = "local-100".to_owned();
        engine.upsert_vocab(v_old).expect("insert local");

        // Stale remote update (99 < 100) is ignored.
        let mut v_stale = vocab("v1", 99);
        v_stale.meaning = "remote-99".to_owned();
        let stale_payload = sync::encode(vec![v_stale], vec![], vec![]).expect("encode stale");
        engine
            .apply_remote_changes(stale_payload)
            .expect("apply stale");
        assert_eq!(
            engine.get_due_vocabs(100, 10).expect("due")[0].meaning,
            "local-100"
        );

        // Equal timestamp tie (100 >= 100) overwrites per LWW >= contract.
        let mut v_tie = vocab("v1", 100);
        v_tie.meaning = "remote-tie-100".to_owned();
        let tie_payload = sync::encode(vec![v_tie], vec![], vec![]).expect("encode tie");
        engine.apply_remote_changes(tie_payload).expect("apply tie");
        assert_eq!(
            engine.get_due_vocabs(100, 10).expect("due")[0].meaning,
            "remote-tie-100"
        );

        // Soft-delete tombstone hides item from queries but remains in unsynced delta.
        let mut v_tombstone = vocab("v1", 101);
        v_tombstone.is_deleted = true;
        let del_payload = sync::encode(vec![v_tombstone], vec![], vec![]).expect("encode del");
        engine.apply_remote_changes(del_payload).expect("apply del");
        assert!(engine.get_due_vocabs(i64::MAX, 10).expect("due").is_empty());

        let exported = engine.get_unsynced_changes(100).expect("export tombstone");
        let decoded = sync::decode(&exported).expect("decode tombstone");
        assert_eq!(decoded.vocabs.len(), 1);
        assert!(decoded.vocabs[0].is_deleted);

        // Limit = 0 returns empty cleanly.
        engine.upsert_vocab(vocab("v2", 102)).expect("insert v2");
        assert!(engine
            .get_due_vocabs(i64::MAX, 0)
            .expect("limit 0")
            .is_empty());
        assert_eq!(
            engine.get_due_vocabs(i64::MAX, 1).expect("limit 1").len(),
            1
        );
    }

    #[test]
    fn errors_and_json_schema_fields_are_enforced() {
        assert!(matches!(
            CoreEngine::new("/nonexistent_dir_xyz/nested/db.sqlite".to_owned()),
            Err(CoreError::DbError { .. })
        ));

        let engine = CoreEngine::new(":memory:".to_owned()).expect("in-memory database");
        engine.upsert_vocab(vocab("v1", 10)).expect("insert vocab");
        engine
            .upsert_task_chunks(vec![task("t1", 11)])
            .expect("insert task");
        engine
            .log_focus_session(FocusSession {
                id: "s1".to_owned(),
                task_id: "t1".to_owned(),
                start_ts: 12,
                duration_seconds: 120,
                completed: true,
                updated_at: 13,
            })
            .expect("insert session");

        let json_str = engine.get_unsynced_changes(0).expect("export delta");
        let value: serde_json::Value = serde_json::from_str(&json_str).expect("parse json");
        assert!(value.get("vocabs").and_then(|v| v.as_array()).is_some());
        assert!(value.get("tasks").and_then(|v| v.as_array()).is_some());
        assert!(value.get("sessions").and_then(|v| v.as_array()).is_some());
        assert_eq!(value["vocabs"][0]["next_review_ts"], 0);
        assert_eq!(value["vocabs"][0]["interval_days"], 1);
        assert_eq!(value["vocabs"][0]["is_deleted"], false);
        assert_eq!(value["tasks"][0]["parent_goal"], "goal");
        assert_eq!(value["tasks"][0]["step_title"], "Read");
        assert_eq!(value["tasks"][0]["duration_minutes"], 5);
        assert_eq!(value["tasks"][0]["is_completed"], false);
        assert_eq!(value["sessions"][0]["task_id"], "t1");
        assert_eq!(value["sessions"][0]["start_ts"], 12);
        assert_eq!(value["sessions"][0]["duration_seconds"], 120);
        assert_eq!(value["sessions"][0]["completed"], true);

        assert!(matches!(
            engine.apply_remote_changes("{bad json".to_owned()),
            Err(CoreError::JsonError { .. })
        ));
    }
}
