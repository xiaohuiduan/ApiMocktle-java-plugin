package com.apimocktle.rule.parser

import com.apimocktle.rule.RuleKey
import com.apimocktle.rule.context.RuleContext
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

/**
 * Parser for regex-based rule expressions and placeholder resolution.
 *
 * ## Regex Matching
 * Matches element text against a regular expression pattern.
 * Expressions must start with `#regex:` prefix.
 *
 * ```
 * # Check if element contains "api"
 * #regex:.*api.*
 *
 * # Match URL pattern
 * #regex:/api/v\d+/.*
 *
 * # Capture groups for use in value expressions
 * #regex:reactor.core.publisher.Mono<(.*?)>
 * # Then use ${1} in the value to reference the captured group
 * ```
 *
 * ## Placeholder Resolution
 * Resolves `${n}` placeholders using captured regex groups.
 * When a regex filter matches and captures groups, the value expression
 * can reference them using `${1}`, `${2}`, etc.
 *
 * ```
 * # After #regex:reactor.core.publisher.Mono<(.*?)> matches
 * # The value ${1} will be replaced with the captured group
 * ```
 *
 * @see RuleParser for the parser interface
 */
class RegexParser : RuleParser {

    private val patternCache = ConcurrentHashMap<String, Pattern>()

    /** Patterns already reported via WARN, so each broken pattern warns once instead of per element. */
    private val warnedPatterns = ConcurrentHashMap<String, Boolean>()

    override fun canParse(expression: String): Boolean {
        return expression.startsWith(REGEX_PREFIX)
    }

    override suspend fun parse(expression: String, context: RuleContext, ruleKey: RuleKey<*>?): Any {
        if (ruleKey is RuleKey.BooleanKey) {
            return parseRegexAsFilter(expression, context)
        }

        if (ruleKey is RuleKey.StringKey) {
            val matchResult = parseRegexWithGroups(expression, context) ?: return ""
            return resolvePlaceholders(expression, matchResult)
        }

        return expression
    }

    private fun parseRegexAsFilter(expression: String, context: RuleContext): Boolean {
        val groups = parseRegexWithGroups(expression, context) ?: return false
        // Store captured groups in context so value expressions can resolve ${1}, ${2}, etc.
        context.regexGroups = groups
        return true
    }

    private fun parseRegexWithGroups(expression: String, context: RuleContext): List<String>? {
        val text = context.matchText ?: return null
        val pattern = expression.removePrefix(REGEX_PREFIX)
        if (pattern.isEmpty()) return null

        val compiledPattern = runCatching { getOrCompilePattern(pattern) }
            .onFailure { e ->
                // A malformed pattern in the user's rule config used to fail completely silently:
                // every evaluation returned null with no signal anywhere, so the rule looked
                // "not applicable" instead of "broken". Warn once per pattern so a typo is
                // discoverable in idea.log without flooding it on every evaluation.
                if (shouldWarnOnce(pattern)) {
                    LOG.warn("RegexParser: invalid regex pattern '$pattern' is ignored: ${e.message}")
                }
            }
            .getOrNull()
            ?: return null

        return runCatching {
            val matcher = compiledPattern.matcher(text)
            if (matcher.find()) {
                if (matcher.groupCount() > 0) {
                    (1..matcher.groupCount()).map { matcher.group(it) ?: "" }
                } else {
                    emptyList()
                }
            } else {
                // "No match" is a normal outcome (rule simply does not apply to this element),
                // not a fault — keep it at debug so it never reaches idea.log by default.
                LOG.debug("RegexParser: pattern '$pattern' did NOT match text '$text'")
                null
            }
        }.onFailure { e ->
            // Catastrophic backtracking (StackOverflowError) must not abort the whole export,
            // but it must not be swallowed without a trace either.
            if (shouldWarnOnce(pattern)) {
                LOG.warn("RegexParser: pattern '$pattern' failed to evaluate and was skipped", e)
            }
        }.getOrNull()
    }

    private fun resolvePlaceholders(text: String, groups: List<String>): String {
        if (groups.isEmpty()) return text

        return PLACEHOLDER_PATTERN.replace(text) { match ->
            val groupIndex = match.groupValues[1].toIntOrNull()
            if (groupIndex != null && groupIndex in 1..groups.size) {
                groups[groupIndex - 1]
            } else {
                match.value
            }
        }
    }

    internal fun getOrCompilePattern(pattern: String): Pattern {
        return patternCache.getOrPut(pattern) {
            Pattern.compile(pattern, Pattern.DOTALL)
        }
    }

    /**
     * Returns true the first time a given pattern is seen, false afterwards.
     *
     * Diagnostics for broken patterns must be emitted at most once per distinct pattern:
     * a bad rule inside a hot export loop would otherwise produce one WARN per element and
     * recreate the very log flood this class was just fixed for.
     */
    internal fun shouldWarnOnce(pattern: String): Boolean {
        return warnedPatterns.putIfAbsent(pattern, true) == null
    }

    companion object : com.apimocktle.logging.IdeaLog {
        private const val REGEX_PREFIX = "#regex:"
        private val PLACEHOLDER_PATTERN = Regex("\\$\\{(\\d+)}")
    }
}
