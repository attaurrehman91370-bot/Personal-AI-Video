# Vision Craft Studio Android

Package: `com.personal.aivideostudio`  
Current app version: **1.1.4** (versionCode 9)

## CI and build artifacts

The [Android Build and Quality Checks workflow](https://github.com/attaurrehman91370-bot/Personal-AI-Video/actions/workflows/android-build.yml) runs on pushes to `main` and pull requests targeting `main`. It validates embedded JavaScript with Node.js, runs Android Lint and JVM unit tests, assembles a debug APK, and builds a minified release AAB. It uploads the debug APK and release AAB as the `Vision-Craft-Studio-CI-Build` artifact. These are CI validation artifacts, not a final signed release APK.

The [Build Android APK workflow](https://github.com/attaurrehman91370-bot/Personal-AI-Video/actions/workflows/build-apk.yml) is manual-only. Run it when the source work is complete and a distributable APK is explicitly wanted. With valid signing secrets it creates a signed release APK; otherwise it creates a temporary debug APK for testing. Do not distribute a debug APK as a production release.

## Configure Android release signing secrets

1. Open the repository on GitHub.
2. Select **Settings**.
3. In the left sidebar, open **Secrets and variables** → **Actions**.
4. Select **New repository secret**.
5. Add these four secrets exactly:

| Secret name | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64 text of your release `.jks` or `.keystore` file |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias |
| `ANDROID_KEY_PASSWORD` | Private-key password |

Do not commit the keystore file or passwords to the repository. Keep an encrypted offline backup of the keystore and its passwords. Loss of the original signing key can prevent future updates from being accepted as updates to the same app.

To verify the secrets without building an APK, open the [Verify Android Release Signing workflow](https://github.com/attaurrehman91370-bot/Personal-AI-Video/actions/workflows/verify-signing.yml), select **Run workflow**, choose `main`, and run it. A successful result confirms that the configured keystore, alias and passwords can be used by `keytool`. The manual verification has succeeded for the current configured secrets.

## Production hardening included

- Android 10+ exported MP4/WebM videos are saved in `Movies/VisionCraftStudio` using MediaStore, including browser-rendered and native Media3 exports. Android 9 and earlier keep the Android Save As fallback.
- Saved videos can be shared through Android's system share sheet using content URIs. FileProvider is configured for private-file sharing without exposing file paths.
- Android 14+ gallery access supports selected-photo/video permission and provides a **Manage selected media** action.
- WebView local assets are served through WebViewAssetLoader. File access and file-URL cross-origin access are disabled; WebView debugging follows the app debuggable flag.
- JavaScript bridge payloads, request IDs, MIME types, filenames and save chunks are validated and bounded.
- Native export checks for approximately twice the estimated output size before starting, cleans up temporary files on failure/cancel, and reports memory/codec errors with a 720p H.264 Standard retry.
- The screen stays awake during native export and voiceover recording. Native preview uses Media3 audio focus and pauses on audio-focus loss/headphone disconnect.
- Android edge-to-edge insets, Android 12+ splash screen, adaptive launcher icons and monochrome icon resource are configured.
- Settings show the exact disk cache size and provide a temporary-cache clear action. This does not delete saved MediaStore videos or the IndexedDB recovery draft.
- An autosaved draft can be resumed or discarded from the dashboard. Original media files are not embedded in the draft; re-import them to relink after recovery.
- Release builds enable R8 minification and resource shrinking with keep rules for the JavaScript bridge, Media3 and ML Kit. App version metadata is centralized in root `gradle.properties`.

## Offline AI and free-service policy

Offline Whisper transcription uses Sherpa-ONNX and the multilingual Whisper Tiny int8 model. The model archive is about 116 MB and is downloaded on demand into app-private storage. The first download requires Wi-Fi or mobile data; transcription runs locally afterward. Urdu, Hindi, Arabic and English are supported. Imported voiceover audio is not uploaded. Transcription is limited to 15 minutes per file.

Bundled ML Kit image labeling runs on-device. AI portrait background removal remains unavailable because its model runtime and weights are not integrated. Browser microphone recognition may depend on the device speech service and network availability.

No paid API, subscription, credit-based service or mandatory billing credential is required. Free external services are not assumed to be unlimited or guaranteed.

## Verification boundaries

CI can validate source syntax, compile Kotlin, run local unit tests, run Android Lint, assemble a debug APK and build a minified release AAB. It does not prove real-device behavior.

Target-phone testing is still required for TalkBack, Android 14 partial gallery access, MediaStore save/share, low-storage handling, codec fallback, phone-call/audio-focus interruptions, export cancellation, long exports, cache clearing and draft recovery. Preserve existing TalkBack labels and keyboard activation during all further UI changes.

The editor autosaves project structure in IndexedDB. Original photos, videos, audio and sound-effect files are not embedded in the project file. Keep those originals and re-import them after restoring a draft.
