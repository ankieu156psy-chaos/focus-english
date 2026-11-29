use crate::{sync, CoreError, FocusSession, TaskChunk, VocabItem};
use rusqlite::{params, Connection, OptionalExtension, Row};

pub struct Database {
    pub(crate) conn: Connection,
}

impl Database {
    pub fn open(path: &str) -> Result<Self, CoreError> {
        let conn = Connection::open(path).map_err(db_err)?;
        conn.execute_batch(
            "PRAGMA journal_mode=WAL;
             PRAGMA busy_timeout=2000;
             CREATE TABLE IF NOT EXISTS vocab_items (
                 id TEXT PRIMARY KEY,
                 word TEXT NOT NULL,
                 phonetic TEXT NOT NULL,
                 meaning TEXT NOT NULL,
                 example TEXT NOT NULL,
                 next_review_ts INTEGER NOT NULL,
                 interval_days INTEGER NOT NULL,
                 updated_at INTEGER NOT NULL,
                 is_deleted INTEGER NOT NULL DEFAULT 0
             );
             CREATE TABLE IF NOT EXISTS task_chunks (
                 id TEXT PRIMARY KEY,
                 parent_goal TEXT NOT NULL,
                 step_title TEXT NOT NULL,
                 duration_minutes INTEGER NOT NULL,
                 is_completed INTEGER NOT NULL DEFAULT 0,
                 updated_at INTEGER NOT NULL,
                 is_deleted INTEGER NOT NULL DEFAULT 0
             );
             CREATE TABLE IF NOT EXISTS focus_sessions (
                 id TEXT PRIMARY KEY,
                 task_id TEXT NOT NULL,
                 start_ts INTEGER NOT NULL,
                 duration_seconds INTEGER NOT NULL,
                 completed INTEGER NOT NULL DEFAULT 0,
                 updated_at INTEGER NOT NULL
             );
             CREATE INDEX IF NOT EXISTS idx_vocab_due ON vocab_items (is_deleted, next_review_ts);
             CREATE INDEX IF NOT EXISTS idx_vocab_updated ON vocab_items (updated_at);
             CREATE INDEX IF NOT EXISTS idx_tasks_pending ON task_chunks (is_deleted, is_completed, updated_at);
             CREATE INDEX IF NOT EXISTS idx_tasks_updated ON task_chunks (updated_at);
             CREATE INDEX IF NOT EXISTS idx_sessions_updated ON focus_sessions (updated_at);",
        )
        .map_err(db_err)?;
        Ok(Self { conn })
    }

    pub fn put_vocab(&self, x: &VocabItem) -> Result<(), CoreError> {
        put_vocab_with(&self.conn, x)
    }

    pub fn vocab(&self, id: &str) -> Result<Option<VocabItem>, CoreError> {
        self.conn
            .query_row(
                "SELECT id,word,phonetic,meaning,example,next_review_ts,interval_days,updated_at,is_deleted
                 FROM vocab_items WHERE id=?1 AND is_deleted=0",
                [id],
                row_to_vocab,
            )
            .optional()
            .map_err(db_err)
    }

    pub fn due_vocabs(&self, ts: i64, limit: u32) -> Result<Vec<VocabItem>, CoreError> {
        let mut s = self
            .conn
            .prepare(
                "SELECT id,word,phonetic,meaning,example,next_review_ts,interval_days,updated_at,is_deleted
                 FROM vocab_items
                 WHERE is_deleted=0 AND next_review_ts<=?1
                 ORDER BY next_review_ts ASC, updated_at ASC, id ASC
                 LIMIT ?2",
            )
            .map_err(db_err)?;
        let rows = s
            .query_map(params![ts, limit], row_to_vocab)
            .map_err(db_err)?;
        rows.collect::<Result<Vec<_>, _>>().map_err(db_err)
    }

