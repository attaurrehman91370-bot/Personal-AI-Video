package com.personal.aivideostudio

import java.io.File

/** Validates the private cache file used to transfer export project JSON to the service. */
internal object ExportProjectFilePolicy {
    const val MAX_PROJECT_BYTES = 20L * 1024L * 1024L

    fun validate(projectFile: File, cacheDirectory: File) {
        require(projectFile.parentFile?.canonicalFile == cacheDirectory.canonicalFile) {
            "The native export project file is outside app cache storage."
        }
        require(projectFile.isFile && projectFile.length() in 1L..MAX_PROJECT_BYTES) {
            "The native export project data is missing or too large."
        }
    }
}
