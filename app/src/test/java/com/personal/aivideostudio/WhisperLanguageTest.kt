package com.personal.aivideostudio

import org.junit.Assert.assertEquals
import org.junit.Test

class WhisperLanguageTest {
    @Test fun supportsUrduLanguageTags() {
        assertEquals("ur", WhisperLanguage.normalize("ur"))
        assertEquals("ur", WhisperLanguage.normalize("ur-PK"))
        assertEquals("ur", WhisperLanguage.normalize(" UR-pk "))
    }

    @Test fun supportsHindiLanguageTags() {
        assertEquals("hi", WhisperLanguage.normalize("hi"))
        assertEquals("hi", WhisperLanguage.normalize("hi-IN"))
    }

    @Test fun supportsArabicLanguageTags() {
        assertEquals("ar", WhisperLanguage.normalize("ar"))
        assertEquals("ar", WhisperLanguage.normalize("ar-SA"))
    }

    @Test fun supportsEnglishLanguageTags() {
        assertEquals("en", WhisperLanguage.normalize("en"))
        assertEquals("en", WhisperLanguage.normalize("en-US"))
        assertEquals("en", WhisperLanguage.normalize("en-GB"))
    }

    @Test fun unknownLanguageDefaultsToUrdu() {
        assertEquals("ur", WhisperLanguage.normalize("fr-FR"))
        assertEquals("ur", WhisperLanguage.normalize(""))
    }
}
