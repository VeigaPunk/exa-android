package com.exaapk.app.ui.thread

import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.ui.graphics.toArgb
import androidx.core.net.toUri
import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.Turn
import com.exaapk.app.ui.theme.ExaColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Opens a web [url] in a Custom Tab themed like the app; falls back to any app that can view it.
 * Any other link is ignored (and counts as handled): answers and sources come from web pages, and
 * a `file:` link would crash the app while other schemes jump into apps behind arbitrary text.
 * Returns false when nothing on the device can open the web link.
 */
internal fun openLink(context: Context, url: String, colors: ExaColors): Boolean {
    if (!isWebLink(url)) return true
    val uri = runCatching { url.trim().toUri() }.getOrNull() ?: return false
    val toolbar = CustomTabColorSchemeParams.Builder()
        .setToolbarColor(colors.background.toArgb())
        .setNavigationBarColor(colors.background.toArgb())
        .build()
    val intent = CustomTabsIntent.Builder()
        .setShowTitle(true)
        .setColorScheme(if (colors.isDark) CustomTabsIntent.COLOR_SCHEME_DARK else CustomTabsIntent.COLOR_SCHEME_LIGHT)
        .setDefaultColorSchemeParams(toolbar)
        .build()
    // RuntimeException rather than ActivityNotFoundException alone: a browser that refuses the intent
    // throws SecurityException, and a tap must never crash the app.
    try {
        intent.launchUrl(context, uri)
        return true
    } catch (_: RuntimeException) {
        // No usable Custom Tabs browser: try a plain VIEW intent below.
    }
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: RuntimeException) {
        false
    }
}

/** True for an http or https URL with a host: the only links the app opens. */
internal fun isWebLink(url: String): Boolean {
    val value = url.trim()
    val scheme = value.substringBefore(':', missingDelimiterValue = "")
    if (!scheme.equals("http", ignoreCase = true) && !scheme.equals("https", ignoreCase = true)) return false
    val rest = value.substring(scheme.length + 1)
    if (!rest.startsWith("//")) return false
    val authority = rest.substring(2).takeWhile { it != '/' && it != '?' && it != '#' }
    return authority.substringAfterLast('@').substringBefore(':').isNotBlank()
}

/** Offers [text] to other apps. False when it is too long to hand over (an intent carries about 500,000 characters). */
internal fun shareText(context: Context, subject: String, text: String): Boolean {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, text)
    return try {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: RuntimeException) {
        false
    }
}

/** Answer (citation markers kept) followed by the numbered source list the markers refer to. */
internal fun Turn.copyableText(): String = buildString {
    append(answer.trim())
    if (sources.isNotEmpty()) {
        append("\n\nSources:")
        sources.forEachIndexed { index, source ->
            append("\n[").append(index + 1).append("] ")
            if (source.title.isNotBlank()) append(source.title.trim()).append(" — ")
            append(source.url)
        }
    }
}

/** Question, then [copyableText]. */
internal fun Turn.shareableText(): String = query.trim() + "\n\n" + copyableText()

internal fun SearchThread.shareableText(): String =
    turns.filter { it.answer.isNotBlank() }.joinToString("\n\n———\n\n") { it.shareableText() }

private val ShortDate: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

/** "Mar 4, 2025" for an ISO date or date-time such as `2025-03-04T10:00:00.000Z`; null when unparseable. */
internal fun formatPublishedDate(value: String?): String? {
    if (value.isNullOrBlank() || value.length < 10) return null
    return runCatching { LocalDate.parse(value.substring(0, 10)).format(ShortDate) }.getOrNull()
}
