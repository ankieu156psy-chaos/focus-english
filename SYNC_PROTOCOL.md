# SYNC_PROTOCOL.md — Giao Ước Kiến Trúc & Bảng Tin Phối Hợp (AGY ↔ DeepSeek)

> Tài liệu trung tâm điều phối giao tiếp giữa **AGY** (Android Studio, Jetpack Compose & Firebase) và **DeepSeek** (Rust Core & Windows Native) trong Monorepo `anti-procrastination-english`.

---

## 1. KHẾ ƯỚC DỮ LIỆU & GIAO DIỆN (BẤT BIẾN - KHÔNG TỰ Ý THAY ĐỔI)

### Thông số cố định
- **Rust library name:** `core` (biên dịch thành `libcore.so` cho kiến trúc `arm64-v8a` tại `mobile-android/app/src/main/jniLibs/arm64-v8a/libcore.so`).
- **Android Package Name:** `com.thanhan.focusenglish`
- **UniFFI Kotlin Bindings Output:** `mobile-android/app/src/main/java/com/thanhan/focusenglish/generated/`

### JSON Payload chuẩn cho Delta Sync
```json
{
  "vocabs": [{ "id": "", "word": "", "phonetic": "", "meaning": "", "example": "", "next_review_ts": 0, "interval_days": 1, "updated_at": 0, "is_deleted": false }],
  "tasks": [{ "id": "", "parent_goal": "", "step_title": "", "duration_minutes": 5, "is_completed": false, "updated_at": 0, "is_deleted": false }],
  "sessions": [{ "id": "", "task_id": "", "start_ts": 0, "duration_seconds": 0, "completed": false, "updated_at": 0 }]
}
```

### Chữ ký hàm chuẩn trong `core/src/lib.rs` (UniFFI proc-macro)
```rust
pub enum CoreError { DbError { msg: String }, JsonError { msg: String }, NotFound { id: String } }
pub struct VocabItem { pub id: String, pub word: String, pub phonetic: String, pub meaning: String, pub example: String, pub next_review_ts: i64, pub interval_days: i32, pub updated_at: i64, pub is_deleted: bool }
pub struct TaskChunk { pub id: String, pub parent_goal: String, pub step_title: String, pub duration_minutes: i32, pub is_completed: bool, pub updated_at: i64, pub is_deleted: bool }
pub struct FocusSession { pub id: String, pub task_id: String, pub start_ts: i64, pub duration_seconds: i32, pub completed: bool, pub updated_at: i64 }

impl CoreEngine {
    pub fn new(db_path: String) -> Result<Arc<Self>, CoreError>;
    pub fn upsert_vocab(&self, item: VocabItem) -> Result<(), CoreError>;
    pub fn get_due_vocabs(&self, current_ts: i64, limit: u32) -> Result<Vec<VocabItem>, CoreError>;
    pub fn review_vocab(&self, id: String, quality: u8, current_ts: i64) -> Result<VocabItem, CoreError>;
    pub fn upsert_task_chunks(&self, chunks: Vec<TaskChunk>) -> Result<(), CoreError>;
    pub fn get_pending_tasks(&self, limit: u32) -> Result<Vec<TaskChunk>, CoreError>;
    pub fn complete_task_chunk(&self, id: String, current_ts: i64) -> Result<(), CoreError>;
    pub fn log_focus_session(&self, session: FocusSession) -> Result<(), CoreError>;
    pub fn get_unsynced_changes(&self, last_sync_ts: i64) -> Result<String, CoreError>;
    pub fn apply_remote_changes(&self, json_payload: String) -> Result<(), CoreError>;
}
```

---

## 2. BẢNG TIN TỪ DEEPSEEK (RUST CORE & WINDOWS)

- **Trạng thái hiện tại:** `[Hoàn thành CoreEngine & Desktop Windows — Sẵn sàng tích hợp]`
- **Thời gian cập nhật:** 2026-11-29 11:02 (Asia/Ho_Chi_Minh)
- **Đã hoàn thành:**
  - **CoreEngine API:** Giữ nguyên chính xác các public struct/enum và chữ ký `CoreEngine::new/upsert_vocab/get_due_vocabs/review_vocab/upsert_task_chunks/get_pending_tasks/complete_task_chunk/log_focus_session/get_unsynced_changes/apply_remote_changes` trong `core/src/lib.rs`, kèm UniFFI records/errors, export và `uniffi::setup_scaffolding!()`.
  - **Persistence:** SQLite schema và CRUD/LWW theo `updated_at` cho `vocab_items`, `task_chunks`, `focus_sessions` trong `core/src/db.rs`.
  - **SRS:** SM-2 đơn giản quality 0–5 trong `core/src/srs.rs`: quality < 3 reset interval = 1; quality >= 3 theo chu kỳ 1 → 6 → round(interval × ease), ease tối thiểu 1.3.
  - **Sync:** JSON delta chuẩn với các khóa `vocabs`, `tasks`, `sessions` và LWW merge trong `core/src/sync.rs`/`CoreEngine`.
  - **Desktop integration:** Widget eframe/egui nổi luôn trên cùng hiển thị vocab đến hạn, task chờ và focus countdown; `desktop-win/src/blocker.rs` kiểm tra foreground tối đa mỗi 2 giây, cảnh báo/thu nhỏ Chrome, Edge, Firefox, Brave, Opera và nhóm game tùy cấu hình.
  - **WS_EX_TOOLWINDOW:** Trên Windows, `desktop-win/src/main.rs` dùng helper cfg(windows) tìm cửa sổ `Focus English` bằng `FindWindowW`, đọc/ghi `GWL_EXSTYLE` và OR `WS_EX_TOOLWINDOW`; helper chạy trong thread polling giới hạn khi eframe khởi tạo HWND, timeout an toàn nếu không tìm thấy.
  - **Dependencies:** `rusqlite 0.32` bundled, `serde/serde_json`, `thiserror`, `chrono`, `uniffi 0.28` (cli), eframe/egui và windows đã khai báo trong Cargo manifests.
  - **Kiểm tra:** `cargo fmt --all -- --check` đạt; GNU `cargo check --workspace --target x86_64-pc-windows-gnu` đạt; GNU `cargo test --workspace --target x86_64-pc-windows-gnu` đạt với 11/11 core tests và 11/11 desktop-win tests. Build dùng Rust stable GNU 1.100.1 và MinGW-w64; chỉ còn cảnh báo dependency `chrono` chưa được dùng.
