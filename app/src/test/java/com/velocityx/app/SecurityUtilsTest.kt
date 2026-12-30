package com.velocityx.app

import com.velocityx.app.core.security.SecurityUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SecurityUtilsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun validateDownloadUrl_acceptsHttpAndHttpsOnly() {
        assertTrue(SecurityUtils.validateDownloadUrl("https://example.com/file.zip").isSuccess)
        assertTrue(SecurityUtils.validateDownloadUrl("http://localhost:8080/data.bin").isSuccess)
        assertTrue(SecurityUtils.validateDownloadUrl("file:///etc/passwd").isFailure)
        assertTrue(SecurityUtils.validateDownloadUrl("javascript:alert(1)").isFailure)
        assertTrue(SecurityUtils.validateDownloadUrl("ftp://example.com/a").isFailure)
        assertTrue(SecurityUtils.validateDownloadUrl("").isFailure)
    }

    @Test
    fun sanitizeFileName_blocksPathTraversalAndReservedNames() {
        assertEquals("passwd", SecurityUtils.sanitizeFileName("../../etc/passwd"))
        assertEquals("evil.exe", SecurityUtils.sanitizeFileName("..\\..\\evil.exe"))
        assertEquals("CON_file.txt", SecurityUtils.sanitizeFileName("CON.txt"))
        assertFalse(SecurityUtils.sanitizeFileName("../secret\u0000name.bin").contains(".."))
    }

    @Test
    fun resolveSafeFile_staysInsideBaseDirectory() {
        val base = tempFolder.newFolder("downloads")
        val resolved = SecurityUtils.resolveSafeFile(base, "../../outside.txt")
        assertEquals(base.canonicalPath, resolved.parentFile?.canonicalPath)
    }

    @Test
    fun parseContentDispositionFilename_supportsPlainAndRfc5987() {
        assertEquals(
            "report.pdf",
            SecurityUtils.parseContentDispositionFilename("attachment; filename=\"report.pdf\"")
        )
        assertEquals(
            "my archive.zip",
            SecurityUtils.parseContentDispositionFilename("attachment; filename*=UTF-8''my%20archive.zip")
        )
        assertEquals(
            "Call of Duty®_ Mobile_1.0.60.xapk",
            SecurityUtils.parseContentDispositionFilename("attachment; filename=\"Call+of+Duty%C2%AE%3A+Mobile_1.0.60.xapk\"")
        )
    }

    @Test
    fun redactUrlForLog_hidesTokensAndUserInfo() {
        val raw = "https://alice:secret@cdn.example.com/file.zip?token=abc123&part=1&api_key=xyz"
        val redacted = SecurityUtils.redactUrlForLog(raw)
        assertFalse(redacted.contains("secret"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("xyz"))
        assertTrue(redacted.contains("[REDACTED]"))
        assertTrue(redacted.contains("part=1"))
    }

    @Test
    fun sha256Verification_matchesKnownDigest() {
        val file = File(tempFolder.root, "sample.txt")
        file.writeText("VelocityX")
        val expected = SecurityUtils.computeSha256(file)
        assertTrue(SecurityUtils.isValidSha256(expected))
        val (_, ok) = SecurityUtils.verifySha256(file, expected)
        assertTrue(ok)
        val (_, bad) = SecurityUtils.verifySha256(file, "0".repeat(64))
        assertFalse(bad)
    }

    @Test
    fun isPlayableMedia_detectsVideoAndAudioFiles() {
        assertTrue(SecurityUtils.isPlayableMedia("movie.mp4"))
        assertTrue(SecurityUtils.isPlayableMedia("show.mkv"))
        assertTrue(SecurityUtils.isPlayableMedia("stream.ts"))
        assertTrue(SecurityUtils.isPlayableMedia("song.mp3"))
        assertTrue(SecurityUtils.isPlayableMedia("unknown.bin", "video/mp4"))
        assertFalse(SecurityUtils.isPlayableMedia("game.xapk", "application/octet-stream"))
        assertFalse(SecurityUtils.isPlayableMedia("archive.zip", "application/zip"))
    }
}
