package com.vdl.android.cloud

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response

/**
 * Keep cancellation attached until the response body has been consumed, not
 * merely until its headers arrive. Closing the call interrupts a blocked read.
 */
internal suspend fun <T> Call.consumeCancellable(consume: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                continuation.resumeWithException(error)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        if (!continuation.isActive) return
                        consume(it)
                    }
                    continuation.resume(result)
                } catch (error: Throwable) {
                    continuation.resumeWithException(error)
                }
            }
        })
    }
