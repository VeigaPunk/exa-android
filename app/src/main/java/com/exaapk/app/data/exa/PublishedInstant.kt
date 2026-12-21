package com.exaapk.app.data.exa

import com.exaapk.app.core.DiscoverItem
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Accepts the timestamp, offset timestamp, and date-only forms Exa returns. */
internal fun publishedInstant(value: String?): Instant? {
    if (value.isNullOrBlank()) return null
    return runCatching { Instant.parse(value) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
        ?: runCatching { LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant() }.getOrNull()
}

/** Newest first, undated stories last. Each date is parsed once rather than once per comparison. */
internal fun List<DiscoverItem>.newestFirst(): List<DiscoverItem> =
    map { it to (publishedInstant(it.publishedDate) ?: Instant.MIN) }
        .sortedByDescending { (_, published) -> published }
        .map { (item, _) -> item }
