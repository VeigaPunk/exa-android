package com.exaapk.app.ui.thread

import com.exaapk.app.data.exa.CitationMarkers

/**
 * Citation links in answer Markdown. [linkify] rewrites every valid marker (see [CitationMarkers])
 * into one Markdown link per number, `[n](exa-citation:n)`, so the renderer can draw it as a
 * citation pill and route its tap to the source.
 */
internal object Citations {
    const val SCHEME = "exa-citation:"

    /** Citation number encoded in a link destination produced by [linkify], or null for any other link. */
    fun numberOf(destination: String): Int? =
        if (destination.startsWith(SCHEME)) destination.substring(SCHEME.length).toIntOrNull() else null

    fun linkify(markdown: String, sourceCount: Int) = CitationMarkers.rewrite(markdown, sourceCount) { n -> "[$n]($SCHEME$n)" }
}
