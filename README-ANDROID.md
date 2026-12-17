# Personal AI Video Studio - Android APK
Open the Actions tab, select **Build Android APK**, press **Run workflow**, and wait for a successful run. Download the **Personal-AI-Video-Studio-debug-APK** artifact, extract it, and install app-debug.apk.
Pushes to main also trigger a build.
Media import uses Android's document picker. Project, SRT and video Blob downloads use Android's Save As picker. Internet is required for first-use AI model downloads. Recording and codec support depend on Android System WebView. This is a debug APK; device and TalkBack testing is still required.