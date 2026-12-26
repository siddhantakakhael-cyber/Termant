> Historical design note: the Vosk-based English and continuous modes described below were removed. The Hindi screen-only path remains experimental. See [Android documentation](android.md#screen-only-voice-control-experimental) for current behavior.

# Experimental screen-only voice

Screen voice is separate from chat. Open the three-dot menu → Screen agent,
review the disclosure, enable Screen control and overlay permission, download
the Indian-English Vosk model, and allow the microphone. Return to Screen agent
after granting each permission. When enabled, leave Termant; the screen-only
microphone pauses whenever Termant is visible. Tap the floating status control
or the notification's stop action to stop. Chat dictation remains Google speech.

This first implementation uses Vosk offline only, with the existing Indian-English
model. Hindi/Hinglish accuracy is not established. It does not use Gemini, OkHttp,
or send any screen text to a network service. Direct commands include scroll up,
scroll down, back, home, stop, click followed by a label, and type followed by
text. Tap and text wait for a final result. It never sends messages automatically;
recognised sensitive actions and secret screens are blocked, but no blocklist can
identify every dangerous control. Avoid sensitive apps and watch each action.

Partial navigation requires two identical recognitions at least 250 ms apart;
identical actions have an 800 ms cooldown. The only fuzzy matching is a unique
small-edit-distance match of an explicitly requested safe label. Commands spoken
while another action is running are not queued for a later screen. Android may
restrict microphone use in the background, and latency, speech accuracy,
permissions and microphone continuity have not been verified on all devices.

`android/ci/screenvoice/check.sh` runs host-side Kotlin policy tests with JDK and
Kotlin 1.9.25. Those tests do not establish Android microphone, overlay,
accessibility, speech accuracy, or latency behaviour. The project uses its own
`android/build.sh`, not Gradle. It downloads the pinned Kotlin compiler and Vosk
runtime during builds. No API key is needed for this offline subset.
