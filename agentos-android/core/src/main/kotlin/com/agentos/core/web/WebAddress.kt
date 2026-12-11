package com.agentos.core.web

import java.net.URLEncoder

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — turns what a person said or typed into a URL for
 * AgentOS's browser. Works for any site without a hand-made list:
 *
 * - A URL with a scheme is kept as it is ("http://…" too; the browser's own gate warns first).
 * - A domain gets HTTPS: "bbc.com", "amazon dot in", "news.ycombinator.com/item?id=1".
 * - Anything else is a site *name* ("wikipedia", "the IRCTC site"), sent to DuckDuckGo's
 *   first-result redirect (`\name`), which lands on the site itself.
 */
object WebAddress {
    const val SEARCH_BASE = "https://duckduckgo.com/"

    private val SCHEME = Regex("""^[a-z][a-z0-9+.-]*://""", RegexOption.IGNORE_CASE)
    // labels.tld[:port][/path] — the TLD is letters only, so "3.5" or "v1.2" never count.
    private val DOMAIN = Regex("""^(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,24}(?::\d{1,5})?(?:[/?#]\S*)?$""", RegexOption.IGNORE_CASE)
    private val LEADING_FILLER = Regex("""(?i)^(?:the\s+)?(?:official\s+)?""")
    private val TRAILING_FILLER = Regex("""(?i)(?:^|\s+)(?:official\s+)?(?:web\s*site|site|web\s*page|home\s*page|page)$""")

    /** A browser URL for [raw]; null when nothing usable is left. */
    fun resolve(raw: String): String? {
        val spoken = normalizeSpoken(raw)
        if (spoken.isEmpty()) return null
        if (SCHEME.containsMatchIn(spoken)) return spoken
        if (!spoken.contains(' ') && DOMAIN.matches(spoken)) {
            val cut = spoken.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) spoken.length else it }
            return "https://" + spoken.substring(0, cut).lowercase() + spoken.substring(cut)
        }
        val name = spoken.replace(LEADING_FILLER, "").replace(TRAILING_FILLER, "").trim()
        if (name.isEmpty()) return null
        return SEARCH_BASE + "?q=" + encode("\\" + name)
    }

    /** What the address bar loads for typed text: an address when it is one, otherwise a search. */
    fun resolveTyped(typed: String): String? {
        val t = typed.trim()
        if (t.isEmpty()) return null
        val resolved = resolve(t)
        return if (resolved == null || resolved.startsWith(SEARCH_BASE + "?q=%5C")) searchUrl(t) else resolved
    }

    /** DuckDuckGo's results page for [query]. */
    fun searchUrl(query: String): String = SEARCH_BASE + "?q=" + encode(query.trim())

    /** True for a plain-HTTP address (the browser asks before loading these). */
    fun isPlainHttp(url: String): Boolean = url.trim().startsWith("http://", ignoreCase = true)

    /** The host of [url], lower case, without "www."; null when there isn't one. */
    fun hostOf(url: String): String? {
        val afterScheme = url.substringAfter("://", "")
        if (afterScheme.isEmpty()) return null
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfter('@').substringBefore(':').lowercase()
        return host.removePrefix("www.").ifEmpty { null }
    }

    /** "bbc.com", "Wikipedia", "duckduckgo search" — a short name for the address bar and replies. */
    fun displayName(url: String): String {
        if (url.startsWith(SEARCH_BASE, ignoreCase = true)) return "DuckDuckGo"
        return hostOf(url) ?: url
    }

    /** "amazon dot in" → "amazon.in", "HTTPS colon slash slash x" → "https://x"; trims filler punctuation. */
    internal fun normalizeSpoken(raw: String): String {
        var t = raw.trim().trim('"', '\'', '“', '”').trimEnd('.', '!', '?', ',').trim()
        t = t.replace(Regex("""(?i)\s*\bcolon\s+slash\s+slash\s*"""), "://")
        t = t.replace(Regex("""(?i)\s+dot\s+"""), ".")
        t = t.replace(Regex("""(?i)\s+slash\s+"""), "/")
        t = t.replace(Regex("""\s*\.\s*"""), ".")
        return t.replace(Regex("""\s+"""), " ").trim()
    }

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")
}
