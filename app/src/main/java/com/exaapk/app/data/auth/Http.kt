package com.exaapk.app.data.auth

import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** Status, body text and `Location` header of a finished exchange. */
internal class HttpResult(val code: Int, val body: String, val location: String?)

/**
 * Sends [request] and reads the whole (small) body off the main thread. Cancelling the caller
 * cancels the call. Throws [IOException] on transport failure.
 */
internal suspend fun OkHttpClient.send(request: Request): HttpResult = withContext(Dispatchers.IO) {
    newCall(request).await().use { response ->
        HttpResult(response.code, response.body.string(), response.header("Location"))
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, value, _ -> value.close() }
            }
        },
    )
}
