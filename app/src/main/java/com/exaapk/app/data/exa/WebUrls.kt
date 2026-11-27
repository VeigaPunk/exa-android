package com.exaapk.app.data.exa

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only web URLs are safe to hand to the browser. */
internal fun isWebUrl(url: String): Boolean = url.toHttpUrlOrNull() != null
