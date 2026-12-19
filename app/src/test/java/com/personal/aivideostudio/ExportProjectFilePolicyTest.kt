package com.personal.aivideostudio

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportProjectFilePolicyTest {
    @Test fun acceptsNonEmptyProjectFileInsidePrivateCache() {
        val cache = Files.createTempDirectory("vcs-cache").toFile()
        try {
            val project = File(cache, "project.json").apply { writeText("""{"clips":[]}""") }
            ExportProjectFilePolicy.validate(project, cache)
            assertTrue(project.isFile)
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test fun rejectsProjectFileOutsidePrivateCache() {
        val parent = Files.createTempDirectory("vcs-parent").toFile()
        try {
            val cache = File(parent, "cache").apply { mkdir() }
            val outside = File(parent, "outside.json").apply { writeText("{}") }
            assertThrows(IllegalArgumentException::class.java) {
                ExportProjectFilePolicy.validate(outside, cache)
            }
        } finally {
            parent.deleteRecursively()
        }
    }

    @Test fun rejectsSymlinkThatResolvesOutsidePrivateCache() {
        val parent = Files.createTempDirectory("vcs-symlink").toFile()
        try {
            val cache = File(parent, "cache").apply { mkdir() }
            val outside = File(parent, "outside.json").apply { writeText("{}") }
            val link = File(cache, "linked.json")
            Files.createSymbolicLink(link.toPath(), outside.toPath())
            assertThrows(IllegalArgumentException::class.java) {
                ExportProjectFilePolicy.validate(link, cache)
            }
        } finally {
            parent.deleteRecursively()
        }
    }

    @Test fun rejectsEmptyProjectFile() {
        val cache = Files.createTempDirectory("vcs-empty").toFile()
        try {
            val project = File(cache, "empty.json").apply { createNewFile() }
            assertThrows(IllegalArgumentException::class.java) {
                ExportProjectFilePolicy.validate(project, cache)
            }
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test fun rejectsOversizedProjectFile() {
        val cache = Files.createTempDirectory("vcs-large").toFile()
        try {
            val project = File(cache, "large.json")
            RandomAccessFile(project, "rw").use {
                it.setLength(ExportProjectFilePolicy.MAX_PROJECT_BYTES + 1L)
            }
            assertThrows(IllegalArgumentException::class.java) {
                ExportProjectFilePolicy.validate(project, cache)
            }
        } finally {
            cache.deleteRecursively()
        }
    }
}
