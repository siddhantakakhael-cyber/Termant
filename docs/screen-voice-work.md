# Screen-only Hindi voice: implementation status

The active screen-only recognizer is still Vosk Indian-English. The Hindi
components below are groundwork, **not wired into a user-facing download,
microphone, recognizer, or fallback yet**. Do not advertise Hindi recognition
or remove the existing voice model on their account.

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
AI4Bharat's source model and the export have their own licenses; review and
include the applicable attribution and notices when enabling the download.

`IndicScreenModel` provides HTTPS-only downloads, size and SHA-256 checks,
private staging, cancellation checks and refusal to overwrite an existing
model directory. It does not run automatically. Its host test uses small
synthetic bytes, not the real model or network. `ScreenVoiceEndpoint` provides
20 ms RMS frames, 200 ms pre-roll and a 380 ms quiet endpoint. It discards long
utterances rather than splitting them into potentially executable commands.
Its fixed threshold, microphone behavior and recognition accuracy have not
been validated on phones.

Remaining integration includes explicit download consent/progress and failure
UI, actual sherpa-onnx CTC recognition, microphone ownership and cancellation,
Android speech fallback consistent with the user's no-beep requirement,
model license notices, and real Hindi/English task, latency and background
checks. A system recognizer may play its own cue; silence cannot be assumed.
