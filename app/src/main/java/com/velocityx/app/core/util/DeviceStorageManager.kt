package com.velocityx.app.core.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream

/**
 * Manages public device storage inside the visible "Velocity X" folder
 * (Download/Velocity X on Android 10–16 via MediaStore) so completed downloads
 * appear automatically in the user's file manager and can be opened or deleted cleanly.
 */
object DeviceStorageManager {

    const val FOLDER_NAME = "Velocity X"
    private val RELATIVE_PATH_VALUE = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER_NAME/"

    /**
     * Copies a completed file from private staging into Download/Velocity X/
     * via MediaStore and removes the private copy on success.
     * Returns the MediaStore content:// URI string if successful, or null on failure.
     */
    fun exportToVelocityFolder(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        subFolder: String = ""
    ): String? {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) return null
        val resolver = context.contentResolver
        val safeMime = mimeType.substringBefore(';').trim().ifBlank { "application/octet-stream" }
        val cleanSub = subFolder.trim().trim('/')
        val relativePath = if (cleanSub.isEmpty()) {
            RELATIVE_PATH_VALUE
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER_NAME/$cleanSub/"
        }

        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, safeMime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
            }

            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Files.getContentUri("external")
            }

            val itemUri: Uri = resolver.insert(collection, values) ?: return null

            try {
                resolver.openOutputStream(itemUri, "w")?.use { rawOut ->
                    val buffer = ByteArray(512 * 1024)
                    BufferedInputStream(FileInputStream(sourceFile), 512 * 1024).use { input ->
                        BufferedOutputStream(rawOut, 512 * 1024).use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                            }
                            output.flush()
                        }
                    }
                } ?: throw IllegalStateException("Could not open MediaStore output stream")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val doneValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(itemUri, doneValues, null, null)
                }

                // Remove private staging copy so storage isn't duplicated
                runCatching { sourceFile.delete() }
                itemUri.toString()
            } catch (e: Exception) {
                // Clean up incomplete MediaStore entry
                runCatching { resolver.delete(itemUri, null, null) }
                throw e
            }
        }.getOrNull()
    }

    /**
     * Deletes an exported file from the Velocity X folder via its MediaStore URI,
     * falling back to deleting by absolute file path if needed.
     */
    fun deleteExportedFile(context: Context, publicUriString: String?, fallbackFilePath: String?): Boolean {
        var deleted = false
        if (!publicUriString.isNullOrBlank()) {
            deleted = runCatching {
                val uri = Uri.parse(publicUriString)
                context.contentResolver.delete(uri, null, null) > 0
            }.getOrDefault(false)
        }
        if (!fallbackFilePath.isNullOrBlank()) {
            val file = File(fallbackFilePath)
            if (file.exists()) {
                val localDeleted = runCatching { file.delete() }.getOrDefault(false)
                deleted = deleted || localDeleted
            }
        }
        return deleted
    }

    /**
     * Renames an exported file inside the Velocity X folder via MediaStore.
     */
    fun renameExportedFile(context: Context, publicUriString: String?, newDisplayName: String): Boolean {
        if (publicUriString.isNullOrBlank()) return false
        return runCatching {
            val uri = Uri.parse(publicUriString)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, newDisplayName)
            }
            context.contentResolver.update(uri, values, null, null) > 0
        }.getOrDefault(false)
    }

    fun folderDisplayPath(): String = "Downloads/$FOLDER_NAME/"
}
