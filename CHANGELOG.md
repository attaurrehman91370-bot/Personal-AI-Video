# Changelog

## Phase 1: Codebase audit and cleanup

### CSS consolidation
- Merged the three embedded CSS blocks in `app/src/main/assets/index.html` into one stylesheet while preserving cascade order.
- Removed the obsolete Build 36 light-theme block (2,890 characters); retained the current dark editor design and reduced-motion rules.
- Reduced legacy `!important` declarations from 686 to 631. Remaining declarations require targeted selector review.

### JavaScript cleanup
- Disabled all six remote Hugging Face Transformers dynamic imports. No dynamic `import()` or Transformers CDN reference remains in the WebView asset.
- Added a single explicit runtime guard so AI actions report that their native offline replacement is pending, rather than attempting a network model download.
- Removed two `console.error` debug statements.
- Kept MediaRecorder code temporarily because it still provides video-export and voice-recording paths; remove or replace it only after the native export/recording implementations are integrated.
- Kept event listeners where usage was not proven duplicated. A blind bulk removal could break editor controls and TalkBack interaction.

### Android/Kotlin, Gradle and manifest audit
- Audited `MainActivity.kt`, `GalleryActivity.kt`, `app/build.gradle.kts`, root Gradle settings and `AndroidManifest.xml`.
- Confirmed the declared Media3, WebKit and Activity dependencies are referenced by the current native implementation.
- Confirmed the current manifest permissions support the existing microphone and media-gallery workflows. Permission and service changes for the new export pipeline remain part of later phases.
- Removed the obsolete JavaScript AI-download confirmation callback and its unused `AlertDialog` import from `MainActivity.kt`.
- No other native classes, imports or dependencies were deleted because the audit did not establish them as unused.

### Deferred by design
- Native Media3 export contract, foreground service, cancellation and progress reporting: Phase 2.
- Persistable media permissions, draft database/migrations and thumbnail lifecycle: Phase 3.
- Native offline AI, speech recognition, bundled fonts and audio pipeline: Phase 4.
- Release build and device/export validation: Phase 5.

## Phase 2
- Export routing audit: the native Media3 path is limited to unadorned clips with clean-cut transitions. Title/lower-third overlays, timed subtitles, non-cut transitions (fade, dissolve, wipe, zoom), chroma key, AI subject motion, numeric visual adjustments, and every non-original filter preset remain on the browser renderer so those treatments are not silently dropped. Native per-frame text and transition rendering is not implemented yet.

- Native export now falls back to the browser renderer whenever a non-original filter preset is selected, preventing a preset from being silently omitted by the native Media3 path.
: Native Media3 export engine (implementation in progress)

- Replaced the multi-argument JavaScript bridge with `startNativeExport(projectJson: String)`; cancellation remains available through `cancelNativeExport()`.
- Added a versioned JSON export payload containing output dimensions, frame rate, quality preset and timeline clips.
- Native export now parses clip URIs, image durations, video trim points and per-clip speed; output dimensions are forced to even pixel values.
- Added a resolution/frame-rate bitrate matrix with Standard, High and Maximum quality multipliers.
- Added a media-processing foreground service with an ongoing progress notification and wired Transformer progress, completion, failure and cancellation cleanup to it.
- Kept the existing single-export AtomicBoolean lock, H.264/AAC output, Save As flow and TalkBack status announcements.
- Added parallel Media3 audio-only sequences for voiceover, background music and independently timed sound-effect tracks, including start offsets, source trim, volume (up to 100% in the native path) and sample-level fade-in/fade-out automation.
- Corrected native timeline-duration calculation to account for per-video speed changes, so subsequent audio offsets and full-timeline audio durations use the transformed clip length rather than the source duration.
- Original video audio can be muted or reduced through its per-clip gain processor. When automatic ducking is enabled for a voiceover/music combination, the app keeps the existing renderer because native ducking automation is not yet integrated.
- The native fast path still falls back to the existing renderer when titles, subtitles, non-cut transitions or visual effects are active. Those visual features are not claimed as complete.
- No APK has been built. Device compilation and export verification remain pending.

- Native audio routing safeguard: projects with automatic voiceover ducking, audio gain above 100%, or background music set to run for the full export (duration 0, which requires looping) remain on the browser renderer. This avoids silently clipping gain or exporting a short non-looped music bed. Native Media3 audio mixing remains available when the requested mix fits its current capabilities.
- Fixed the audio-gain routing check: preserve requested voiceover, music and SFX gain values until native-path eligibility is evaluated. Tracks requesting more than 100% now correctly stay on the browser renderer instead of being clamped to 100% before the fallback check.
- Phase 2 verification remains source-level only. No Gradle build, device export test, or APK build has been run.

