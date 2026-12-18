# Voice control (v0.42)

The optional screen voice-control feature uses the camera-cutout capsule as its only visual control—there is no separate floating dot/card.

- `VoiceService.kt`: foreground Vosk/AudioRecord service and one-time Hindi model download. Tap the capsule to pause/resume; the paired eyes and latest Vosk partial appear in the capsule.
- `ScreenReader.kt`: explicitly enabled AccessibilityService with a compact cache of interactive UI controls.
- `AiClient.kt`: pooled OkHttp Gemini Flash router.
- `CommandDispatcher.kt`: exact offline commands first, then completed clauses through the LLM.

## Setup and operation

1. Open Settings → **Termant voice control**. Grant microphone permission if asked.
2. Android opens Accessibility settings. Turn on **Termant voice screen control**, then return to Termant; the Vosk service starts automatically. If you return without enabling it, repeat the Settings action after enabling it.
3. The camera capsule is the pause/resume control. Blue eyes = listening; grey eyes = paused; green eyes = action executed. The second line shows live Vosk partials. There is no TTS or recognition beep.
4. `scroll up/down`, `back`, `home`, and `stop` use the offline fast path. Other complete clauses are routed to Gemini Flash. The recognizer stays open between clauses unless paused.

## Hindi model: first-run download, then offline

On first voice-control start, the foreground service downloads the official small Hindi Vosk model from `https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip`, validates ZIP paths and size limits, and stores the extracted model in the app's private files directory. Subsequent transcription runs locally without network access. The model is not committed or bundled in the APK. First use therefore needs an internet connection and enough free storage.

To change the language/model, update `MODEL_DIR` and `MODEL_URL` together in `VoiceService.kt` to a compatible Vosk model.

## Build

`android/build.sh` builds the existing Java/native application with Android SDK tools and invokes `android/voice-build/` to compile Kotlin and resolve/package OkHttp and the Vosk Android AAR. The complete APK also contains the repository's Termux/Mirage native libraries. Requirements: JDK 17, Android SDK/build-tools/platform/NDK and Gradle 8+. The GitHub Actions workflow installs Gradle for this step.

Dependencies are pinned in `android/voice-build/build.gradle.kts`: Vosk Android 0.3.47 and OkHttp 4.12.0. The same Gemini key used by the agent is read from Ubuntu's `~/.config/termant/keys.env`; do not commit a real key.

## Privacy and safety

Gemini receives only the completed spoken clause and the compact numbered list of visible clickable/editable controls—never screenshots or full accessibility XML. Speech recognition remains local. The Accessibility service is separately opt-in; password fields cannot be typed into. Keep Android's disclosure and opt-in flow visible to users.
