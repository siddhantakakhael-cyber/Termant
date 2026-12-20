# Vosk (offline speech recognition)

Termant's offline ear. When **Settings → Offline speech (Vosk)** has
downloaded its English (India) model, the wake word and the dictation hear through
Vosk on the phone instead of the phone's own speech service.

Nothing of Vosk is kept in this folder: the build fetches what it needs
from Maven Central with `tools/fetch_vosk.py` —

- `com.alphacephei:vosk-android:0.3.75` — the recognizer's classes and
  `libvosk.so` (versions are the ones the official demo,
  [alphacep/vosk-android-demo](https://github.com/alphacep/vosk-android-demo),
  builds with);
- `net.java.dev.jna:jna:5.18.1` — the bridge the recognizer calls its
  native library through.

Both are Apache License 2.0 by Alpha Cephei Inc. and the JNA authors; the
English model (`vosk-model-small-en-in-0.4`, downloaded by the app at runtime
from https://alphacephei.com/vosk/models/) is Apache License 2.0 as well.
The sources of the Java side live in
[alphacep/vosk-api](https://github.com/alphacep/vosk-api)
(`android/lib/src/main/java`).
