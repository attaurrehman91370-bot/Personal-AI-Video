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
