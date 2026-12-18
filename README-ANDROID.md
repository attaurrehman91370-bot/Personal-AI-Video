# Vision Craft Studio - Android APK

The latest signed release APK is produced by the **Build Android APK** workflow on pushes to `main` and manual workflow runs.

1. Open the [GitHub Actions build](https://github.com/attaurrehman91370-bot/Personal-AI-Video/actions/workflows/build-apk.yml).
2. Open the newest successful run.
3. Under **Artifacts**, download `Vision-Craft-Studio-APK` and extract the APK.
4. Install the APK on Android. If Android blocks the install, allow installation from the browser or file manager used to open it.

Media import uses Android's document picker. Project, SRT and video exports use Android Save As when the native bridge is available. AI models may require an internet connection on first use. Recording and codec support depend on Android System WebView and the device.

A successful CI build confirms compilation and automated source checks. It does not replace installation, TalkBack, media playback, audio-sync, or long-export testing on the target phone.