- Corrected native timeline-duration calculation to use each video clip's effective trimmed interval (`trimEndMs - trimStartMs`) before applying playback speed. This keeps delayed audio-track offsets and the calculated project duration aligned with the actual clipped video timeline.

- Fixed native export cancellation cleanup: explicitly cancels the Transformer on the main thread, removes progress callbacks, resets the export lock, stops the foreground service, deletes the incomplete temporary output, and notifies the WebView that export was cancelled. This is required because Media3 does not invoke `onCompleted` or `onError` for a cancelled export. Also clears any pending progress callback if export startup throws.

- Added temporary native MP4 cleanup for every terminal path: export failure, export startup exception, Save As success/cancellation/failure, explicit cancellation, and Activity destruction. After Save As, the cached source MP4 is deleted once copying finishes; failed or cancelled exports no longer leave stale partial files in the app cache.

- Added a native export session-generation guard. Cancellation and Activity destruction invalidate the active session; delayed Media3 completion/error callbacks from an older export are ignored so they cannot reset a newer export's lock, stop its foreground service, or delete its temporary output.

- Fixed native export duration conversion so fractional-second timeline clip lengths (for example, 2.35 seconds) are converted to milliseconds before rounding. This prevents image durations and fallback video trim ranges from being rounded to whole seconds.
- Fixed video trim-in conversion to round seconds after converting to milliseconds. Fractional trim-in points (for example, 1.35 seconds) are now preserved instead of being rounded to a whole second before conversion.

- Fixed native audio duration semantics: a zero voiceover or sound-effect duration now means the remaining source file after source trim-in, not the full video timeline. Native export reads source duration, clamps explicit durations to available source media, and clips each track to the remaining video timeline. Tracks with trim-in beyond the source or less than 200 ms of usable timeline now fail with a clear error instead of passing invalid clipping positions to Media3.
- Tightened native-export eligibility: any saved keyframes, generated AI cutout, or selected/pending replacement background now routes through the browser renderer. The native Media3 composition does not implement those image treatments, so they must never be silently omitted. Existing guards for titles, subtitles, transitions, chroma key, AI motion and numeric effects remain in place.
- Added a native-export fallback for animated photo motion. When the timeline contains images, any motion mode other than `static` (including the default Ken Burns mode) now uses the browser renderer. Native Media3 currently exports still images without Ken Burns/pan/zoom motion, so this prevents motion from being silently dropped. Video-only timelines remain eligible when other native conditions are met.

## Phase 2 - Native export media identity
- Preserved every Android picker URI registration instead of collapsing entries that share the same display name and size.
- Native media resolution now accepts a unique URI match only. If multiple distinct picker URIs are indistinguishable by the available File metadata, native export stops with the existing missing-media guidance rather than exporting the wrong asset.
- Verified the updated WebView and Kotlin source files through GitHub fetch after their commits. Android compilation and device export testing remain pending.

## Phase 3 - Recovery load sequencing
- Removed the fixed 700 ms autosave-recovery delay. Project recovery now waits for the asynchronous project JSON loader to finish and reports a failed load instead of scheduling an autosave against partially restored state.
- Verified the updated WebView source through GitHub fetch. IndexedDB behavior and recovery on Android still require runtime testing.

## Phase 3 - IndexedDB recovery resilience
- IndexedDB open failures no longer remain cached forever. A later autosave or recovery attempt can retry after transient storage errors.
- Added a database version-change close handler and a clear blocked-storage error for another editor window holding the database upgrade.
- Verified the updated WebView source through GitHub fetch. Multi-window and Android process-restart behavior still require runtime tests.

### Phase 3 - Serialized autosave writes
- Queued IndexedDB recovery writes so overlapping save requests cannot complete out of order and overwrite a newer recovery snapshot with older project data.
- Capture each project snapshot before queuing its write, preserving the order in which save requests are raised.
- Runtime lifecycle and storage behavior still require Android device testing.

### Phase 2 - Media3 gain automation contract
- Corrected the native audio gain provider's `isUnityUntil` result so it reports the actual unity-gain sample range for fade-in and fade-out tracks instead of declaring all faded streams non-unity.
- This is a source-level correction; Android compilation and rendered audio verification are still pending.

