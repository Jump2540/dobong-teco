package com.dobong.teco

import java.io.File

/**
 * Sanitizes filenames passed across the WebView bridge and guarantees resolved
 * paths remain strictly within their intended destination directory.
 */
object FileSafety {

    private val UNSAFE_NAME_CHARS = Regex("[^A-Za-z0-9가-힣._-]")

    fun sanitizeFileName(
        rawName: String?,
        requiredExtension: String? = null,
        fallbackStem: String = "dobong_teco_export"
    ): String {
        val tail = (rawName ?: "")
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()

        val cleaned = tail
            .replace("..", "_")
            .replace(UNSAFE_NAME_CHARS, "_")
            .trimStart('.')
            .trim('_')

        val baseName = if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
            fallbackStem
        } else {
            cleaned.take(120)
        }

        if (requiredExtension.isNullOrBlank()) {
            return baseName
        }

        val normalizedExt = if (requiredExtension.startsWith(".")) {
            requiredExtension.lowercase()
        } else {
            ".${requiredExtension.lowercase()}"
        }

        return if (baseName.lowercase().endsWith(normalizedExt)) {
            baseName
        } else {
            "$baseName$normalizedExt"
        }
    }

    fun resolveWithinDirectory(
        baseDir: File,
        rawFileName: String?,
        requiredExtension: String? = null,
        fallbackStem: String = "dobong_teco_export"
    ): File {
        val safeName = sanitizeFileName(rawFileName, requiredExtension, fallbackStem)
        val canonicalBase = baseDir.canonicalFile
        val candidate = File(canonicalBase, safeName).canonicalFile
        val basePrefix = canonicalBase.path.let {
            if (it.endsWith(File.separator)) it else "$it${File.separator}"
        }
        if (!candidate.path.startsWith(basePrefix)) {
            throw SecurityException("Resolved path escapes target directory: $safeName")
        }
        return candidate
    }
}
