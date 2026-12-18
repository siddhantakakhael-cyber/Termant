# Voice control (v0.41)

The Kotlin feature sources live in `android/src/com/termant/app/`:

- `VoiceService.kt`: foreground Vosk/AudioRecord service, pause/resume bubble, and one-time Hindi model download.
- `ScreenReader.kt`: explicitly enabled AccessibilityService with a compact interactive-element cache.
- `AiClient.kt`: pooled OkHttp Gemini Flash router.
- `CommandDispatcher.kt`: exact offline commands first, then completed clauses through the LLM.

## Build

`android/build.sh` still builds the existing Java/native application with Android SDK tools, and now invokes the small Gradle project at `android/voice-build/` to compile Kotlin and resolve/package OkHttp and the Vosk Android AAR. The complete APK also contains the repo's existing Termux/Mirage native libraries.

Requirements: JDK 17, Android SDK/build-tools/platform/NDK as documented at the top of `android/build.sh`, and Gradle 8+. In GitHub Actions, `.github/workflows/android.yml` installs Gradle for this step. Run `android/build.sh` from an environment with `ANDROID_HOME` or `ANDROID_SDK_ROOT` set.

Dependencies are pinned in `android/voice-build/build.gradle.kts`:

```kotlin
com.alphacephei:vosk-android:0.3.47
com.squareup.okhttp3:okhttp:4.12.0
```

`org.json` comes from Android. The Vosk AAR's classes and native ABI libraries are extracted into the existing D8/APK packaging flow.

## Hindi model: first-run download, then offline

On first voice-control start, the foreground service downloads the official small Hindi Vosk model from `https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip`, validates ZIP paths and size limits, and stores the extracted model in the app's private files directory. Subsequent transcription runs locally without network access. The model is not committed or bundled in the APK. First use therefore needs an internet connection and enough free storage; the Settings disclosure tells the user about the one-time download.

To change the language/model, update `MODEL_DIR` and `MODEL_URL` together in `VoiceService.kt` to a compatible Vosk model.

## Key and data flow

The router first reads the same Gemini key the app's agent uses from Ubuntu's `~/.config/termant/keys.env`; application metadata/resource fallback is available for local testing. Do not commit a real key. Gemini receives only the completed spoken clause and the compact numbered list of visible clickable/editable UI controls—never screenshots or full accessibility XML.

## User setup

1. From Settings, start voice control. Android asks for microphone permission and the overlay permission if needed.
2. Enable **Termant voice screen control** in Accessibility settings. Screen reading/action remains separately opt-in from the existing screen-control service.
3. Tap the floating bubble to pause/resume. Grey = paused, blue = listening, green = action executed. The capsule shows two eyes and the latest Vosk partial while voice control listens.
4. `scroll up/down`, `back`, `home`, and `stop` use the offline fast path. Completed non-basic clauses are sent to Gemini Flash for routing. The microphone listener stays active between clauses unless paused.

No TTS or voice reply is used by voice control. Typing into password fields is refused. The Accessibility disclosure and opt-in must remain visible to users.
