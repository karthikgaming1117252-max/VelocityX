package com.velocityx.app

import com.velocityx.app.core.engine.DomainSpeedMemory
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.security.FileInspector
import com.velocityx.app.core.security.InspectionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class V31FeaturesTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun fileInspectorCatchesHtmlDisguisedAsMp4() {
        val fake = temp.newFile("movie.mp4")
        fake.writeText("<!DOCTYPE html><html><body>403 Forbidden</body></html>")

        val res = FileInspector.inspectFile(fake, "movie.mp4", computeSha256 = true)
        assertEquals(InspectionStatus.WARNING_MISMATCH, res.status)
        assertEquals("HTML", res.detectedType)
        assertTrue(!res.sha256.isNullOrBlank())
    }

    @Test
    fun fileInspectorVerifiesValidZipWithoutExtracting() {
        val zip = temp.newFile("bundle.zip")
        ZipOutputStream(FileOutputStream(zip)).use { zos ->
            zos.putNextEntry(ZipEntry("hello.txt"))
            zos.write("hello velocity x".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("readme.md"))
            zos.write("ok".toByteArray())
            zos.closeEntry()
        }

        val res = FileInspector.inspectFile(zip, "bundle.zip", computeSha256 = true)
        assertEquals(InspectionStatus.VERIFIED, res.status)
        assertEquals(2, res.zipEntryCount)
    }

    @Test
    fun fileInspectorDetectsCorruptedZipArchive() {
        val badZip = temp.newFile("corrupt.zip")
        // Valid PK\x03\x04 header followed by garbage bytes
        badZip.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x00, 0x11, 0x22, 0x33, 0x44))

        val res = FileInspector.inspectFile(badZip, "corrupt.zip", computeSha256 = false)
        assertEquals(InspectionStatus.WARNING_CORRUPT, res.status)
    }

    @Test
    fun fileInspectorVerifiesPdfHeader() {
        val pdf = temp.newFile("doc.pdf")
        pdf.writeBytes("%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".toByteArray())

        val res = FileInspector.inspectFile(pdf, "doc.pdf", computeSha256 = false)
        assertEquals(InspectionStatus.VERIFIED, res.status)
        assertEquals("PDF", res.detectedType)
    }

    @Test
    fun domainSpeedMemoryLearnsOptimalConnectionsPerHost() {
        val memory = DomainSpeedMemory(context = null)
        memory.recordResult(
            url = "https://www.cdn.example.com/file1.bin",
            connectionsUsed = 16,
            peakSpeedBps = 10_000_000L,
            acceptsRanges = true
        )
        assertEquals(16, memory.recommendedConnections("https://cdn.example.com/file2.bin", EngineMode.TURBO))

        // Faster run updates optimal stream count
        memory.recordResult(
            url = "https://cdn.example.com/file2.bin",
            connectionsUsed = 48,
            peakSpeedBps = 25_000_000L,
            acceptsRanges = true
        )
        assertEquals(48, memory.recommendedConnections("https://cdn.example.com/file3.bin", EngineMode.TURBO))

        // Slower run does not overwrite proven sweet-spot
        memory.recordResult(
            url = "https://cdn.example.com/file3.bin",
            connectionsUsed = 8,
            peakSpeedBps = 6_000_000L,
            acceptsRanges = true
        )
        assertEquals(48, memory.recommendedConnections("https://cdn.example.com/file4.bin", EngineMode.TURBO))
    }
}
