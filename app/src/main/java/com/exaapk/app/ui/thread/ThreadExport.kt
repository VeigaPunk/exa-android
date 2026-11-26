package com.exaapk.app.ui.thread

import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.Turn
import com.exaapk.app.core.TurnStatus

/** Export formats share one deterministic, title-derived safe filename. */
internal fun exportFileName(thread: SearchThread, extension: String): String {
    val name = thread.title.trim()
        .replace(Regex("[\u0000/\\\\:*?\"<>|]"), " - ")
        .replace(Regex("\\s+"), " ")
        .trim().take(60).trimEnd(' ', '.', '-')
    return name.ifBlank { "Exa thread" } + "." + extension
}

internal enum class ExportStyle { TITLE, QUESTION, BODY, SOURCE, NOTE }
internal data class ExportBlock(val text: String, val style: ExportStyle)
internal data class ExportParagraph(val blocks: List<ExportBlock>)

/**
 * A thread is titled after its first question (cut at 80 characters), so an export would open
 * with the same line twice. When that is the case the full question is the title and the first
 * turn gets no heading of its own.
 */
private fun SearchThread.titledByFirstQuestion(): Boolean {
    val question = turns.firstOrNull()?.query?.trim()?.replace(Regex("\\s+"), " ") ?: return false
    val shown = title.trim()
    return question == shown || (shown.endsWith('…') && question.startsWith(shown.dropLast(1)))
}

private fun SearchThread.exportTitle(): String =
    if (titledByFirstQuestion()) turns.first().query.trim() else title.trim()

/** Styled content shared with the PDF renderer, without flattening answer line breaks. */
internal fun exportParagraphs(thread: SearchThread): List<ExportParagraph> = buildList {
    val skipFirstHeading = thread.titledByFirstQuestion()
    add(ExportParagraph(listOf(ExportBlock(thread.exportTitle(), ExportStyle.TITLE))))
    thread.turns.forEachIndexed { turnIndex, turn ->
        if (turnIndex > 0 || !skipFirstHeading) add(ExportParagraph(listOf(ExportBlock(turn.query.trim(), ExportStyle.QUESTION))))
        val answer = turn.answer.trim()
        if (answer.isNotEmpty()) {
            markdownToPlainText(answer).split("\n\n").forEach { paragraph ->
                add(ExportParagraph(listOf(ExportBlock(paragraph, ExportStyle.BODY))))
            }
        } else {
            add(ExportParagraph(listOf(ExportBlock(turn.emptyAnswerNote(), ExportStyle.NOTE))))
        }
        if (turn.sources.isNotEmpty()) {
            add(ExportParagraph(listOf(ExportBlock("Sources", ExportStyle.SOURCE)) + turn.sources.mapIndexed { index, source ->
                val title = source.title.trim().ifBlank { source.url.trim() }
                ExportBlock("[${index + 1}] $title — ${source.url.trim()}", ExportStyle.SOURCE)
            }))
        }
    }
}

internal fun threadMarkdown(thread: SearchThread): String = buildString {
    val skipFirstHeading = thread.titledByFirstQuestion()
    append("# ").append(thread.exportTitle()).append('\n')
    thread.turns.forEachIndexed { turnIndex, turn ->
        if (turnIndex > 0 || !skipFirstHeading) append("\n## ").append(turn.query.trim()).append('\n')
        append('\n')
        val answer = turn.answer.trim()
        append(answer.ifEmpty { turn.emptyAnswerNote() }).append('\n')
        if (turn.sources.isNotEmpty()) {
            append("\nSources\n\n")
            turn.sources.forEachIndexed { index, source ->
                append(index + 1).append(". [").append(source.title.trim().ifBlank { source.url.trim() }).append("](")
                append(source.url.trim()).append(")\n")
            }
        }
    }
}

internal fun threadPlainText(thread: SearchThread): String =
    exportParagraphs(thread).joinToString("\n\n") { it.blocks.joinToString("\n") { block -> block.text } } + "\n"

private fun Turn.emptyAnswerNote(): String = when (status) {
    TurnStatus.FAILED -> "Answer failed." + error?.trim()?.takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty()
    TurnStatus.STOPPED -> "Answer stopped before completion."
    else -> "No answer was saved."
}

/** Markdown to readable text, retaining citation markers, table rows and code contents. */
internal fun markdownToPlainText(markdown: String): String {
    val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val out = StringBuilder()
    var fenced = false
    lines.forEach { line ->
        if (line.trimStart().startsWith("```") || line.trimStart().startsWith("~~~")) {
            fenced = !fenced
            return@forEach
        }
        if (!fenced && (tableDivider.matches(line) || horizontalRule.matches(line))) return@forEach
        var text = if (fenced) line else stripInlineMarkup(line)
        if (text.trimStart().startsWith('|') && !fenced) {
            val cells = text.trim().trim('|').split('|').map { it.trim() }
            text = "| " + cells.joinToString(" | ") + " |"
        }
        out.append(text.trimEnd()).append('\n')
    }
    return out.toString().replace(Regex("\n{3,}"), "\n\n").trim('\n')
}

private fun stripInlineMarkup(input: String): String {
    var text = input.replace(heading, "").replace(quote, "")
    text = bullet.replace(text) { match -> " ".repeat(match.groupValues[1].length) + "- " }
    text = text.replace(image) { match ->
        val alt = match.groupValues[1]
        if (alt.isEmpty()) "" else "$alt (${match.groupValues[2]})"
    }
    text = text.replace(link) { "${it.groupValues[1]} (${it.groupValues[2]})" }
    text = text.replace(inlineCode) { it.groupValues[2] }
    repeat(3) { text = emphasis.replace(text) { match -> match.groupValues[2].ifEmpty { match.groupValues[3] } } }
    return text
}

internal val TableDivider = Regex("^\\s*\\|?\\s*:?-{3,}:?\\s*(?:\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*$")
private val tableDivider = TableDivider
private val horizontalRule = Regex("^\\s*(?:[-*_]\\s*){3,}$")
private val image = Regex("!\\[([^\\]]*)]\\(([^)]+)\\)")
private val link = Regex("\\[([^\\]]+)]\\(([^)]+)\\)")
private val heading = Regex("^\\s{0,3}#{1,6}\\s+")
private val quote = Regex("^(\\s*)>\\s?")
private val bullet = Regex("^(\\s*)[-+*]\\s+")
private val inlineCode = Regex("(\\`+)\\s*(.*?)\\s*\\1")
private val emphasis = Regex("(\\*\\*|__|~~)(.*?)\\1|(?<![\\w*])[*_](?=\\S)(.*?)(?<=\\S)[*_](?!\\w)")
