/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import java.util.concurrent.CancellationException

/**
 * A news for the retellings whose picture is not taken from the site: in an HTML5 animation ([HtmlActivity]) and through the
 * Clips ([StudioActivity]). Gemini opens the link by itself; what it cannot open is read by the phone ([NewsPage]).
 */
internal object NewsRetell {
    /** A text shorter than this tells nothing. */
    private const val MIN = 250
    /** A pasted article: links inside it are only its words. */
    private const val ARTICLE = 700
    private const val MAX = 12_000
    /** What Gemini answers when there is no article behind the link. */
    const val NONE = "НЕТ СТАТЬИ"

    private val LINK = Regex("https?://[^\\s<>\"«»]+", RegexOption.IGNORE_CASE)
    private val VIDEO = Regex("^https?://([a-z0-9-]+\\.)*(youtube\\.com|youtu\\.be|instagram\\.com)([/?#]|$)", RegexOption.IGNORE_CASE)

    /** The link to a page in [s]; null — none, or only links to videos. */
    fun link(s: String?): String? = LINK.findAll(s.orEmpty()).map { it.value.trimEnd('.', ',', ';', ':', '!', ')', ']', '…', '\'') }.firstOrNull { !VIDEO.containsMatchIn(it) }

    /** Is [s] the address of the news and not its text? */
    fun isLink(s: String): Boolean = LINK.matches(s.trim())

    /** What the author typed or shared: a pasted article as it is, else the link; null — neither. */
    fun source(s: String?): String? {
        val x = s.orEmpty().trim()
        if (x.length >= ARTICLE) return x.take(MAX)
        return link(x) ?: x.takeIf { it.length >= MIN && !LINK.containsMatchIn(it) }
    }

    /** A short name of the [source] for the journal and the list. */
    fun name(source: String): String = source.lineSequence().first { it.isNotBlank() }.trim().take(200)

    /** Does [answer] say that there was no article behind the link? */
    fun none(answer: String): Boolean = answer.trim().trimStart('«', '"', '*').startsWith(NONE, ignoreCase = true)

    private class NotRead : RuntimeException("Gemini did not open the link")

    /**
     * The facts of the news at [source]. A pasted text comes back as it is unless its [gist] is wanted. [models] are asked in
     * turn, [check] throws when the work was stopped. Worker thread.
     */
    fun read(source: String, lang: String, gist: Boolean, models: List<String>, task: String, check: () -> Unit, say: (String) -> Unit, log: (String) -> Unit): String {
        if (!isLink(source)) return if (gist) ask(source, lang, models, task, check, say, log) else source
        say(t("Читаю новость…", "Reading the news…"))
        val url = NewsPage.follow(source)
        check()
        if (url != source) log("the link leads to $url")
        // posts of X are not opened by Gemini
        var text = NewsPage.post(url)
        if (text != null) log("a post: ${text.length} chars")
        else try {
            return ask(url, lang, models, task, check, say, log)
        } catch (e: NotRead) {
            log("Gemini did not open $url")
            say(t("Gemini не открыл ссылку, читаю страницу сам…", "Gemini did not open the link, reading the page here…"))
            text = NewsPage.text(url, say)
            log("the page read by the phone: ${text.length} chars")
        }
        check()
        return if (gist) ask(text!!.take(MAX), lang, models, task, check, say, log) else text!!.take(MAX)
    }

    private fun ask(source: String, lang: String, models: List<String>, task: String, check: () -> Unit, say: (String) -> Unit, log: (String) -> Unit): String {
        val link = isLink(source)
        var last: Exception? = null
        for (m in models) {
            check()
            say(if (link) t("Gemini открывает ссылку и читает новость…", "Gemini opens the link and reads the news…") else t("Gemini выписывает суть новости…", "Gemini writes the point of the news…"))
            try {
                val r = Llm.complete(Provider.GEMINI, m, "You retell news precisely.", HtmlRetell.newsGist(source, lang), maxTokens = 6000, task = task, pid = "studio",
                    media = MediaOpts(thinkingLevel = "low", web = link), neighbours = false)
                // without the page open its words would be made up; another model would not open it either
                if (link && (r.opened != true || none(r.text))) throw NotRead()
                val s = r.text.trim()
                log("the news by $m: ${s.length} chars")
                if (s.length > 80) return s
                last = LlmException(t("Gemini не пересказал новость", "Gemini did not retell the news"))
            } catch (e: LlmException) {
                log("the news by $m: HTTP ${e.code}: ${e.message}")
                if (e.code !in listOf(0, 404, 429, 500, 502, 503, 504)) throw e
                last = e
            } catch (e: java.io.IOException) {
                log("the news by $m: ${e.javaClass.simpleName}: ${e.message}")
                last = e
            }
        }
        check()
        throw last ?: CancellationException()
    }
}