    pub fn put_tasks(&mut self, chunks: &[TaskChunk]) -> Result<(), CoreError> {
        let tx = self.conn.transaction().map_err(db_err)?;
        for chunk in chunks {
            put_task_with(&tx, chunk)?;
        }
        tx.commit().map_err(db_err)
    }

    pub fn tasks(&self, limit: u32) -> Result<Vec<TaskChunk>, CoreError> {
        let mut s = self
            .conn
            .prepare(
                "SELECT id,parent_goal,step_title,duration_minutes,is_completed,updated_at,is_deleted
                 FROM task_chunks
                 WHERE is_deleted=0 AND is_completed=0
                 ORDER BY updated_at ASC, id ASC
                 LIMIT ?1",
            )
            .map_err(db_err)?;
        let rows = s.query_map([limit], row_to_task).map_err(db_err)?;
        rows.collect::<Result<Vec<_>, _>>().map_err(db_err)
    }

    pub fn complete_task(&self, id: &str, ts: i64) -> Result<(), CoreError> {
        // Never regress updated_at; advance monotonically on same-second or clock-skew completion
        // so Delta Sync (`updated_at > last_sync_ts`) reliably observes the completion.
        let n = self
            .conn
            .execute(
                "UPDATE task_chunks
                 SET is_completed=1,
                     updated_at=CASE
                         WHEN ?2 > updated_at THEN ?2
                         WHEN is_completed=0 AND updated_at < 9223372036854775807 THEN updated_at + 1
                         ELSE updated_at
                     END
                 WHERE id=?1 AND is_deleted=0",
                params![id, ts],
            )
            .map_err(db_err)?;
        if n == 0 {
            return Err(CoreError::NotFound { id: id.to_string() });
        }
        Ok(())
    }

    pub fn put_session(&self, x: &FocusSession) -> Result<(), CoreError> {
        put_session_with(&self.conn, x)
    }

    pub fn apply_delta(&mut self, delta: &sync::Delta) -> Result<(), CoreError> {
        let tx = self.conn.transaction().map_err(db_err)?;
        for vocab in &delta.vocabs {
            put_vocab_with(&tx, vocab)?;
        }
        for task in &delta.tasks {
            put_task_with(&tx, task)?;
        }
        for session in &delta.sessions {
            put_session_with(&tx, session)?;
        }
        tx.commit().map_err(db_err)
    }

    pub fn changes(
        &self,
        ts: i64,
    ) -> Result<(Vec<VocabItem>, Vec<TaskChunk>, Vec<FocusSession>), CoreError> {
        let mut vs = self
            .conn
            .prepare(
                "SELECT id,word,phonetic,meaning,example,next_review_ts,interval_days,updated_at,is_deleted
                 FROM vocab_items WHERE updated_at>?1 ORDER BY updated_at ASC, id ASC",
            )
            .map_err(db_err)?;
        let vocabs = vs
            .query_map([ts], row_to_vocab)
            .map_err(db_err)?
            .collect::<Result<Vec<_>, _>>()
            .map_err(db_err)?;

        let mut ts_stmt = self
            .conn
            .prepare(
                "SELECT id,parent_goal,step_title,duration_minutes,is_completed,updated_at,is_deleted
                 FROM task_chunks WHERE updated_at>?1 ORDER BY updated_at ASC, id ASC",
            )
            .map_err(db_err)?;
        let tasks = ts_stmt
            .query_map([ts], row_to_task)
            .map_err(db_err)?
            .collect::<Result<Vec<_>, _>>()
            .map_err(db_err)?;

        let mut fs = self
            .conn
            .prepare(
                "SELECT id,task_id,start_ts,duration_seconds,completed,updated_at
                 FROM focus_sessions WHERE updated_at>?1 ORDER BY updated_at ASC, id ASC",
            )
            .map_err(db_err)?;
        let sessions = fs
            .query_map([ts], row_to_session)
            .map_err(db_err)?
            .collect::<Result<Vec<_>, _>>()
            .map_err(db_err)?;

        Ok((vocabs, tasks, sessions))
    }
}

