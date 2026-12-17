# Jarvis wake detection

Hands-free activation for the default Jarvis phrase uses Vosk on the device. The detector reads mono PCM at 16 kHz without starting Android's speech recognition service for every listening window. It releases the microphone before command transcription begins and stops while Jarvis is speaking. Android still displays its microphone privacy indicator.

The bundled English model supports the Jarvis greeting and optional isolated name. It maps recognized English greetings to the configured Jarvis greeting. Accuracy with Brazilian pronunciation depends on the speaker and surroundings. Say the wake phrase, pause briefly, then speak the command. Custom phrases and local detector failures use the existing Android recognizer and display a fallback notice. Its network and sound behavior depend on the installed recognition service. The command transcriber remains independently configured.

The model is unpacked once into the app's private, non-backed-up storage. Its archive is checked against SHA-256 `30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498`. The model is distributed under Apache 2.0 according to the [Vosk model catalog](https://alphacephei.com/vosk/models). The original archive is available from [Vosk](https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip). The Vosk Android library is distributed under Apache 2.0.

In Settings → Jarvis, use the voice recognition test to check activation. The earcons setting controls the app's own tones and defaults to off for new settings. Existing saved preferences are preserved. Enable hands-free mode from the app while it is visible so Android can start the microphone foreground service. Battery use and microphone access remain subject to Android and manufacturer restrictions.