### Phase 4 - Offline AI availability messaging
- Corrected the editor's AI image-captioning, Whisper transcription, Auto Edit, and MODNet background-removal descriptions. The current build does not bundle their model weights, and the shared Transformers runtime is deliberately disabled.
- UI guidance now states that these model-dependent actions are unavailable until offline model integration is complete, instead of claiming that they download or run locally.
- Manual image descriptions, manual transcript editing, narration matching, color removal, and the existing audio editing/export paths remain separate available workflows.

### Phase 4 - Bundled offline image recognition
- Added the bundled Android ML Kit image-labeling dependency. Its base model is packaged with the app, so image labeling does not require a model download or network access after installation.
- Added an Android-to-WebView bridge that analyzes selected local image URIs on-device and returns up to eight labels ordered by confidence. The labeler is closed after each request.
- Replaced the unavailable browser caption-model path with native offline image labels. The UI explicitly distinguishes labels from full generated captions and retains manual editing.
- Updated Auto Edit to use a user-supplied transcript plus existing image descriptions/filenames for timeline matching. It no longer attempts unavailable Whisper or vision model calls.
- The dependency and source are committed and fetched back for verification. Android compilation, offline airplane-mode testing, image permission testing, and TalkBack verification remain pending.

### Phase 5 - GitHub Actions workflow syntax
- Removed a duplicate `if` key from the stable-signing preparation step. The duplicated condition made the workflow definition invalid or ambiguous to the Actions parser.
- The workflow still gates signing preparation, APK-producing Gradle tasks, and artifact upload on `workflow_dispatch`; ordinary pushes run validation only.
- The corrected workflow file was fetched back and verified. A new Actions run has not yet been observed.
- Updated the remaining disabled Transformers runtime guard to report the actual missing local-model condition, removing the obsolete claim that all native offline AI work is still scheduled for a future phase.

### Phase 4 - Remove obsolete Whisper download path
- Removed the unreachable Transformers.js Whisper initialization and its stale model-download progress handling. The runtime guard had already made that path unavailable, so retaining it added dead code and misleading prompts.
- Automatic transcription now fails immediately with an accurate message that the Whisper runtime and model are not bundled. Manual transcript entry and SRT import remain available.
- The updated WebView source was fetched back and verified. No Android build or device test was performed.

### Phase 4 - Remove inactive Whisper and MODNet inference code
- Removed the unused browser-side Whisper model loader, audio resampling path, and inactive transcription controls. The subtitles workspace now states the actual model limitation and points users to manual transcript entry or SRT import.
- Removed the unreachable MODNet browser inference implementation and its obsolete stop/progress state. AI background removal now reports that the runtime and model are not bundled; color removal and manual replacement backgrounds remain available.
- Preserved the timestamp-cue helper used by Auto Edit's narration segmentation. Updated WebView source was fetched back and verified; Android compilation and device testing remain pending.

### Phase 5 - Keep CI checks aligned with AI control cleanup
- Updated the workflow's HTML-control and Android Back-navigation assertions after removing the inactive Whisper and MODNet stop controls. This prevents CI from requiring controls and state that no longer exist.
- The workflow still runs validation on pushes. APK build and artifact upload steps remain restricted to manual `workflow_dispatch` runs; no APK was requested or built as part of this cleanup.

### Phase 2 / Phase 5 - Restore JavaScript export function scope
- GitHub Actions exposed an existing extra closing brace in the native-export branch. It ended the asynchronous browser-export function before its audio setup, causing the JavaScript syntax check to reject `await` expressions.
- Removed the extra brace so the browser renderer remains inside its async function. The corrected HTML was fetched back and verified. The earlier CI run failed before this correction; a successful post-fix validation run has not yet been confirmed.

### Phase 5 - Compile Kotlin in push validation
- Added a CI step that runs `:app:compileDebugKotlin` on pushes and manual workflow runs. This checks the Android Kotlin source and resolves the new ML Kit / Media3 compile-time APIs without packaging an APK.
- Release/debug APK assembly and artifact upload remain restricted to manual `workflow_dispatch` runs. The workflow update was fetched back and verified; the new Kotlin compile result is pending.

### Phase 4 - Correct remaining AI availability copy
- Updated the app information and privacy note to describe the bundled on-device image-labeling model accurately. Removed the old claim that AI models download and run in the browser.
- Clarified that Whisper and MODNet are not available, that browser microphone recognition may depend on the device speech service/network, and that no AI cutouts exist in this build.
- Updated the visible app version to match the Android Gradle versionName (1.1.3). The HTML source was fetched back and verified.

