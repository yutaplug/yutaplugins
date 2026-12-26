package com.github.yutaplug.fixes.logs

import java.util.regex.Pattern

/**
 * Blanks out what a log mustn't carry when it leaves the phone: login tokens, passwords and keys, email addresses,
 * the parameters of links (signed attachment links and upload ids live there) and IP addresses. Messages, names and
 * everything else stay as they are.
 */
internal object LogSecrets {
    /** One kind of secret: where it is, and what goes in its place ([keepPrefix] keeps the match's first group). */
    private class Mask(regex: String, val placeholder: String, val keepPrefix: Boolean = false, val applies: (String) -> Boolean = { true }) {
        val pattern: Pattern = Pattern.compile(regex)
    }

    private const val NAMES =
        "authorization|proxy-authorization|cookie|set-cookie|x-super-properties|x-fingerprint|x-captcha-key|" +
            "x-captcha-rqtoken|token|access_token|refresh_token|password|new_password|ticket|captcha_key|secret"

    private val masks = listOf(
        // A labelled secret, as a header ("Authorization: Bot xyz"), JSON ("token":"xyz") or a parameter (token=xyz).
        Mask("(?i)(\"?\\b(?:$NAMES)\\b\"?\\s*[=:]\\s*\"?(?:(?:bearer|bot|basic)\\s+)?)[^\\s\",;}&]+", "‹hidden›", keepPrefix = true),
        // A call's transport key, a list of bytes ("secret_key":[12,236,...]). Its end is missing when the line was cut short.
        Mask("(?i)(\"?\\bsecret_?key\"?\\s*[=:]\\s*)\\[[\\d, -]*\\]?", "‹hidden›", keepPrefix = true),
        // A bare account token (three dot-separated base64url parts) or an old two-factor one.
        Mask("(?<![A-Za-z0-9_-])(?:mfa\\.[A-Za-z0-9_-]{20,}|[A-Za-z0-9_-]{23,28}\\.[A-Za-z0-9_-]{6,7}\\.[A-Za-z0-9_-]{27,})(?![A-Za-z0-9_-])", "‹token›"),
        // Everything after a link's "?".
        Mask("(?i)((?:https?|wss?)://[^\\s?#\"'<>]+)\\?[^\\s\"'<>]*", "?‹parameters›", keepPrefix = true),
        Mask("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}", "‹email›"),
        Mask("(?<![\\w.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\w.])", "‹ip›", applies = { isIpv4(it) }),
        Mask("(?<![\\w:])[0-9A-Fa-f:]*:[0-9A-Fa-f:]*:[0-9A-Fa-f:]*(?![\\w:])", "‹ip›", applies = { isIpv6(it) }),
    )

    /** [text] with every secret blanked out. */
    fun hide(text: String): String {
        var result = text
        for (mask in masks) result = apply(mask, result)
        return result
    }

    private fun apply(mask: Mask, text: String): String {
        val matcher = mask.pattern.matcher(text)
        if (!matcher.find()) return text
        val built = StringBuilder(text.length)
        var from = 0
        do {
            if (!mask.applies(matcher.group())) continue
            built.append(text, from, matcher.start())
            if (mask.keepPrefix) built.append(matcher.group(1))
            built.append(mask.placeholder)
            from = matcher.end()
        } while (matcher.find())
        return built.append(text, from, text.length).toString()
    }

    /** Four numbers up to 255, other than this phone itself (127.*) and 0.0.0.0. Versions like 1.2.345.6 aren't. */
    private fun isIpv4(found: String): Boolean {
        val parts = found.split('.')
        var total = 0
        for (part in parts) {
            val number = part.toIntOrNull() ?: return false
            if (number > 255) return false
            total += number
        }
        return total > 0 && parts[0] != "127"
    }

    /**
     * Eight groups, or fewer joined by one "::", each of up to four hex digits with a digit somewhere: not clock times
     * (12:34:56), C++/Kotlin "::" or this phone's own ::1.
     */
    private fun isIpv6(found: String): Boolean {
        val compressed = found.indexOf("::")
        if (compressed >= 0 && found.indexOf("::", compressed + 1) >= 0) return false
        val groups = found.split(':').filter { it.isNotEmpty() }
        if (groups.isEmpty() || groups.size > 8) return false
        if (compressed < 0 && groups.size != 8) return false
        var hasDigit = false
        for (group in groups) {
            if (group.length > 4) return false
            for (c in group) if (c >= '0' && c <= '9') hasDigit = true
        }
        if (!hasDigit) return false
        return found != "::1" && groups.size >= 2
    }
}
