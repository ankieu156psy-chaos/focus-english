# FocusEnglish final engineering report

## Scope and antigravity assessment

The authoritative project is the FocusEnglish multi-platform Rust/Android/Firebase monorepo, not the supplied six-file dsh-profile ontology. Repository inventory covered the Rust workspace, Windows desktop app, Android app, Firebase configuration/rules/indexes, build scripts, process documentation, and tests. A case-insensitive repository-wide search found zero occurrences of the literal antigravity. There is therefore no Antigravity dependency, configuration, endpoint, feature, or runtime surface to fix. The nearest related references are AGY/Gemini/Firebase coordination documentation and Android speech/goal AI; they are not Antigravity integrations.

## Implemented changes

The following production changes were completed by the implementation workers:

- mobile-android/app/src/main/java/com/thanhan/focusenglish/sync/FirebaseSyncWorker.kt: Missing Firebase configuration is reported as an explicit sync error and returns failure rather than silently succeeding. Malformed remote vocabulary, task, or session documents now fail with the document identity in the error instead of being silently dropped by mapNotNull, preventing advancement of the sync cursor beyond unapplied records.

- desktop-win/src/blocker.rs: Default distraction matching was narrowed to Steam, Epic Games, Minecraft, YouTube, and TikTok, removing general-purpose browsers so legitimate browser-based lessons are not minimized. Blocker expectations/tests were updated for safer defaults.

- mobile-android/app/src/main/java/com/thanhan/focusenglish/ui/screens/EnglishSpeechScreen.kt: Microphone permission denial now has visible Vietnamese recovery guidance and an Mở Cài đặt action, with dismiss behavior. The add-vocabulary icon has a TalkBack content description.

- firestore.rules: Added `hasMonotonicUpdatedAt()` to vocabulary, task, and session updates so stale clients cannot overwrite newer records; equal timestamps remain allowed for compatibility with existing LWW behavior.

Supporting handoffs include reports/repository-inventory.md, reports/core-fixes.md, reports/ux-product-audit.md, reports/ux-antigravity-fixes.md, and reports/verification.md.

## Verification evidence

### Firebase/Studio follow-up (2026-11-29)

- Target Firebase project: `focusenglish-thanhan-2026` from `.firebaserc`.
- Firebase CLI is unavailable on this Windows host (`firebase` command not recognized); no Firestore emulator test could run.
- Android Gradle test attempt: `.\gradlew.bat :app:testDebugUnitTest --no-daemon` — blocked with `ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH.`
- `adb` is unavailable and `mobile-android/app/google-services.json` is absent (expected generated/ignored artifact).
- `cargo fmt --all -- --check`: passed. Rust check/test attempts remain blocked by missing MSVC `link.exe`.

- cargo fmt --all -- --check passed.
- Rust test/check attempts (core, desktop, and workspace) were blocked by the Windows environment: MSVC linker link.exe is unavailable; GNU-target fallback was also unavailable. This is an environment/toolchain blocker, not a source test failure.
- Android compilation/test attempt (./gradlew.bat :app:compileDebugKotlin --no-daemon) was blocked because JAVA_HOME is unset and no java executable is available.
- Recursive case-insensitive antigravity search completed with no matches.

## Remaining risks and follow-up

1. Gemini API keys remain in ordinary Android Preferences DataStore (mobile-android/app/src/main/java/com/thanhan/focusenglish/data/SyncPreferences.kt); migrate to Keystore-backed encrypted storage or a backend proxy, with rotation/clear semantics.
2. Equal-timestamp last-write-wins behavior can discard a local edit across devices. Introduce a monotonic logical revision or deterministic device tie-breaker shared by Kotlin and Rust, with a two-device conflict test.
3. SQLite initialization has no schema version/migration path (core/src/db.rs). Add transactional numbered migrations and upgrade fixtures before schema evolution.
4. Android focus-timer state remains vulnerable to process death/backgrounding unless persisted and recovered; microphone recognition lifecycle/error handling needs further testing.
5. Android and Rust automated suites still need to run on an equipped CI/Firebase Studio or Windows host with JDK, Android SDK, and MSVC/GNU linker installed.
6. The blocker still uses window-title substring matching; process identity/domain-aware matching would reduce false positives further.

## Acceptance status

- Repository and Antigravity scope inspected: complete; Antigravity absence is explicitly documented.
- High-impact fixes implemented: complete; sync failure visibility/cursor safety, safer blocker defaults, and microphone recovery/accessibility were addressed.
- Checks run: formatting and repository search passed; platform test/build blockers are recorded above.
- Merged report: this file consolidates inventory, audit, implementation, and verification evidence; changed paths and residual risks are explicit.
