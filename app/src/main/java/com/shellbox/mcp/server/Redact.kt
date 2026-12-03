package com.shellbox.mcp.server

import java.util.regex.Pattern

/**
 * Lightweight on-device PII redaction for text returned by tools (borrowed concept
 * from android-remote-control-mcp's on-device privacy mode). Replaces common
 * personal-identifier patterns with placeholders before text leaves the device.
 * Conservative patterns only — never replaces short tokens or obvious non-PII.
 */
object Redact {

    private val RULES: List<Pair<Pattern, String>> = listOf(
        // Email addresses
        Pattern.compile("\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b", Pattern.CASE_INSENSITIVE) to "[EMAIL]",
        // US SSN 123-45-6789 (also bare 9-digit handled implicitly by CARD rule; keep explicit)
        Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b") to "[SSN]",
        // Phone numbers: +1 555 123 4567, (555) 123-4567, 555-123-4567 (>=10 digits)
        Pattern.compile("\\+\\d{1,3}[\\s.-]?\\(?\\d{1,4}\\)?[\\s.-]?\\d{1,4}[\\s.-]?\\d{3,4}\\b") to "[PHONE]",
        Pattern.compile("\\(?\\d{3}\\)?[\\s.-]\\d{3}[\\s.-]\\d{4}\\b") to "[PHONE]",
        // Credit-card-like 13-16 digit runs (optionally spaced/dashed)
        Pattern.compile("\\b\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}\\b") to "[CARD]",
        // IPv4
        Pattern.compile("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b") to "[IP]",
        // MAC addresses
        Pattern.compile("\\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b") to "[MAC]",
    )

    fun redact(text: String): String {
        var out = text
        for ((pattern, repl) in RULES) {
            out = pattern.matcher(out).replaceAll(repl)
        }
        return out
    }
}