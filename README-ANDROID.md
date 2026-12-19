# Vision Craft Studio - Android APK

The GitHub Actions workflow runs source validation and Kotlin compilation on pushes to `main`. It does not build or publish an APK on ordinary pushes.

To request an APK build:
1. Open the [GitHub Actions build](https://github.com/attaurrehman91370-bot/Personal-AI-Video/actions/workflows/build-apk.yml).
2. Select **Run workflow** and start a manual run on `main`.
3. Open the completed run.
4. Under **Artifacts**, download `Vision-Craft-Studio-APK` and extract the APK.

If stable signing secrets are configured, the workflow builds a signed release APK. Otherwise, it builds a temporary debug APK for testing. Do not distribute a debug APK as a production release.

Media import uses Android's media gallery and document picker. Project, SRT and video exports use Android Save As when the native bridge is available. Bundled image labels run on-device without downloading a model after installation. Browser microphone speech recognition may use the Android speech service and requires network access on devices whose recognition provider is online. The speech feature uses the device service and does not call a paid transcription API.

Network access is permitted for optional features and public/free services. Do not add paid APIs, subscriptions, credit-based endpoints, or mandatory billing credentials. Prefer built-in Android/browser capabilities, bundled open-source components, and genuinely free public endpoints. A free-tier service must not be treated as unlimited or guaranteed; provide a local/manual fallback when its quota or availability is uncertain. No paid API key is required by the current app.

AI portrait background removal is still unavailable because its model runtime and weights have not yet been integrated. Offline Whisper transcription now uses Sherpa-ONNX and the official multilingual Whisper Tiny int8 model. The app downloads the model archive (about 116 MB) on demand, extracts only the int8 encoder, decoder and tokenizer into app-private storage, and keeps the model for offline use. Allow about 240 MB of free internal storage during the first installation. Urdu, Hindi, Arabic and English language selections are supported by the multilingual model. Imported voiceover audio is decoded and transcribed locally; it is not uploaded. Transcription is limited to 15 minutes per file to control memory use. Whisper currently returns transcript text without word-level timings, so generated subtitle cue timings are estimates and should be adjusted with the waveform. The first download requires Wi-Fi or mobile data. The native export foreground service now owns the Media3 Transformer, composition, progress tracking and temporary output file. Destroying or recreating the Activity no longer cancels an active export. If Android kills the service/process or its Android 15 media-processing time budget expires, the current export is cancelled and must be restarted; partial exports are deleted. A completed export is kept temporarily so the Activity can recover the Save As step after recreation. A successful CI run confirms embedded JavaScript validation, Kotlin compilation and automated source/accessibility checks. It does not replace installation, model-download, offline transcription, TalkBack, online speech typing, media playback, audio-sync, storage-recovery or long-export testing on the target phone.
