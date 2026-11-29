# Defect and reliability audit

Scope: the actual FocusEnglish Rust/Android/Firebase monorepo in this worktree, not the supplied six-file dsh profile ontology. The inventory confirms no literal antigravity references; AGY/Gemini references are process/AI integration only. Findings are source-based and reproducible by inspection. No production files were modified.

## High-impact findings

### 1. Gemini API key is stored as plaintext DataStore preference (high security impact)
- Evidence: mobile-android/app/src/main/java/com/thanhan/focusenglish/data/SyncPreferences.kt:16-25,54-59 defines GEMINI_API_KEY in ordinary Preferences DataStore and writes the trimmed secret directly.
- Risk: Android backup/device extraction or a compromised local process can recover the long-lived API key. DataStore provides persistence, not encryption.
- Recommended fix: move the key to Android Keystore-backed encrypted storage (or avoid client-held keys and proxy AI calls through an authenticated backend); redact it from logs/UI and provide rotation/clear semantics. Add a test that persistence does not use the unencrypted preference file.

### 2. Sync cursor can advance past records that were not successfully applied (high data-integrity impact)
- Evidence: mobile-android/app/src/main/java/com/thanhan/focusenglish/sync/FirebaseSyncWorker.kt:81-87 sets lastSyncTs to the max of remote and pushed payloads. Remote conversion at lines 161-201 uses mapNotNull; malformed/unsupported documents are silently dropped.
- Reproduction: place a Firestore document with newer updated_at but a missing required field (for example task step_title). Pull omits it, yet another valid document at the same/newer timestamp advances the cursor. After the malformed record is fixed, whereGreaterThan(updated_at,lastSyncTs) never fetches it.
- Recommended fix: track maximum timestamp of all documents returned (including rejected docs), or fail/retry when conversion rejects a document; persist cursor only after every fetched record is applied and pushed. Surface rejected document IDs in sync status.

### 3. LWW tie handling can discard a local edit nondeterministically (medium/high data-integrity impact)
- Evidence: mobile-android/app/src/main/java/com/thanhan/focusenglish/sync/DeltaSyncConflictResolver.kt:12-17,71-74 excludes local records when timestamps are equal; core/src/db.rs:198-208,227-235,252-259 accepts remote records on updated_at >= existing.updated_at.
- Risk: two devices writing within the same second can produce equal timestamps. Whichever remote payload is read last wins, even if the local value was newer in real time.
- Recommended fix: use a monotonic logical revision/device tie-breaker (or strictly advance timestamps on every mutation across all write paths), and define deterministic tie ordering in Rust and Kotlin. Add a two-device equal-timestamp conflict test.

### 4. SQLite schema has no migration/versioning path (medium reliability impact)
- Evidence: core/src/db.rs:9-48 only runs CREATE TABLE/INDEX IF NOT EXISTS; no PRAGMA user_version, migration table, or ALTER handling exists.
- Risk: future column/constraint/index changes leave existing installations on the old schema; queries then fail at runtime or silently miss new behavior.
- Recommended fix: add numbered transactional migrations keyed by PRAGMA user_version, test upgrading fixtures from each prior schema, and fail with actionable errors if migration cannot complete.

## Medium-impact findings

### 5. Desktop blocker defaults block all major browsers, including legitimate learning sessions
- Evidence: desktop-win/src/blocker.rs:170-180 defaults to chrome/edge/firefox/brave/opera plus games; find_distraction at lines 183-193 performs case-insensitive substring matching against the entire title.
- Risk: opening an English lesson in Chrome immediately minimizes it; any title containing a keyword can false-positive.
- Recommended fix: default to an opt-in distraction list (social/video/game domains/apps), expose per-app enablement, and match executable/process identity where available rather than title substring. Add legitimate-browser and substring-collision tests.

### 6. Android sync worker silently treats missing Firebase/native setup as success
- Evidence: mobile-android/app/src/main/java/com/thanhan/focusenglish/sync/FirebaseSyncWorker.kt:47-50 returns Result.success() when no Firebase app is initialized; CoreRepository.kt:77-84 reports missing libcore.so only after work starts.
- Risk: users see no retry or actionable failure, while local changes remain unsynced indefinitely on misconfigured builds.
- Recommended fix: distinguish optional signed-out mode from configuration failure; persist visible status and return failure for missing required artifacts in production builds. Add startup diagnostics and tests.

## Verification constraints

The inventory reports Rust checks were attempted but could not link on this Windows host because MSVC link.exe is unavailable. Android Gradle/JVM verification requires an equipped Android/Firebase environment. These are environment limitations, not proof the findings are fixed.

## Prioritization

1. Encrypt/remove Gemini key storage and make sync cursor advancement lossless.
2. Define deterministic conflict resolution and add equal-timestamp tests.
3. Add SQLite migrations before schema evolution.
4. Rework blocker defaults/matching to prevent harmful false positives.
5. Improve configuration failure visibility in Android worker.
