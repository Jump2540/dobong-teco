package com.dobong.teco

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Unified HTTP body decoder stripping UTF-8 BOM (notably emitted by Dobong AJAX endpoints),
 * honoring Content-Type / HTML meta charset declarations, verifying strict UTF-8,
 * and falling back to MS949/EUC-KR for legacy Korean pages.
 */
object HttpCharsetDecoder {

    private val HEADER_CHARSET_REGEX = Regex("charset\\s*=\\s*[\"']?([A-Za-z0-9._-]+)", RegexOption.IGNORE_CASE)
    private val META_CHARSET_REGEX = Regex("<meta[^>]+charset\\s*=\\s*[\"']?([A-Za-z0-9._-]+)", RegexOption.IGNORE_CASE)

    val LEGACY_KOREAN_CHARSET: Charset = runCatching { Charset.forName("MS949") }
        .getOrElse { Charset.forName("EUC-KR") }

    fun decode(
        bytes: ByteArray,
        contentTypeHeader: String? = null,
        fallbackCharset: Charset = LEGACY_KOREAN_CHARSET
    ): String {
        if (bytes.isEmpty()) return ""

        // 1. UTF-8 BOM (yeyak.dobongsiseol.or.kr AJAX responses prepend EF BB BF)
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }

        // 2. HTTP Content-Type charset parameter
        extractCharsetName(contentTypeHeader, HEADER_CHARSET_REGEX)?.let { cs ->
            return stripLeadingBom(String(bytes, cs))
        }

        // 3. HTML <meta charset=...> in ASCII head prefix
        val headAscii = String(bytes, 0, minOf(bytes.size, 4096), StandardCharsets.ISO_8859_1)
        extractCharsetName(headAscii, META_CHARSET_REGEX)?.let { cs ->
            return stripLeadingBom(String(bytes, cs))
        }

        // 4. Strict UTF-8 check when multi-byte sequences exist
        val hasHighBytes = bytes.any { (it.toInt() and 0x80) != 0 }
        if (!hasHighBytes || isStrictUtf8(bytes)) {
            return stripLeadingBom(String(bytes, StandardCharsets.UTF_8))
        }

        // 5. Fallback for unlabelled Korean EUC-KR/CP949 pages
        return stripLeadingBom(String(bytes, fallbackCharset))
    }

    fun stripLeadingBom(text: String): String =
        if (text.isNotEmpty() && text[0] == '\uFEFF') text.substring(1) else text

    private fun extractCharsetName(source: String?, regex: Regex): Charset? {
        if (source.isNullOrBlank()) return null
        val raw = regex.find(source)?.groupValues?.getOrNull(1)?.trim() ?: return null
        val normalized = when (raw.lowercase()) {
            "euc-kr", "euc_kr", "ks_c_5601-1987", "cp949", "ms949", "x-windows-949" -> "MS949"
            "utf8", "utf-8" -> "UTF-8"
            else -> raw
        }
        return runCatching { Charset.forName(normalized) }.getOrNull()
    }

    private fun isStrictUtf8(bytes: ByteArray): Boolean {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return runCatching {
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        }.getOrDefault(false)
    }
}
