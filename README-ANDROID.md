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

AI portrait background removal and local Whisper transcription are not included in this build because their model runtimes and weights have not yet been integrated. The native export foreground service currently provides the progress notification, while the Activity owns the Media3 Transformer. If Android destroys the Activity or process during export, the export is cancelled; uninterrupted background continuation is not yet guaranteed. A successful CI run confirms embedded JavaScript validation, Kotlin compilation and automated source/accessibility checks. It does not replace installation, TalkBack, online speech typing, media playback, audio-sync, storage-recovery or long-export testing on the target phone.
