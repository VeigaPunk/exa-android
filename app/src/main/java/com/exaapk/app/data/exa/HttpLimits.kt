package com.exaapk.app.data.exa

import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource

/** Largest streamed event, response line or non-streamed body the app will buffer from Exa. */
internal const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024

/** Raised when Exa's response grows past [MAX_RESPONSE_BYTES]; callers turn it into a server error. */
internal class ResponseTooLargeException : Exception("Response exceeded the size limit.")

/**
 * Reads one line, refusing to buffer more than [MAX_RESPONSE_BYTES] before its newline.
 * Returns null at the end of the stream.
 */
internal fun BufferedSource.readCappedLine(): String? {
    val limit = MAX_RESPONSE_BYTES + 1
    val newline = indexOf('\n'.code.toByte(), 0, limit)
    if (newline == -1L) {
        if (buffer.size > MAX_RESPONSE_BYTES) throw ResponseTooLargeException()
        return if (buffer.size == 0L) null else readUtf8Line()
    }
    return readUtf8Line()
}

/** The whole body as text, refusing to buffer more than [MAX_RESPONSE_BYTES]. */
internal fun ResponseBody.readTextCapped(): String {
    val bytes = Buffer()
    source().use { source ->
        while (true) {
            val read = source.read(bytes, 8192)
            if (read == -1L) break
            if (bytes.size > MAX_RESPONSE_BYTES) throw ResponseTooLargeException()
        }
    }
    val charset = contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    return bytes.readString(charset)
}
