package com.exaapk.app.ui.library

import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.TurnStatus
import com.exaapk.app.ui.home.localDate
import com.exaapk.app.ui.home.relativeTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class RecencyGroup(val label: String) {
    TODAY("Today"),
    YESTERDAY("Yesterday"),
    PREVIOUS_7_DAYS("Previous 7 days"),
    OLDER("Older"),
}

/** Calendar-day bucket of [epochMillis] relative to [nowMillis] in [zone]. */
fun recencyGroup(epochMillis: Long, nowMillis: Long, zone: ZoneId): RecencyGroup =
    when (ChronoUnit.DAYS.between(localDate(epochMillis, zone), localDate(nowMillis, zone))) {
        in Long.MIN_VALUE..0L -> RecencyGroup.TODAY
        1L -> RecencyGroup.YESTERDAY
        in 2L..7L -> RecencyGroup.PREVIOUS_7_DAYS
        else -> RecencyGroup.OLDER
    }

data class LibraryRow(
    val id: String,
    val title: String,
    /** One line of plain text: the latest answer without Markdown or citation markers, or where a search found its text. */
    val preview: String,
    val timeLabel: String,
    val sourceCount: Int,
    /** The thread's last turn is still being answered. */
    val streaming: Boolean,
)

data class LibrarySection(val group: RecencyGroup, val rows: List<LibraryRow>)

data class LibraryUiState(
    val sections: List<LibrarySection> = emptyList(),
    /** No saved threads at all (as opposed to none matching the search). */
    val empty: Boolean = true,
    /** False until the first grouping finishes, so neither empty state flashes on entry. */
    val loaded: Boolean = true,
) {
    val noMatches: Boolean get() = loaded && !empty && sections.isEmpty()
}

/**
 * The parts of a row that depend only on the thread, so they can be cached per thread;
 * [searchText] is the lower-cased title and questions the search field matches against first.
 */
internal class RowContent(
    val title: String,
    val preview: String,
    val sourceCount: Int,
    val streaming: Boolean,
    val searchText: String,
    private val answers: List<String>,
) {
    private val plainAnswers = arrayOfNulls<String>(answers.size)

    /** The text around [needle] in the newest answer that has it, or null. */
    fun excerpt(needle: String): String? {
        val firstWord = needle.substringBefore(' ')
        for (i in answers.indices.reversed()) {
            // Markdown is only taken out of answers that can match, and once for each.
            if (!answers[i].contains(firstWord, ignoreCase = true)) continue
            val text = plainAnswers[i] ?: plainText(answers[i], keepCode = true).also { plainAnswers[i] = it }
            val at = text.indexOf(needle, ignoreCase = true)
            if (at >= 0) return text.excerptAt(at, needle.length)
        }
        return null
    }
}

/** Starts a little before [at], at a word, so a one-line preview still shows the match. */
private fun String.excerptAt(at: Int, length: Int): String {
    val from = if (at <= EXCERPT_LEAD) 0 else indexOf(' ', at - EXCERPT_LEAD).let { if (it in 0 until at) it + 1 else at }
    val to = minOf(this.length, at + length + EXCERPT_TAIL)
    return (if (from > 0) "…" else "") + substring(from, to).trimEnd() + if (to < this.length) "…" else ""
}

internal fun rowContent(thread: SearchThread): RowContent {
    val last = thread.turns.lastOrNull()
    val title = thread.title.ifBlank { thread.turns.firstOrNull()?.query.orEmpty() }.trim()
    val streaming = last?.status == TurnStatus.STREAMING
    val preview = when {
        last == null -> ""
        last.answer.isNotBlank() -> answerPreview(last.answer)
        streaming -> last.statusMessage ?: "Searching…"
        last.status == TurnStatus.FAILED -> last.error ?: "The answer couldn't be finished."
        else -> thread.turns.lastOrNull { it.answer.isNotBlank() }?.let { answerPreview(it.answer) }.orEmpty()
    }
    val sourceCount = thread.turns.flatMap { turn -> turn.sources.map { it.url } }.distinct().size
    val searchText = buildString {
        append(title.lowercase())
        thread.turns.forEach { append('\n').append(it.query.lowercase()) }
    }
    return RowContent(title, preview, sourceCount, streaming, searchText, thread.turns.map { it.answer })
}

