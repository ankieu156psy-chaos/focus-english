# Core fixes handoff

## Changes
- `mobile-android/app/src/main/java/com/thanhan/focusenglish/sync/FirebaseSyncWorker.kt`: missing Firebase initialization now records an explicit Vietnamese error and returns `Result.failure()` instead of silently reporting success. Malformed remote vocab/task/session documents now throw with document IDs rather than being dropped via `mapNotNull`; this prevents the sync cursor from advancing past unapplied records.
- `desktop-win/src/blocker.rs`: removed browsers from default distraction keywords to avoid blocking legitimate English lessons. Defaults now target Steam/Epic Games/Minecraft/YouTube/TikTok; users can still opt in browsers with `add_distraction`. Updated unit expectation from Firefox to Steam.

## Verification
- `cargo test -p core && cargo test -p desktop-win` attempted; blocked because Windows MSVC linker `link.exe` is unavailable (`error: linker \`link.exe\` not found`).
- Android tests/build not run in this environment.

## Remaining risks
- Gemini key remains in plaintext DataStore; secure storage/backend proxy still needed.
- Sync equal-timestamp conflict ordering and schema migrations remain unresolved.