### Phase 4 - Clarify microphone recognition privacy
- Updated the privacy note to distinguish local imported-media editing, bundled image recognition and rendering from browser microphone recognition, which may use the device speech service and network.

### Phase 2 / Phase 5 - Align Media3 version with native export APIs
- CI compilation showed that the project was pinned to Media3 1.5.1, which does not expose the `GainProcessor` and `EditedMediaItemSequence.Builder` APIs used by the native audio composition code.
- Upgraded all four Media3 modules together to 1.9.4. This version includes the newer audio gain and composition APIs while keeping the module versions aligned.
- The Gradle dependency file was fetched back and verified. Kotlin compilation against the upgraded APIs is pending; no APK was assembled.

### Phase 2 - Annotate Media3 gain API usage
- Added the required `@OptIn(UnstableApi::class)` annotation to the native gain-processor helper, whose public signature uses Media3's unstable gain automation API.
- The Kotlin source was fetched back and verified. The Media3 1.9.4 compile result remains pending.

### Phase 2 - Use supported Media3 mixed-sequence factory
- The Media3 1.9.4 compile check reduced the native-export errors to one remaining private-constructor call for the main mixed audio/video sequence.
- Replaced the direct constructor with `EditedMediaItemSequence.withAudioAndVideoFrom(editedItems)`, preserving both audio and video tracks in the primary sequence. The Kotlin source was fetched back and verified; the next compile result is pending.

### Verification update - Post-network recovery audit
- Rechecked the 11 commits after the last known pre-interruption checkpoint. The Media3 compile failures were resolved by aligning all Media3 modules at 1.9.4, opting in to the unstable gain API, and using `EditedMediaItemSequence.withAudioAndVideoFrom(...)` instead of the inaccessible constructor.
- GitHub Actions run #254 on commit `7dba6104` completed successfully. Embedded JavaScript validation passed, `:app:compileDebugKotlin` completed with `BUILD SUCCESSFUL`, the HTML audit passed with 214 IDs and 68 accessible buttons, and the Android Back-navigation hierarchy audit passed.
- APK build and artifact upload were skipped by the workflow's manual-dispatch gate. No APK was produced. Physical-device export, offline ML Kit behavior, and TalkBack interaction still need device testing.

### Follow-up audit - Startup version and AI status
- Corrected the startup status from 1.1.1 to the current Android app version 1.1.3.
- Removed the stale claim that AI models require first-use internet downloads. Startup guidance now distinguishes bundled offline image labels from Whisper transcription and AI background-removal models, which are not bundled.
- Updated HTML and changelog files were fetched back and verified. Runtime display and TalkBack announcement still require device testing.

### Documentation audit - Android build instructions
- Corrected `README-ANDROID.md`: normal pushes run validation and Kotlin compilation only; APK assembly and artifact upload require a manual workflow run.
- Clarified signed-release versus temporary-debug APK behavior and removed the outdated claim that Whisper/AI models download on first use. Documented the actual bundled image-labeling and pending device-test status.
- The README and changelog were fetched back and verified.

### Native export save-flow correction
- Replaced the fixed native-export cache filename with a unique temporary MP4 for each export, preventing a subsequent export from overwriting a file while Android Save As is still open.
- Kept the native export lock and UI disabled until Save As succeeds, is cancelled, or fails. The temporary file is deleted after the save attempt, and the lock is released on every handled completion path.
- Updated native export status announcements so they no longer claim a cancelled temporary file is retained.
- Source and UI changes were fetched back and verified. Android device testing is still required for repeated exports, Save As cancellation, and storage-provider failures.

### Android 15 foreground export timeout
- Added `NativeExportService.onTimeout(startId, fgsType)` so Android 15 media-processing foreground service stops itself when the system's six-hour allowance expires, rather than risking a foreground-service timeout crash.
- The service timeout handler was fetched back and verified. Long-export cancellation and process-death recovery still require Android device testing.

### Export lifecycle limitation documented
- Documented that the current foreground service supplies the notification while `MainActivity` owns the Media3 Transformer. Activity/process destruction cancels an active export; guaranteed background continuation requires moving export ownership into the service and remains unfinished.
- Updated Android README and fetched it back to verify the wording.

