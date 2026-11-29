# Repository inventory

## Scope and workspace reconciliation

Authoritative workspace is D:\anti-procrastination-english; this report was produced in its isolated worktree. The supplied ontology (a six-file YAML/JSON dsh-profile-desktop repository with @xiangyixie dependencies) does not match the checked-out project: the actual repository is a multi-platform Rust/Android/Firebase monorepo named FocusEnglish. It contains 50+ tracked source/config files plus generated build artifacts under target/.

## Actual structure and entry points

- Rust workspace root: Cargo.toml (members core, desktop-win, resolver 2).
- Core library: core/src/lib.rs, with SQLite persistence in core/src/db.rs, spaced repetition in core/src/srs.rs, and JSON delta sync in core/src/sync.rs. Core exposes UniFFI-compatible records/errors and CoreEngine APIs; crate types are rlib/cdylib/staticlib (core/Cargo.toml).
- Windows desktop executable: desktop-win/src/main.rs (eframe/egui UI), foreground distraction blocker in desktop-win/src/blocker.rs; Windows API dependencies are target-gated in desktop-win/Cargo.toml.
- Android app: mobile-android/settings.gradle.kts includes :app; manifest entry point is .MainActivity, application class .FocusEnglishApp. Kotlin UI/data/sync/AI files live under mobile-android/app/src/main/java/com/thanhan/focusenglish/; JVM tests are under mobile-android/app/src/test.
- Firebase configuration: firebase.json, .firebaserc (project focusenglish-thanhan-2026), strict Firestore rules in firestore.rules, and indexes in firestore.indexes.json.
- Android/native build orchestration: scripts/build-android.sh; environment/tooling declaration in .idx/dev.nix; Gradle wrapper under mobile-android/gradle/wrapper.

## Antigravity-related inventory

A repository-wide case-insensitive search for the literal antigravity returned zero matches. There is no Antigravity dependency, package, configuration key, integration endpoint, or runtime behavior by that name. Per the requested broad definition, antigravity scope is therefore explicitly empty.

Closest related agent/AI integration references are process documentation rather than Antigravity code: GEMINI.md and .idx/airules.md mention AGY / Gemini / Firebase Studio; SYNC_PROTOCOL.md documents AGY (Android Studio/Jetpack Compose/Firebase) ↔ DeepSeek coordination. These files enforce immutable CoreEngine/data contracts and Firebase Spark-plan-only constraints. Android includes ai/SpeechAndGoalAssistant.kt (speech/goal assistance), but no Antigravity branding or API.

## Dependencies and behavior risks

- Rust dependencies include rusqlite (bundled), serde/serde_json, chrono, thiserror, UniFFI 0.28; desktop adds eframe/egui and Windows APIs. Android uses Gradle/Kotlin/Compose/Firebase (exact versions in mobile-android/gradle/libs.versions.toml).
- Firestore rules are owner-scoped and validate schema, bounds, immutable IDs, and last-write-wins sync fields. SYNC_PROTOCOL.md is the contract; edits to signatures/payloads require coordination.
- Android native artifacts and google-services.json are expected to be generated/ignored; local Windows environment lacks JDK/Android SDK according to the protocol, so Android tests/build require Firebase Studio or an equipped host.
- Rust verification was attempted with cargo fmt --all -- --check; cargo check --workspace; cargo test --workspace. It could not complete because the active target is MSVC and link.exe is unavailable (error: linker `link.exe` not found). This is an environment/toolchain limitation, not a source diagnosis; protocol records prior GNU-target checks as passing.
- Build artifacts under target/ are present and should not be treated as source inventory.

## Recommended downstream work areas

1. Treat the actual Rust/Android/Firebase monorepo—not the supplied dsh-profile ontology—as authoritative.
2. Preserve SYNC_PROTOCOL.md contracts while reviewing high-impact UX/reliability issues in desktop blocker, Android sync lifecycle, and Firestore validation.
3. Run Android unit tests and assemble on Firebase Studio/Linux (JDK 17 + Android SDK) and rerun Rust checks with a GNU target or Visual Studio Build Tools.
4. Document the absence of Antigravity explicitly in the merged report; do not invent an integration.
