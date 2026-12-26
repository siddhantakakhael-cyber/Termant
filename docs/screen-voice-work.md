> Historical design note: the Vosk-based English and continuous modes described below were removed. The Hindi screen-only path remains experimental. See [Android documentation](android.md#screen-only-voice-control-experimental) for current behavior.

# Screen-only Hindi voice: implementation status

Screen-only voice now offers an experimental Hindi option alongside the
existing Indian-English Vosk option. Hindi uses the pinned model, local
sherpa-onnx CTC and a frame-based endpoint; the normal chat microphone remains
separate. CI run `51717772633` loaded the size- and SHA-256-verified real
Hindi model on an x86-64 host and transcribed one 5.7-second public recorded
Hindi sample. CI run `51722211694` also exercised the same real model and
recorded sample through the app's Android decoder on an x86-64 emulator. These
are smoke tests, not measures of command accuracy. Microphone capture, ARM
phone inference and physical-phone behavior remain unverified; fake-audio and
emulator tests do not establish real-world accuracy.

## Hindi model files

The planned offline CTC model is the Hindi export from
[parismitaglobalsolutions/indicconformer-sherpa-onnx](https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx),
pinned to revision `9721eb71eea141fae0982cfcdb9dd2e3d4953c4a`. The upstream
[Hindi file metadata](https://huggingface.co/api/models/parismitaglobalsolutions/indicconformer-sherpa-onnx/tree/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/hi?recursive=true&expand=true)
identifies the LFS SHA-256 for `hi/model.int8.onnx` as
`915c71e04dd7e5378a4057fdebb252b3a587188e4e99db6d7ce0909ad5ad05fa`
and its size as 197,595,593 bytes. The shared `tokens.txt` is 67,605 bytes;
its SHA-256 is `ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2`,
as also recorded by an independent [mirror](https://huggingface.co/devikon/gesturepilot-asr-indicconformer-hi).
The source model is AI4Bharat's MIT-licensed IndicConformer (Copyright 2024
AI4Bhārat), converted by parismitaglobalsolutions. The source MIT notice is
included in `android/assets/notices/IndicConformer-MIT.txt`; sherpa-onnx is
Apache-2.0.

`IndicScreenModel` provides an explicit, HTTPS-only download, size and SHA-256
checks, private staging, cancellation checks and refusal to overwrite an
existing model directory. Its host test uses small synthetic bytes, not the real
model or network. `ScreenVoiceEndpoint` provides
20 ms RMS frames, 200 ms pre-roll and a 380 ms quiet endpoint. It discards long
utterances rather than splitting them into potentially executable commands.
The screen marker is captured at the first voiced onset candidate; a screen
change during the utterance, decode or execution rejects the stale command.
This is a fail-closed best effort based on observed accessibility events and
screen snapshots, not a guarantee against every transition. Its fixed
threshold, microphone behavior and recognition accuracy have not been
validated on phones.

The download has a progress notification and a cancel action when the user
reopens Screen agent. Cancellation can take up to the network timeout; partial
staging files are removed without replacing existing model directories.
Remaining work includes an Android speech fallback that satisfies the no-beep
requirement and real-phone Hindi/English task, latency and background checks. A system recognizer may play its own cue; silence cannot be
assumed.
