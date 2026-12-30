package com.notiflow.app.engine

import java.util.Locale

/**
 * Pure in-memory matcher for VIP Keyword & Sender Bypass (Smart Exceptions).
 *
 * Privacy & performance guarantees:
 * - Zero disk/log writes: notification text is evaluated transiently in RAM and immediately discarded.
 * - Zero Android framework coupling so all matching edge cases are 100% JVM unit-tested.
 * - Smart boundary handling for short ASCII tokens (<= 3 chars like "OTP", "Mom", "PIN", "HR")
 *   so "Mom" never false-matches "moment", "PIN" never false-matches "shopping", and "HR" never
 *   false-matches "three", while still matching "OTP: 1234", "OTP1234", "Mom ❤️", and "[HR]".
 */
object VipBypassMatcher {

    const val MAX_KEYWORDS_PER_RULE = 30
    const val MAX_KEYWORD_LENGTH = 60

    val SUGGESTED_KEYWORDS: List<String> = listOf(
        "OTP",
        "Verification code",
        "Urgent",
        "Emergency",
        "Mom",
        "Boss"
    )

    /**
     * Collapses line breaks, tabs, and repeated spaces into single spaces and trims ends.
     */
    fun normalizeWhitespace(raw: CharSequence): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var lastWasSpace = true
        for (i in 0 until raw.length) {
            val ch = raw[i]
            if (ch.isWhitespace()) {
                if (!lastWasSpace) {
                    sb.append(' ')
                    lastWasSpace = true
                }
            } else {
                sb.append(ch)
                lastWasSpace = false
            }
        }
        val len = sb.length
        if (len > 0 && sb[len - 1] == ' ') {
            sb.setLength(len - 1)
        }
        return sb.toString()
    }

    /**
     * Parses user-entered text (supporting single items or comma/semicolon/newline-separated lists).
     */
    fun parseInputKeywords(rawInput: String): List<String> {
        if (rawInput.isBlank()) return emptyList()
        val parts = rawInput.split(',', ';', '\n', '\r')
        return sanitizeKeywords(parts)
    }

    /**
     * Normalizes, trims, caps length, and case-insensitively deduplicates a keyword list while
     * preserving original user casing and insertion order.
     */
    fun sanitizeKeywords(keywords: Iterable<String>): List<String> {
        val seenLower = HashSet<String>()
        val result = ArrayList<String>()
        for (item in keywords) {
            val cleaned = normalizeWhitespace(item).take(MAX_KEYWORD_LENGTH).trim()
            if (cleaned.isEmpty()) continue
            val lower = cleaned.lowercase(Locale.ROOT)
            if (seenLower.add(lower)) {
                result.add(cleaned)
                if (result.size >= MAX_KEYWORDS_PER_RULE) break
            }
        }
        return result
    }

    /**
     * Serializes sanitized keywords using '\n' (safe because normalizeWhitespace strips newlines).
     */
    fun serializeForStorage(keywords: Iterable<String>): String =
        sanitizeKeywords(keywords).joinToString("\n")

    /**
     * Restores sanitized keywords from Room storage column.
     */
    fun deserializeFromStorage(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return sanitizeKeywords(raw.split('\n'))
    }

    /**
     * Evaluates purely in memory whether any transient notification text field (title, sender,
     * conversation title, message body, expanded big text, etc.) matches at least one configured
     * VIP keyword or sender name.
     */
    fun matchesAnyKeyword(
        bypassKeywords: List<String>,
        notificationTextFields: Iterable<CharSequence>
    ): Boolean {
        if (bypassKeywords.isEmpty()) return false

        val normalizedFieldsLower = ArrayList<String>(8)
        for (field in notificationTextFields) {
            val normalized = normalizeWhitespace(field)
            if (normalized.isNotEmpty()) {
                normalizedFieldsLower.add(normalized.lowercase(Locale.ROOT))
            }
        }
        if (normalizedFieldsLower.isEmpty()) return false

        for (rawKeyword in bypassKeywords) {
            val keywordLower = normalizeWhitespace(rawKeyword).lowercase(Locale.ROOT)
            if (keywordLower.isEmpty()) continue

            for (fieldLower in normalizedFieldsLower) {
                if (containsSmartMatch(fieldLower, keywordLower)) {
                    return true
                }
            }
        }
        return false
    }

    private fun containsSmartMatch(textLower: String, keywordLower: String): Boolean {
        val kwLen = keywordLower.length
        if (kwLen > textLower.length) return false

        // Short pure-ASCII letter tokens (<= 3 chars, e.g., "otp", "mom", "pin", "hr", "dad"):
        // Require non-ASCII-letter boundaries so "mom" doesn't match "moment" and "pin" doesn't
        // match "shopping", while still matching "OTP1234", "OTP: 1234", "Mom ❤️", and "[HR]".
        if (kwLen <= 3 && isAllAsciiLetters(keywordLower)) {
            return containsWithBoundary(textLower, keywordLower) { ch -> ch !in 'a'..'z' }
        }

        // Short pure-ASCII digit tokens (<= 3 chars, e.g., "911", "112"):
        // Require non-digit boundaries so "911" doesn't match order "#89114".
        if (kwLen <= 3 && isAllAsciiDigits(keywordLower)) {
            return containsWithBoundary(textLower, keywordLower) { ch -> ch !in '0'..'9' }
        }

        // Longer keywords, multi-word phrases ("verification code"), @mentions, or Unicode scripts:
        return textLower.contains(keywordLower)
    }

    private inline fun containsWithBoundary(
        textLower: String,
        keywordLower: String,
        isBoundaryChar: (Char) -> Boolean
    ): Boolean {
        var searchFrom = 0
        val kwLen = keywordLower.length
        val textLen = textLower.length
        while (searchFrom <= textLen - kwLen) {
            val idx = textLower.indexOf(keywordLower, searchFrom)
            if (idx < 0) return false
            val beforeOk = idx == 0 || isBoundaryChar(textLower[idx - 1])
            val endIdx = idx + kwLen
            val afterOk = endIdx == textLen || isBoundaryChar(textLower[endIdx])
            if (beforeOk && afterOk) return true
            searchFrom = idx + 1
        }
        return false
    }

    private fun isAllAsciiLetters(s: String): Boolean {
        for (i in 0 until s.length) {
            if (s[i] !in 'a'..'z') return false
        }
        return s.isNotEmpty()
    }

    private fun isAllAsciiDigits(s: String): Boolean {
        for (i in 0 until s.length) {
            if (s[i] !in '0'..'9') return false
        }
        return s.isNotEmpty()
    }
}
