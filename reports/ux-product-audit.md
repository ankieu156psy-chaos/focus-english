# UX and product audit

## Scope and assumptions

The supplied inventory was used as the scope map. The checked-out project is the FocusEnglish Rust/Android/Firebase monorepo, not the six-file dsh-profile ontology. I treated the authoritative workspace as the FocusEnglish repository and treated antigravity-related broadly; repository inventory reports zero literal antigravity matches, so there is no Antigravity UX surface to assess. This audit is analysis only; no production files were modified.

## Findings (ranked)

### P0 — Focus timer is not lifecycle-safe (Android)
FocusViewModel (mobile-android/app/src/main/java/com/thanhan/focusenglish/ui/FocusViewModel.kt:184-258) stores timer state only in memory and updates it from a coroutine loop. Process death, rotation with ViewModel recreation, app background/Doze, or force-stop loses the active task and elapsed time without a recovery prompt. focusStartTs is also reset when stopping, and there is no persisted timer intent/deadline. This undermines the core anti-procrastination promise.
**Change:** persist a small timer record (task ID, start epoch, planned duration, accumulated/pause time, running state) in DataStore/SQLite; on init reconcile current epoch and show resume/recover session state. Use a monotonic elapsed source while foreground, and persist on pause/background. Add tests for process restart, pause/resume, and clock jumps.

### P0 — Speech permission/device failures have an unrecoverable UX path
EnglishSpeechScreen (mobile-android/app/src/main/java/com/thanhan/focusenglish/ui/screens/EnglishSpeechScreen.kt:60-80) launches permission and calls the callback only when granted; denial including dont ask again produces no user-facing explanation or Settings action. SpeechAndGoalAssistant (mobile-android/app/src/main/java/com/thanhan/focusenglish/ai/SpeechAndGoalAssistant.kt:63-85) returns localized errors, but the screen has no visible error field for recognizer failures. The microphone button remains enabled while listening and can start repeated recognizers.
**Change:** expose speechError and permission state in FocusUiState; show rationale, retry, and Open Settings after permanent denial; disable/label the mic as Stop while listening; ensure stopListening/release on lifecycle. Add UI/state tests.

### P1 — Accessibility is incomplete for icon controls and navigation
Multiple icon-only controls use contentDescription = null: bottom navigation icons in MainActivity.kt:61-78, speech controls in EnglishSpeechScreen.kt:202-221, task timer icons in FocusTasksScreen.kt:230-245, and Add icon at EnglishSpeechScreen.kt:101-105. Text labels often exist beside icons, but TalkBack semantics are still ambiguous and icon-only Stop has no text. Small review buttons and dense rows may fail touch-target guidance.
**Change:** provide meaningful descriptions (or merge icon+label semantics), add a visible Dừng label for stop, enforce minimumInteractiveComponentSize, and run TalkBack/Compose semantics checks. Add content descriptions as string resources rather than hard-coded text.

### P1 — Timer controls permit destructive actions without confirmation or undo
FocusTasksScreen.kt:238-245 lets Xong immediately complete a task and stopAndLogSession(false) logs an incomplete session. There is no undo and no indication of how much time will be logged before stopping. Accidental taps can corrupt progress.
**Change:** confirmation dialog for Stop/Complete when elapsed > 0, or Snackbar with Undo that restores active timer/task; show log N min in the confirmation. Keep one-tap completion only when timer is at zero.

### P1 — Goal chunking lacks preview/edit and has unclear fallback provenance
The goal form (FocusTasksScreen.kt:87-111) clears input immediately after invoking onBreakdownGoal; generated chunks are saved directly by FocusViewModel.kt:118-136. AI failures fall back to deterministic steps but only set a transient banner. Users cannot review, reorder, edit durations, or cancel a bad AI result, and the form can lose the original goal if saving fails.
**Change:** return a draft list, show an editable preview with per-step duration validation and Save all; preserve goal text on failure; clearly label AI vs Offline fallback and allow retry. Add tests for malformed/empty Gemini output and save failure.

### P1 — API key handling is risky and confusing
SyncAccountScreen.kt:159-181 collects a Gemini key in a password field and saves it, but provides no key source/link, validation, clear/delete action, or explicit warning about device storage and billing/quota. A masked field can still be exposed by screenshots/accessibility services.
**Change:** add optional / stored locally disclosure, link to Google AI Studio, key format sanity check, clear button, and confirmation before replacing. Prefer Android Keystore-backed encryption where feasible; never include the key in logs or crash reports.

### P2 — Empty/error states do not teach the next best action
The task empty state (FocusTasksScreen.kt:149-162) is helpful, but vocab empty state (EnglishSpeechScreen.kt:110-121) only says add a word; TTS-not-ready buttons are silently disabled (EnglishSpeechScreen.kt:202-211), and Firebase unavailable/configuration text (SyncAccountScreen.kt:72-76) does not explain recovery. Core refresh errors are collapsed to one banner (FocusViewModel.kt:101-115), potentially disappearing during navigation.
**Change:** provide actionable states: install/enable speech service, TTS setup/retry, Firebase setup checklist, and persistent last-sync/error details. Add retry callbacks and preserve errors until dismissed.

### P2 — Localization and language learning feedback are inconsistent
Most UI is Vietnamese, while app/product labels (Focus Timer, Micro-learning, SpeechRecognizer, SM-2) remain English. The pronunciation score in SpeechAndGoalAssistant.kt:252-273 is token overlap, not phonetic accuracy; users may interpret the percentage as pronunciation quality. There is no explanation of the score limitation or targeted feedback.
**Change:** localize all user-facing strings through resources and call the metric word match unless a phonetic model is added. Show missing/extra words and practice tips; document the heuristic in help text.

### P2 — Desktop responsiveness and keyboard flow need polish
The egui desktop UI uses horizontal rows for labels, inputs, and controls (desktop-win/src/main.rs:330-487) and fixed-height scroll regions (:495+). Narrow windows will truncate labels/buttons; there is no keyboard shortcut/focus order or accessible labels for icon-only dismiss (:191).
**Change:** use responsive columns/wrapping at narrow widths, avoid fixed 210px task viewport where possible, add Enter-to-submit and Esc-to-dismiss, and expose tooltips/keyboard accelerators. Test at 320px and high-DPI scaling.

## Recommended implementation order
1. Persist/recover Android timer state and add lifecycle tests (P0).
2. Make microphone permission/error/listening states explicit and lifecycle-safe (P0).
3. Accessibility semantics and safe timer action confirmation (P1).
4. Editable chunk preview, robust AI fallback, and API-key disclosure/storage (P1).
5. Actionable empty/error states, localization, and pronunciation feedback explanation (P2).
6. Desktop responsive/keyboard pass (P2).

## Verification gaps
The inventory reports Rust checks blocked on missing MSVC link.exe; Android build/test requires a host with JDK/Android SDK/Firebase artifacts. UX changes should be verified with ./gradlew test, Compose screenshot/semantics tests, TalkBack/manual permission denial, process-death timer recovery, and narrow-window desktop smoke tests on equipped hosts.