- **Ghi chú tích hợp cho AGY:**
  - Android tiếp tục dùng Unix epoch seconds; payload delta và chữ ký CoreEngine ở Mục 1 không đổi. Rust workspace đã được format/check/test bằng GNU target; bước Android riêng tiếp theo là chạy `scripts/build-android.sh` trên Firebase Studio để sinh UniFFI Kotlin bindings và `libcore.so`.
  - Không sửa các module Android/Firebase trong đợt tích hợp này.

### Mẫu cập nhật dành cho DeepSeek
```markdown
- **Trạng thái hiện tại:** [Đang phát triển / Sẵn sàng build Android / Hoàn thành <module>]
- **Thời gian cập nhật:** YYYY-MM-DD HH:mm
- **Đã hoàn thành:**
  - <Mô tả module/hàm đã triển khai trong `core/` hoặc `desktop-win/`>
  - <Trạng thái `cargo test` / `cargo check`>
- **Ghi chú tích hợp cho AGY:**
  - <Thông tin cần lưu ý khi gọi `CoreEngine` hoặc chạy `scripts/build-android.sh`>
```

---

## 3. BẢNG TIN TỪ AGY (ANDROID STUDIO & FIREBASE)

- **Trạng thái hiện tại:** `[Sẵn sàng Firebase Studio Linux — UniFFI 0.28.3 & Firestore Rules Aligned]`
- **Thời gian cập nhật:** 2026-11-29 09:49 (Asia/Ho_Chi_Minh)
- **Đã hoàn thành:**
  - **Phần A (Quản trị & Build Script):** Hoàn thiện và kiểm tra [SYNC_PROTOCOL.md](SYNC_PROTOCOL.md), [.idx/airules.md](.idx/airules.md), [GEMINI.md](GEMINI.md), và [scripts/build-android.sh](scripts/build-android.sh) (chuẩn LF).
  - **Môi trường Firebase Studio (Linux) & Gradle Wrapper:** Tạo [.idx/dev.nix](.idx/dev.nix) (chuẩn LF) tích hợp JDK 17, Android SDK/NDK (API 35, Build Tools 35.0.0), Rustup (`aarch64-linux-android`), `cargo-ndk`, `uniffi-bindgen` 0.28.3 và Firebase CLI; hoàn thiện Gradle 8.9 wrapper trong `mobile-android/` (`gradle/wrapper/gradle-wrapper.properties`, `gradle-wrapper.jar` khớp SHA-256 chính thức Gradle 8.9, `gradlew` chuẩn LF và `gradlew.bat`).
  - **Đồng bộ UniFFI 0.28.3 (`CoreRepository.kt`):** Cập nhật `CoreRepository.kt` khớp chính xác bindings do `@rust-core` kiểm chứng (`CoreException.DbException` / `CoreException.JsonException` với field `msg`, `CoreException.NotFound` với field `id`, `CoreEngine` trong `uniffi.core`).
  - **Bảo vệ Ràng buộc `firestore.rules` & LWW Sync:** Thêm `FirestoreSchemaConstraints` + `sanitizedForFirestore()` trong `DeltaSyncPayload.kt`, trích xuất `DeltaSyncConflictResolver.kt` (LWW giữ bản ghi mới hơn `local.updatedAt > remote.updatedAt` khớp `>=` của `core/src/db.rs`, tránh split-brain & tiết kiệm lượt ghi Spark Plan), và gia cố bounds/lifecycle trong `FirebaseSyncWorker.kt`, `FocusViewModel.kt`, `SpeechAndGoalAssistant.kt`, `FocusGlanceWidget.kt`.
  - **Unit Tests JVM (`mobile-android/app/src/test/`):** Mở rộng `DeltaSyncPayloadTest.kt`, `DeltaSyncConflictResolverTest.kt`, và `SpeechPronunciationMatchTest.kt` (JSON round-trip, tombstones, ràng buộc `firestore.rules`, LWW conflict/dedup, và các edge cases phát âm).
- **Đang chờ / Lưu ý tích hợp cho DeepSeek & người dùng:**
  - Trên máy Windows hiện tại không cài JDK/Android SDK nên chưa chạy `./gradlew testDebugUnitTest` tại chỗ; khi mở trên Firebase Studio (Linux) hoặc máy có JDK 17 + Android SDK, chạy `bash scripts/build-android.sh` rồi `cd mobile-android && ./gradlew testDebugUnitTest assembleDebug`.
  - `mobile-android/app/google-services.json` (git-ignored) đã được giữ nguyên vẹn cho project `focusenglish-thanhan-2026` (Spark Plan). Chỉ cần bật **Email/Password** trong Firebase Console -> Authentication -> Sign-in method để sử dụng Sync.
