package com.personal.aivideostudio

/** Normalizes user-selected language tags to Sherpa-ONNX Whisper language codes. */
internal object WhisperLanguage {
    fun normalize(language: String): String = when (language.trim().lowercase()) {
        "ur", "ur-pk" -> "ur"
        "hi", "hi-in" -> "hi"
        "ar", "ar-sa" -> "ar"
        "en", "en-us", "en-gb" -> "en"
        else -> "ur"
    }
}
