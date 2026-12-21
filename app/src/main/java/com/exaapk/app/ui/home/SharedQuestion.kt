package com.exaapk.app.ui.home

import com.exaapk.app.ui.thread.isWebLink

/** Longest text taken from another app; a question is saved with the screen's state, which has to stay small. */
private const val MAX_SHARED_CHARS = 8_000

/**
 * Question for text shared from another app, or null when there is none. Browsers share a page as a
 * bare link with its title in [subject]; the title goes above the link so the question names the page.
 */
internal fun sharedQuestion(subject: CharSequence?, text: CharSequence?): String? {
    val title = subject?.trim()?.toString().orEmpty()
    val body = text?.trim()?.toString().orEmpty()
    val bareLink = isWebLink(body) && body.none { it.isWhitespace() }
    val question = when {
        body.isEmpty() -> title
        bareLink && title.isNotEmpty() -> "$title\n$body"
        else -> body
    }
    return question.take(MAX_SHARED_CHARS).ifEmpty { null }
}
