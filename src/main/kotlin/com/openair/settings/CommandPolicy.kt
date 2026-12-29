package com.openair.settings

enum class CommandDecision {
    ALLOW,
    BLOCK,
    ASK,
}

/**
 * Evaluates shell command permission rules with blocked-over-allowed precedence
 * and safe handling of shell substitutions, redirections, and variable assignments.
 */
object CommandPolicy {
    private val leadingEnvAssignment = Regex("^[A-Za-z_][A-Za-z0-9_]*=")

    fun evaluate(
        command: String?,
        allowedPatterns: List<String>,
        blockedPatterns: List<String>,
    ): CommandDecision {
        val trimmed = command?.trim().orEmpty()
        if (trimmed.isEmpty()) return CommandDecision.ASK

        // Blocked rules always win, even when shell metacharacters are present.
        if (blockedPatterns.any { matchesPattern(trimmed, it) }) {
            return CommandDecision.BLOCK
        }

        if (hasUnsafeShellSyntax(trimmed)) {
            return CommandDecision.ASK
        }

        if (allowedPatterns.any { matchesPattern(trimmed, it) }) {
            return CommandDecision.ALLOW
        }

        return CommandDecision.ASK
    }

    fun hasUnsafeShellSyntax(command: String): Boolean {
        val trimmed = command.trim()
        if (leadingEnvAssignment.containsMatchIn(trimmed)) return true
        if (trimmed.contains("\n") || trimmed.contains("\r")) return true
        if (trimmed.contains("$(") || trimmed.contains('`')) return true
        if (trimmed.contains("&&") || trimmed.contains("||")) return true
        if (trimmed.contains('|') || trimmed.contains(';')) return true
        if (trimmed.contains('>') || trimmed.contains('<')) return true
        return false
    }

    fun matchesPattern(command: String, rawPattern: String): Boolean {
        val pattern = rawPattern.trim()
        if (pattern.isEmpty()) return false
        val regexBody = buildRegexBody(pattern)
        val exactRegex = Regex("^$regexBody$")
        if (exactRegex.matches(command)) return true

        // Allow patterns without trailing '*' to match with extra arguments (e.g. "cmake --build" matches "cmake --build build").
        if (!pattern.endsWith("*")) {
            val prefixRegex = Regex("^$regexBody\\s+.*$")
            if (prefixRegex.matches(command)) return true
        }
        return false
    }

    private fun buildRegexBody(pattern: String): String {
        val sb = StringBuilder()
        var literal = StringBuilder()
        fun flushLiteral() {
            if (literal.isNotEmpty()) {
                sb.append(Regex.escape(literal.toString()))
                literal = StringBuilder()
            }
        }
        for (ch in pattern) {
            when (ch) {
                '*' -> {
                    flushLiteral()
                    sb.append(".*")
                }
                '?' -> {
                    flushLiteral()
                    sb.append('.')
                }
                else -> literal.append(ch)
            }
        }
        flushLiteral()
        return sb.toString()
    }
}
