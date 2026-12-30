package com.velocityx.app.core.util

import com.velocityx.app.core.model.DownloadItem

/**
 * Smart Auto-Folders & Duplicate Guard helper.
 * Routes downloads into clean category subfolders inside Download/Velocity X/
 * and warns before re-downloading a file that already exists.
 */
object SmartFolderRouter {

    private val videoExts = setOf("mp4", "mkv", "avi", "mov", "webm", "flv", "m4v", "ts", "3gp")
    private val audioExts = setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav")
    private val appExts = setOf("apk", "xapk", "apks", "aab")
    private val archiveExts = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso")
    private val docExts = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub", "csv", "json")
    private val imageExts = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "svg")

    fun categorySubfolder(fileName: String, enabled: Boolean = true): String {
        if (!enabled) return ""
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            in videoExts -> "Videos"
            in audioExts -> "Audio"
            in appExts -> "Apps"
            in archiveExts -> "Archives"
            in docExts -> "Docs"
            in imageExts -> "Images"
            else -> "Other"
        }
    }

    fun relativeDownloadDir(fileName: String, autoSortEnabled: Boolean = true): String {
        val sub = categorySubfolder(fileName, autoSortEnabled)
        return if (sub.isEmpty()) "Velocity X" else "Velocity X/$sub"
    }

    fun findDuplicate(
        existingDownloads: List<DownloadItem>,
        url: String,
        fileName: String? = null
    ): DownloadItem? {
        val normalizedUrl = url.trim().lowercase()
        val normalizedName = fileName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return existingDownloads.firstOrNull { item ->
            item.url.trim().lowercase() == normalizedUrl ||
                (normalizedName != null && item.fileName.trim().lowercase() == normalizedName)
        }
    }
}
