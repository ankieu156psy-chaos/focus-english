# UX and Antigravity implementation handoff

## Scope
Repository inventory and audits found no literal antigravity-related files, dependencies, configuration, or features. This change therefore targets the highest-impact feasible UX defect: microphone permission denial had no recovery path.

## Implemented
- Updated `mobile-android/app/src/main/java/com/thanhan/focusenglish/ui/screens/EnglishSpeechScreen.kt` to show a Vietnamese recovery dialog when RECORD_AUDIO permission is denied. The dialog explains why microphone access is needed, offers an “Mở Cài đặt” action deep-linking to the app settings page, and a dismiss option.
- Added TalkBack content description to the add-vocabulary icon.

## Verification
- Attempted `./gradlew.bat :app:compileDebugKotlin --no-daemon` from `mobile-android`; verification was blocked because JAVA_HOME is unset and no java executable is available.
- Kotlin changes are limited to Compose imports/state/dialog and should be checked in an Android-enabled CI or developer environment.

## Tradeoffs / remaining risks
- Android permission APIs do not expose a reliable “permanently denied” signal across all OS versions, so every denial opens the same settings guidance.
- No antigravity behavior exists in this repository; this is explicitly documented rather than inventing a feature.