### Phase 2 - Cancel export on Android 15 processing timeout
- Added a package-scoped, non-exported Activity receiver for the native export service timeout signal.
- When Android invokes the media-processing foreground-service timeout, the service signals the Activity; the Activity cancels the active Media3 Transformer, invalidates the export session, removes progress callbacks, deletes the incomplete temporary MP4, releases the export lock, and reports the interruption to the WebView and user.
- This prevents the Activity-owned Transformer from being left running after the foreground service reaches its system time limit. The Transformer is still owned by MainActivity, so Activity destruction can still cancel export; moving full export ownership into the service remains unfinished.
- Source changes were fetched back and verified. GitHub Actions runs #270 and #271 are pending; device timeout testing remains required.


### Code-level audit fixes - Whisper and export lifecycle
- Fixed the Whisper model-download cancel bridge so it cancels only the download. It no longer cancels the active transcription task or shuts down the Activity's single-thread executor, which previously prevented later transcriptions in the same Activity from being submitted.
- Set Sherpa-ONNX multilingual Whisper tail padding to the documented recommended value of 300 frames.
- Declared both `mediaProcessing` and `dataSync` foreground-service types and their permissions. API 35 uses `mediaProcessing`; API 29-34 uses the typed `dataSync` fallback; API 23-28 uses the legacy foreground-service overload.
- Updated Android build documentation to record the foreground-service compatibility behavior. These changes are source-level fixes; automated CI and target-device verification are tracked separately.


### Local unit tests and release signing verification
- Added JUnit 4 local JVM tests for Whisper language normalization (Urdu, Hindi, Arabic, English, locale variants and fallback behavior).
- Extracted the native export project-file policy and added tests for valid private-cache files, files outside the cache, empty files, oversized files and symlinks that resolve outside the cache.
- NativeExportService now uses the same tested policy before reading the project JSON.
- Added JUnit to the app's test configuration and made Android CI run `:app:testDebugUnitTest` as part of the normal source-validation workflow.
- Added a separate manual GitHub Actions workflow to verify the release keystore, alias, keystore password and private-key password without creating an APK. The actual GitHub secret values are not readable from source-code CI; the verification workflow must be manually run to confirm the configured secrets.


## Production hardening and CI/CD follow-up

- Added a MediaStore export helper for Android 10+ that saves completed MP4 files under `Movies/VisionCraftStudio`, marks rows pending during copy, and deletes incomplete MediaStore rows on failure. Android 9 and earlier retain the Save As flow.
- Added an Android FileProvider configuration and a content-URI share helper. The export screen now exposes an accessible Share saved video action through the Android system chooser.
- Added Android 14 selected-media permission management in the native gallery.
- Hardened WebView settings by disabling file URL access and universal file URL access and by disabling WebView debugging for non-debuggable builds.
- Added bounded validation for project JSON, text fields, request IDs, MIME types, filenames and native save chunks crossing the JavaScript bridge.
- Added a pre-export free-space check requiring approximately twice the estimated output size. Added clearer out-of-memory and codec/encoder error messages plus a 720p H.264 Standard retry action.
- Added screen-awake handling during native export and voiceover recording. Configured Media3 preview audio focus handling and pause-on-noisy-route behavior.
- Added edge-to-edge system-bar and display-cutout insets, AndroidX SplashScreen integration, adaptive launcher icons and a monochrome icon resource.
- Added a Settings cache panel with disk-cache size in MB and a guarded temporary-cache clear action. Saved MediaStore videos and IndexedDB project recovery are not cleared.
- Added a dashboard recovery banner with Resume draft and Discard draft actions, preserving the existing IndexedDB autosave flow.
- Added haptic feedback for timeline clip selection, split and delete actions.
- Centralized `APP_VERSION_CODE=9` and `APP_VERSION_NAME=1.1.4` in root `gradle.properties`.
- Enabled release R8 minification and resource shrinking and added keep rules for Media3, ML Kit and WebView JavaScript bridge methods.
- Added `.github/workflows/android-build.yml` for push/PR JavaScript validation, Android Lint, JVM tests, debug APK assembly, minified release AAB build and artifact upload. Added a concurrency group to cancel superseded CI runs.
- Changed `.github/workflows/build-apk.yml` to manual-only so a final distributable APK is not produced on every push.
- Added `BridgeInputPolicy.kt` and JVM tests for project payload size/shape, request IDs, MIME types and filenames.
- Signing secrets remain in GitHub Actions Secrets. The separate manual signing preflight workflow has successfully verified the current keystore and passwords without building a release APK.

Verification status: the newest CI run must finish against the latest commit before claiming that the new R8, resource, MediaStore, splash and bridge changes compile cleanly. Physical-device tests remain pending. No final distributable release APK has been built.