fn put_vocab_with(conn: &Connection, x: &VocabItem) -> Result<(), CoreError> {
    conn.execute(
        "INSERT INTO vocab_items VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9)
         ON CONFLICT(id) DO UPDATE SET
             word=excluded.word,
             phonetic=excluded.phonetic,
             meaning=excluded.meaning,
             example=excluded.example,
             next_review_ts=excluded.next_review_ts,
             interval_days=excluded.interval_days,
             updated_at=excluded.updated_at,
             is_deleted=excluded.is_deleted
         WHERE excluded.updated_at >= vocab_items.updated_at",
        params![
            x.id,
            x.word,
            x.phonetic,
            x.meaning,
            x.example,
            x.next_review_ts,
            x.interval_days,
            x.updated_at,
            x.is_deleted as i32
        ],
    )
    .map_err(db_err)
    .map(|_| ())
}

fn put_task_with(conn: &Connection, x: &TaskChunk) -> Result<(), CoreError> {
    conn.execute(
        "INSERT INTO task_chunks VALUES (?1,?2,?3,?4,?5,?6,?7)
         ON CONFLICT(id) DO UPDATE SET
             parent_goal=excluded.parent_goal,
             step_title=excluded.step_title,
             duration_minutes=excluded.duration_minutes,
             is_completed=excluded.is_completed,
             updated_at=excluded.updated_at,
             is_deleted=excluded.is_deleted
         WHERE excluded.updated_at >= task_chunks.updated_at",
        params![
            x.id,
            x.parent_goal,
            x.step_title,
            x.duration_minutes,
            x.is_completed as i32,
            x.updated_at,
            x.is_deleted as i32
        ],
    )
    .map_err(db_err)
    .map(|_| ())
}

fn put_session_with(conn: &Connection, x: &FocusSession) -> Result<(), CoreError> {
    conn.execute(
        "INSERT INTO focus_sessions VALUES (?1,?2,?3,?4,?5,?6)
         ON CONFLICT(id) DO UPDATE SET
             task_id=excluded.task_id,
             start_ts=excluded.start_ts,
             duration_seconds=excluded.duration_seconds,
             completed=excluded.completed,
             updated_at=excluded.updated_at
         WHERE excluded.updated_at >= focus_sessions.updated_at",
        params![
            x.id,
            x.task_id,
            x.start_ts,
            x.duration_seconds,
            x.completed as i32,
            x.updated_at
        ],
    )
    .map_err(db_err)
    .map(|_| ())
}

fn row_to_vocab(r: &Row<'_>) -> rusqlite::Result<VocabItem> {
    Ok(VocabItem {
        id: r.get(0)?,
        word: r.get(1)?,
        phonetic: r.get(2)?,
        meaning: r.get(3)?,
        example: r.get(4)?,
        next_review_ts: r.get(5)?,
        interval_days: r.get(6)?,
        updated_at: r.get(7)?,
        is_deleted: r.get::<_, i32>(8)? != 0,
    })
}

fn row_to_task(r: &Row<'_>) -> rusqlite::Result<TaskChunk> {
    Ok(TaskChunk {
        id: r.get(0)?,
        parent_goal: r.get(1)?,
        step_title: r.get(2)?,
        duration_minutes: r.get(3)?,
        is_completed: r.get::<_, i32>(4)? != 0,
        updated_at: r.get(5)?,
        is_deleted: r.get::<_, i32>(6)? != 0,
    })
}

fn row_to_session(r: &Row<'_>) -> rusqlite::Result<FocusSession> {
    Ok(FocusSession {
        id: r.get(0)?,
        task_id: r.get(1)?,
        start_ts: r.get(2)?,
        duration_seconds: r.get(3)?,
        completed: r.get::<_, i32>(4)? != 0,
        updated_at: r.get(5)?,
    })
}

fn db_err(e: rusqlite::Error) -> CoreError {
    CoreError::DbError { msg: e.to_string() }
}