/** Groups [threads] (filtered by [query] over titles, questions and answers) into recency sections, newest first. */
internal fun buildLibrary(
    threads: List<SearchThread>,
    query: String,
    nowMillis: Long,
    zone: ZoneId,
    content: (SearchThread) -> RowContent = ::rowContent,
): LibraryUiState {
    val needle = Whitespace.replace(query, " ").trim().lowercase()
    val sections = threads
        .sortedByDescending { it.updatedAt }
        .mapNotNull { thread ->
            val c = content(thread)
            val preview = if (needle.isEmpty() || needle in c.searchText) c.preview else c.excerpt(needle) ?: return@mapNotNull null
            recencyGroup(thread.updatedAt, nowMillis, zone) to LibraryRow(
                id = thread.id,
                title = c.title,
                preview = preview,
                timeLabel = relativeTime(thread.updatedAt, nowMillis, zone),
                sourceCount = c.sourceCount,
                streaming = c.streaming,
            )
        }
        .groupBy({ it.first }, { it.second })
        .toSortedMap()
        .map { (group, rows) -> LibrarySection(group, rows) }
    return LibraryUiState(sections = sections, empty = threads.isEmpty())
}

private val FencedCode = Regex("```[\\s\\S]*?(?:```|$)")
private val Image = Regex("!\\[[^\\]]*]\\([^)]*\\)")
private val LinkedCitation = Regex("\\s*\\[\\^?\\d+]\\([^)]*\\)")
private val Link = Regex("\\[([^\\]]+)]\\([^)]*\\)")
private val Citation = Regex("\\s*\\[\\^?\\d+(?:\\s*[,–-]\\s*\\^?\\d+)*]")
private val BracketCitation = Regex("\\s*【[^】]*】")
private val Html = Regex("<[^>]+>")
private val HorizontalRule = Regex("(?m)^\\s*(?:[-*_]\\s*){3,}$")
private val TableRule = Regex("(?m)^\\s*\\|?\\s*:?-{3,}:?\\s*(?:\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*$")
private val LinePrefix = Regex("(?m)^\\s*(?:#{1,6}\\s+|>\\s?|[-*+]\\s+|\\d+[.)]\\s+)+")
private val StrongOrStrike = Regex("(\\*\\*|__|~~)(.+?)\\1")
private val Emphasis = Regex("(?<![\\w*])[*_](?=\\S)(.+?)(?<=\\S)[*_](?![\\w*])")
private val Whitespace = Regex("\\s+")

private val FenceLine = Regex("(?m)^\\s*(?:```|~~~).*$")

private const val EXCERPT_LEAD = 16
private const val EXCERPT_TAIL = 200

/** How much of a long answer is enough for a preview, unless Markdown removal leaves too little of it. */
private const val PREVIEW_SOURCE_CHARS = 4_000

/**
 * Plain one-line preview of a Markdown answer: code blocks, images, citation markers
 * (`[1]`, `[1, 2]`, `[^3]`, `[1](url)`, `【1】`), headings, quotes, list markers, tables and
 * emphasis are removed; link text is kept; whitespace collapses. Capped at [maxLength] chars.
 */
fun answerPreview(markdown: String, maxLength: Int = 280): String {
    // Cut at a line end, so no line loses its markup half-way; a fence cut open is removed to its end either way.
    val cut = if (markdown.length > PREVIEW_SOURCE_CHARS) markdown.lastIndexOf('\n', PREVIEW_SOURCE_CHARS) else -1
    val text = cut.takeIf { it > 0 }?.let { plainText(markdown.substring(0, it)) }?.takeIf { it.length > maxLength }
        ?: plainText(markdown)
    return if (text.length <= maxLength) text else text.take(maxLength).trimEnd() + "…"
}

private fun plainText(markdown: String, keepCode: Boolean = false): String {
    var text = markdown
    text = (if (keepCode) FenceLine else FencedCode).replace(text, " ")
    text = Image.replace(text, "")
    text = LinkedCitation.replace(text, "")
    text = Link.replace(text, "$1")
    text = Citation.replace(text, "")
    text = BracketCitation.replace(text, "")
    text = Html.replace(text, "")
    text = HorizontalRule.replace(text, " ")
    text = TableRule.replace(text, " ")
    text = LinePrefix.replace(text, "")
    text = text.replace('|', ' ').replace("`", "")
    text = StrongOrStrike.replace(text, "$2")
    text = Emphasis.replace(text, "$1")
    return Whitespace.replace(text, " ").trim()
}
