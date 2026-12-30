package com.velocityx.app.core.security

import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile

enum class InspectionStatus {
    VERIFIED,
    WARNING_MISMATCH,
    WARNING_CORRUPT,
    UNKNOWN
}

data class FileInspectionResult(
    val status: InspectionStatus,
    val detectedType: String,
    val headline: String,
    val details: String,
    val sha256: String? = null,
    val zipEntryCount: Int = -1
)

/**
 * Inspects completed downloads using magic bytes and archive header checks
 * to catch disguised HTML error pages or corrupted ZIP/APK files before opening.
 */
object FileInspector {

    private val videoExts = setOf("mp4", "mkv", "avi", "mov", "webm", "flv", "m4v", "ts")
    private val audioExts = setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav")
    private val zipExts = setOf("zip", "apk", "jar", "xapk", "apks", "docx", "xlsx", "epub")
    private val pdfExts = setOf("pdf")
    private val imageExts = setOf("jpg", "jpeg", "png", "gif", "webp")

    fun inspectFile(file: File, fileName: String = file.name, computeSha256: Boolean = true): FileInspectionResult {
        if (!file.exists() || !file.isFile) {
            return FileInspectionResult(
                status = InspectionStatus.UNKNOWN,
                detectedType = "Missing",
                headline = "File not found on storage",
                details = "Unable to inspect file because it does not exist."
            )
        }
        val size = file.length()
        if (size == 0L) {
            return FileInspectionResult(
                status = InspectionStatus.WARNING_CORRUPT,
                detectedType = "Empty",
                headline = "Empty file (0 bytes)",
                details = "The server returned no data."
            )
        }

        val header = ByteArray(minOf(64L, size).toInt())
        val bytesRead = runCatching {
            FileInputStream(file).use { it.read(header) }
        }.getOrDefault(0)
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val detected = detectMagicType(header, bytesRead)
        val sha = if (computeSha256 && size <= 512L * 1024L * 1024L) {
            runCatching { SecurityUtils.computeSha256(file) }.getOrNull()
        } else null

        // Check for disguised HTML error page
        val looksLikeHtml = detected == "HTML"
        if (looksLikeHtml && (ext in videoExts || ext in audioExts || ext in zipExts || ext in pdfExts || ext in imageExts)) {
            return FileInspectionResult(
                status = InspectionStatus.WARNING_MISMATCH,
                detectedType = "HTML",
                headline = "Fake file detected!",
                details = "Expected .$ext but the file is actually an HTML webpage (often a 403/404 or expired link page).",
                sha256 = sha
            )
        }

        // Verify ZIP / APK archive integrity without extracting
        if (ext in zipExts) {
            if (detected != "ZIP") {
                return FileInspectionResult(
                    status = InspectionStatus.WARNING_MISMATCH,
                    detectedType = detected,
                    headline = "Archive header mismatch",
                    details = "File has .$ext extension but header looks like $detected instead of a ZIP archive.",
                    sha256 = sha
                )
            }
            return runCatching {
                ZipFile(file).use { zf ->
                    val count = zf.size()
                    FileInspectionResult(
                        status = InspectionStatus.VERIFIED,
                        detectedType = if (ext == "apk") "APK/ZIP" else "ZIP",
                        headline = "Valid archive ($count entries)",
                        details = "Archive structure verified cleanly without extracting.",
                        sha256 = sha,
                        zipEntryCount = count
                    )
                }
            }.getOrElse { err ->
                FileInspectionResult(
                    status = InspectionStatus.WARNING_CORRUPT,
                    detectedType = "ZIP",
                    headline = "Corrupted archive",
                    details = err.message ?: "ZIP central directory could not be read.",
                    sha256 = sha
                )
            }
        }

        // Check PDF magic bytes
        if (ext in pdfExts && detected != "PDF") {
            return FileInspectionResult(
                status = InspectionStatus.WARNING_MISMATCH,
                detectedType = detected,
                headline = "Not a valid PDF header",
                details = "Expected %PDF header but detected $detected.",
                sha256 = sha
            )
        }

        // Check common video container magic mismatch
        if (ext == "mp4" && detected != "MP4/MOV" && detected != "Unknown") {
            return FileInspectionResult(
                status = InspectionStatus.WARNING_MISMATCH,
                detectedType = detected,
                headline = "Video header mismatch",
                details = "Expected MP4 container but detected $detected.",
                sha256 = sha
            )
        }

        return FileInspectionResult(
            status = InspectionStatus.VERIFIED,
            detectedType = detected,
            headline = if (detected == "Unknown") "File ready" else "Verified $detected file",
            details = "Header matches .$ext expectation ($size bytes).",
            sha256 = sha
        )
    }

    internal fun detectMagicType(header: ByteArray, length: Int): String {
        if (length < 4) return "Unknown"
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF

        // ZIP / APK / Office OpenXML: PK\x03\x04 or PK\x05\x06 or PK\x07\x08
        if (b0 == 0x50 && b1 == 0x4B && (b2 == 0x03 || b2 == 0x05 || b2 == 0x07)) return "ZIP"
        // PDF: %PDF
        if (b0 == 0x25 && b1 == 0x50 && b2 == 0x44 && b3 == 0x46) return "PDF"
        // PNG
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return "PNG"
        // JPEG
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return "JPEG"
        // GIF
        if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38) return "GIF"
        // Matroska / WebM
        if (b0 == 0x1A && b1 == 0x45 && b2 == 0xDF && b3 == 0xA3) return "MKV/WebM"
        // MP4 / MOV: 'ftyp' at offset 4
        if (length >= 8 &&
            header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
        ) return "MP4/MOV"
        // ELF binary
        if (b0 == 0x7F && b1 == 0x45 && b2 == 0x4C && b3 == 0x46) return "ELF"
        // HTML text sniff
        val textPrefix = String(header, 0, minOf(length, 64), Charsets.UTF_8).trimStart().lowercase()
        if (textPrefix.startsWith("<!doctype html") ||
            textPrefix.startsWith("<html") ||
            textPrefix.startsWith("<?xml") && textPrefix.contains("<html")
        ) return "HTML"
        // JSON text sniff
        if (textPrefix.startsWith("{") || textPrefix.startsWith("[")) return "JSON"

        return "Unknown"
    }
}
