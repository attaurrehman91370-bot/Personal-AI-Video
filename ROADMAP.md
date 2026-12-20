# Personal AI Video Studio: Engineering Roadmap

## Current app-shell rebuild and user-directed Editor interface update
The app-shell rebuild is complete. The user has now explicitly started a visual-only redesign of the Editor screen from the locked Master Prompt. Preserve all editing logic and handlers while updating only the Editor presentation.

### App opening and home
- [x] Branded app launch/opening screen.
- [x] Home screen and New Project entry point.
- [x] Import screen entry point and media selection workflow.
- [x] Preserve TalkBack-readable controls and activation behavior.

### Recent Projects on Home
- [x] Show all saved projects with no fixed item cap.
- [x] Three-column gallery grid with vertical scrolling.
- [x] Sort newest modified projects first.
- [x] Show thumbnail, project title, and last-modified date/time.
- [x] Long-press project to reveal Delete.
- [x] Select All and Delete All with confirmation.
- [x] Open a selected project directly in the existing Editor.
- [x] Keep Recent Projects as a Home section; no separate Back button is required.

### Settings (implementation and consolidated Android build validation complete)
- [x] Settings entry and Settings screen sections.
- [x] Appearance: Dark default, Black, and Light built-in themes.
- [x] Five custom image-theme slots; each slot can be added to or replaced using Change Theme.
- [x] No Remove Theme control; maximum of five custom themes.
- [x] Custom image resized/compressed before local storage; storage-full errors are reported.
- [x] Language preference selector (English, Urdu, Hindi, Arabic) and 12/24-hour time preference.
- [x] Accessibility preferences for large controls, high-contrast focus, and reduced motion.
- [x] Project/export defaults, storage/cache information and cleanup controls.
- [x] Privacy information, preference reset that preserves saved projects, and About/Developer Information.
- [x] Settings includes automatic GitHub release checks and an accessible Check for Updates / Download and Install Update action.
- [x] Android downloads the trusted signed APK and hands it to the system package installer with the required user confirmation.
- [x] Main-branch updates publish a versioned signed APK/AAB release automatically, only after the full Android CI workflow succeeds.
- [x] Automated validation passed: JavaScript/source checks, Android lint, unit tests, debug APK, and signed APK/AAB build (latest CI run 50521036334, run #188).
- [ ] Publish a new GitHub Release for the latest Editor interface commit; CI run #188 built the signed packages successfully, but release publishing was skipped because the final push changed only the workflow validator, not app source.
- [ ] Verify update download and installer handoff on a physical Android device (deferred; no manual device testing requested yet).
- [ ] Verify Settings behavior and theme persistence on Android device with TalkBack.
- [ ] Confirm all selected preferences are actually applied consistently across the app; language selector currently saves preference but full-screen localization is deferred.

### Build validation
- [x] Embedded JavaScript, UI, TalkBack basics, launch, Recent Projects, Settings, and Media Import automated checks.
- [x] Android lint, unit tests, and debug APK build.
- [x] Signed update APK and release bundle build.
- [x] CI build artifacts and lint report uploaded successfully.
- [ ] Manual Android device verification remains pending.

### Media Import
- [x] Dark media import interface and media type filters.
- [x] Gallery thumbnails, albums, selection counts, and accessible selection controls.
- [x] Automated import workflow checks pass.
- [ ] Final on-device verification of media permissions, album discovery, and large-library behavior.

### User-directed Editor interface update
- [x] Inspect and use the actual locked `02_Main_Editor_Screen_9x16.webp` reference image as the primary visual target; the keyframing sheet is deferred and is not part of this pass.
- [x] Match the reference Editor shell: black canvas, Share/Export at left, centered resolution/FPS selector, Close at right, centered 9:16 preview, playback/history/fullscreen strip, six always-visible timeline lanes with a time ruler, and fixed horizontally scrolling 11-tool bottom toolbar.
- [x] Keep editing-tool actions, JavaScript handlers, project state, and export behavior unchanged; the timeline renderer changes in this pass are presentation-only (ruler and empty track lanes).
- [x] Run CI validation: embedded JavaScript checks, accessibility/UI audits, Android lint, unit tests, debug APK, and signed APK/AAB build all passed in CI run #188.
- [ ] Inspect the updated Editor screen on a real Android device and compare spacing against the locked reference; device-side visual verification remains pending.

## Next active work: Editor tools
- [x] Editor interface implementation and automated build validation are complete; the visual-only pass is closed for code/CI purposes.
- [ ] Begin the user-directed Editor tool functionality phase. Preserve the newly completed interface and update this roadmap after each tool or verified batch.
- [ ] Physical Android/TalkBack visual verification remains a separate pending quality check.

## Scope guard
- Do not change editing-tool functionality, timeline operations, keyframe behavior, filters, effects, audio tools, text studio, overlays, animation, aspect ratio, or editing/export logic as part of this visual-only interface pass. These require separate user direction.

## Product target
A private, accessible Android editor with a CapCut-inspired workflow. Priorities are responsive playback, predictable editing, reliable long exports, and complete TalkBack operation. APK size is not a constraint; paid APIs and subscriptions are not required.

## Current baseline
- Android shell: Kotlin Activity + Android WebView.
- Editor UI and most editing logic: HTML/CSS/JavaScript.
- Preview: HTML image/video elements.
- Export: canvas captureStream + MediaRecorder, with an Android Save As streaming bridge.
- Media intake: custom Android gallery with no fixed photo/video count cap; practical limits are device memory, storage, and processing capacity.
- Existing tools include photo motion/keyframes, titles, effects, chroma key, audio, subtitles, project JSON, and AI-assisted tools.
- Important limitation: the current browser recorder is not a full native non-linear editing engine. Codec support, long exports, and playback smoothness vary by Android device/WebView.

## Phase 1: Stability and performance (code changes committed; validation pending)
- [~] Reduce WebView gallery rendering work with lazy image decoding and isolated off-screen tiles.
- [~] Release thumbnail object URLs deterministically.
- [~] Bound decoded image dimensions during export and release decoded image memory after each scene.
- [~] Use a low-latency canvas context where supported.
- [~] Move Android gallery scanning and thumbnail decoding off the UI thread; use a bounded bitmap cache.
- [~] Keep the WebView renderer at foreground priority and explicitly enable hardware acceleration.
- [~] Add automated JavaScript syntax validation to CI (pending first CI execution).
- [ ] Test cancellation, native Save As, large images, and audio cleanup on a real device.

## Phase 2: Native media foundation (code changes committed; validation pending)
- [~] Add AndroidX Media3 ExoPlayer and PlayerView dependencies for native video playback.
- [~] Add a native PlayerView surface above the WebView preview, positioned to the HTML preview bounds.
- [~] Pass selected content URIs and display names from Android's document/gallery picker to the editor.
- [~] Use Media3 native playback for selected video previews when a matching content URI exists; retain the HTML video fallback.
- [~] Keep play/pause/replay controls in the accessible WebView UI and announce playback completion.
- [~] Pause native playback when the app moves to the background and release the player on destruction.
- [~] Add Media3 Transformer and Effect dependencies as the next native export foundation.
- [~] Implement native Transformer export with progress, cancellation, and destination handling (release build passes; real-device codec/export validation remains pending).
- [ ] Build a persistent media catalog with persistable content URI permissions and project relinking.
- [ ] Verify codec and device compatibility before switching the default export path.
- [ ] Compile and test on a real Android device before marking native playback complete.

## Phase 3: Real multi-track editing (first mixed-timeline slice committed; validation pending)
- [~] Add a professional quick-edit dock below the preview with accessible Undo, Redo, Split, Duplicate, and Delete actions. Undo/Redo resolve dynamically after timeline rendering; TalkBack/device verification remains pending.
- [ ] Replace the scene list with a true zoomable, frame-aware multi-lane timeline with clip thumbnails, audio waveforms, snapping, track headers, and numeric placement controls.
- [~] Add midpoint splitting for video clips by creating two source-time ranges, with undo/redo and browser/native export trim offsets. Build and real-device verification pending.
- [ ] Add frame-accurate trim-in/trim-out handles and numeric source-time controls with undo/redo history.
- [~] One ordered timeline data model for image and video clips.
- [~] Build the combined timeline from selected photos and videos, including video metadata durations.
- [~] Reorder mixed photo/video clips with accessible Move Up and Move Down controls.
- [~] Add clip-local Move Earlier and Move Later buttons to every timeline card, with boundary disabling, TalkBack labels, selection update, and focus restoration after reordering.
- [~] Select and preview a video clip from the combined timeline.
- [~] Export image and video clips in the exact combined timeline order.
- [~] Save and restore photo/video clip types and video filenames in project JSON.
- [~] Separate audio lane model supports dedicated voiceover/music plus up to 32 extra independently timed audio lanes; visual multi-lane timeline integration and native export mixing remain pending.
- [~] Add numeric video source trim-out alongside trim-in and duration; trim-out validates against source duration and updates clip duration. Native export uses trim-in plus clip duration as the source end boundary.
- [ ] Add speed and additional native video split operations.
- [~] Add bounded (50-step) undo/redo history for timeline creation, reset, reorder, duplicate, delete, and photo split operations. Clip property editing and native trim history remain to be added.
- [ ] Add timeline thumbnail/proxy generation and frame-accurate seeking.
- [ ] No drag-only operations; keep accessible button and numeric alternatives.

## Phase 4: Professional clip tools
- Trim, split, crop, rotate, fit/fill, speed, reverse, mute, clip volume, fades, and transitions.
- Add per-track lock, hide, mute/solo, rename, color tags, and track height controls.
- Add snapping, playhead markers, frame/timecode entry, zoom presets, and keyboard-accessible nudge controls.
- Per-clip effects and color adjustments.
- Keyframes for position, scale, rotation, opacity, and volume.
- Preview quality controls and proxy/thumbnail generation for large source media.

## Phase 5: Audio and subtitles
- Add native export mixing for voiceover, music, and SFX using Media3 Composition sequences where supported; preserve the browser renderer fallback for unsupported edits. Media3 Composition currently documents a single output audio track and does not support track crossfades, so mixdown/crossfade strategy must be validated before enabling it by default.
- [~] Schedule imported sound effects at their configured start times during export, with per-effect volume; project JSON already stores sound-effect names, start times, and volume. This is a first audio-track slice, not yet a full multi-track timeline editor.
- [~] Add independent numeric start positions for voiceover and background music; save and restore these settings and schedule playback at those timeline offsets during export.
- [~] Decode sound effects before export, then schedule playback only after the recorder starts so Android's Save As delay does not shift SFX timing.
- [~] Autosave sound-effect start-time, volume, and removal edits; announce changed values through the accessible status region.
- [~] Add a numeric duration/trim limit for each sound effect; save and restore the value, and stop playback at the selected duration (0 keeps the full file).
- [~] Add independent numeric duration limits for voiceover and background music; save and restore both values, and stop each track at its configured duration (0 keeps voiceover full-length and music running for the full export).
- [~] Apply configurable background-music fade-in and fade-out during export, clamp fade lengths to the available music duration, and stop the music track at its end.
- [~] Add independent voiceover and music gain, timeline start positions, duration limits, and fade-in/fade-out automation; persist and restore all settings.
- [~] Implement real-time voice-activity ducking using a Web Audio analyser and a separate music duck-gain stage; configurable reduction, detection threshold, attack, and release. Ducking follows voiceover timing and fades without decoding a second full-size audio buffer.
- [~] Add original video-clip audio volume control.
- [~] Support up to 32 independently timed sound-effect tracks with per-track volume, duration limit, fade-in, fade-out, preview, remove, project persistence, and export scheduling aligned after Android Save As.
- [~] Add microphone voiceover recording through WebView media capture, with accessible start/stop controls and imported/recorded audio preview.
- [~] Allow recorded voiceover to be saved as a reusable audio file through Android Save As; project JSON retains the filename metadata, while the media file remains separately stored by the user.
- [~] Add an audio timing check that reports voiceover, music, and sound-effect positions against the video timeline.
- [~] Voiceover waveform display, speech-to-text transcription, timestamped subtitle cues, subtitle timing/editor, SRT import/export, and burned-in subtitles are implemented in the browser editor; device validation remains pending.
- [~] Add up to 32 additional independently managed audio lanes. Each imported lane can be classified as voiceover, music, or sound effect and has its own start, source trim-in, duration, volume, fade-in, fade-out, preview, persistence, and export scheduling. The original dedicated voiceover and music slots remain available.
- [~] Add per-track source trim-in offsets and an accessible approximate placement overview; add generated waveform previews for each additional audio lane with screen-reader descriptions.
- [~] Add waveform-based seeking for the primary voiceover and each additional audio preview, with touch/click positioning, keyboard arrow/Home/End controls, and a numeric range slider for the primary voiceover. Actual TalkBack and Android playback validation remain pending.
- [ ] Verify microphone recording, ducking response, overlapping effects, fades, and audio/video sync on target Android devices.

## Phase 6: Projects and recovery
- [~] Automatically save project metadata to IndexedDB after editor interactions, with a visible save status.
- [~] Offer recovery of the latest autosaved project after reopening; original media files still require relinking.
- [~] Trigger a fresh autosave after timeline recalculation, completed/partially completed Auto Edit and AI cutout tasks, and replacement-background loading.
- [~] Flush a pending autosave when the document becomes hidden, in addition to the page-hide save attempt.
- Auto-save project metadata and edit history.
- IndexedDB/native storage for project assets where quota permits.
- Recovery after app process death.
- Portable project package and media relinking.
- Clear storage/quota warnings and safe cleanup.

## Phase 7: Export pipeline
- Native MP4/H.264 + AAC where device support allows.
- Export profiles: social vertical 9:16, square 1:1, landscape 16:9, and custom dimensions; show estimated file size and device capability warnings.
- Add optional HEVC only after codec capability checks; H.264 remains the compatibility default.
- 720p default; 1080p and optional 4K only when supported.
- 24/30/60 FPS, bitrate presets, aspect ratios, progress, cancel, and Save As.
- Background/foreground behavior and recovery from interrupted exports.
- Memory-bounded processing for 150 photos and 12 videos, including 15–20 minute projects.
- Validate output duration, track order, audio, frame rate, and playable file integrity.

## Phase 8: Accessibility and UX
- [~] Add a compact professional quick-edit toolbar with explicit accessible labels and live status feedback.
- Keep every clip action available through buttons and numeric fields; never require drag, pinch, or color-only cues.
- Announce selected track/clip, source in/out, duration, playhead position, and completed edit actions without flooding TalkBack during playback.
- Large high-contrast controls and simple editor layout.
- TalkBack labels, roles, values, state announcements, logical focus order, and keyboard/screen-reader operation.
- All timeline operations available without gestures.
- Preserve current verified button announcement and activation behavior.
- Reduced-motion support and responsive layouts.

## Research-derived professional editor requirements
- Reference workflows reviewed: KineMaster and LumaFusion multi-layer editing, keyframes, color grading, audio mixing, speed control, markers, and export presets.
- Architecture reference: AndroidX Media3 Composition supports sequential visual clips, picture-in-picture sequences, and background audio sequences. Its documented limitations include no sequence crossfades and a single output video/audio track; plan a controlled mixdown rather than assuming unlimited native audio stems.
- Accessibility reference: Android Developers recommends meaningful control labels, accessibility events for changed custom controls, and useful contextual information for TalkBack. Keep a parallel non-gesture workflow for blind users.

## Validation notation
- `[~]` Code is committed but has not yet passed the consolidated Android build and real-device test.
- `[x]` Feature has passed the required build and device validation.

## Phase 9: Quality gates and delivery
- Automated HTML/JavaScript syntax checks and Android debug build.
- Unit/instrumentation tests for timeline math, project serialization, and native bridge.
- Real-device tests for TalkBack, gallery selection, codecs, playback, audio, export, app backgrounding, and low-memory behavior.
- Build one consolidated APK after the planned batch, then fix issues reported from installation and device testing.

## Acceptance criteria
1. Mixed image/video clips export in the exact timeline order.
2. Every imported video clip is included unless the user removes it.
3. A 15–20 minute project can be exported on the target phone without app crash or truncated output.
4. Playback and scrubbing remain responsive on representative media.
5. All editing actions are operable with TalkBack and without drag gestures.
6. Exported video opens and plays, with correct duration, audio, aspect ratio, and resolution.

## Engineering rule
Do not label a feature complete until it is implemented, built, and tested. A successful CI APK build proves compilation only; it does not prove device playback or long-export reliability.


## Edit tools implementation (code committed; CI validation pending)
- [~] Dedicated Edit submenu: Split, Volume, Animation, Speed, Transform, Delete.
- [~] Playhead-based split with automatic selection of the forward segment; Delete reuses the existing contiguous timeline recalculation for ripple deletion.
- [~] Per-clip volume and 0.25x-step speed controls, persisted on each scene and routed to preview/export.
- [~] Transform controls: horizontal/vertical flip, 90-degree rotation, crop scaling. Scenes requiring visual transforms route through browser export rather than silently losing edits in native export.
- [~] Locked animation allocation: In 33, Out 33, Combo 34, with Documentary/Islamic/Nature category counts. Presets are stored per scene and applied in preview and browser export.
- [~] Native preview volume bridge added; existing Android Back callback reused for submenu navigation.
- [~] Signed installable APK/AAB publishing now requires a manual workflow dispatch with `publish_release=true`. Ordinary validation runs no longer assemble or publish APKs. Package ID and stable signing configuration remain unchanged.
- [ ] Complete JavaScript syntax, Edit contract, lint, unit-test and Kotlin compilation CI checks.
- [ ] Physical-device TalkBack, preview and export playback validation remain pending.


## UI Reference Archive rebuild (started 20 December 2026)
- [x] Read Library archive `Vision_Craft_Studio_UI_Reference_v2.zip` and inspect all four screenshots plus the requirements notes.
- [x] Create isolated branch `ui-reference-rebuild-v1`; preserve existing main branch and published APKs.
- [x] First implementation pass: simplify dashboard to New Project, Recent Projects and Edit/Recent/Settings navigation; hide Select All and Delete All controls when there are no saved projects; show saved projects in a three-column gallery.
- [x] First Editor presentation pass: correct top-bar order to Back, resolution/FPS and Export; remove permanent Quick Edit and Previous/Next image controls; keep preview above the lower timeline and fixed horizontal icon+label tool strip.
- [ ] Verify the branch build with Android CI and resolve any failures.
- [x] Inspect the timeline renderer and align the six visible lanes to the approved order: Video, PiP Overlay, Voiceover, Music, SFX, Text. Empty PiP lane stays empty until actual PiP clips are supported; no fake clip is shown.
- [ ] Compare dashboard and editor screenshots on a physical Android device; visual/device verification is pending.
- [ ] Continue tool-by-tool only after the shell layout is accepted.

The UI archive remains the visual acceptance reference. Automated build success alone does not mark the visual work complete.
