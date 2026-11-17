package com.vdl.android.cloud

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudHttpTest {
    @Test
    fun consumesAndClosesSuccessfulResponse() = runBlocking {
        val call = FakeCall()
        val body = TrackingBody()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            call.consumeCancellable { it.body!!.string() }
        }

        call.respond(body)

        assertEquals("video-data", result.await())
        assertTrue(body.closed)
        assertFalse(call.isCanceled())
    }

    @Test
    fun networkFailureReachesCaller() = runBlocking {
        val call = FakeCall()
        val expected = IOException("connection interrupted")
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { call.consumeCancellable { it.code } }
        }

        call.fail(expected)

        assertPropagatedIOException(expected, result.await().exceptionOrNull())
    }

    @Test
    fun responseReaderFailureStillClosesTheBody() = runBlocking {
        val call = FakeCall()
        val body = TrackingBody()
        val expected = IOException("truncated body")
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { call.consumeCancellable { throw expected } }
        }

        call.respond(body)

        assertPropagatedIOException(expected, result.await().exceptionOrNull())
        assertTrue(body.closed)
    }

    @Test
    fun cancellationBeforeHeadersCancelsTheNetworkCall() = runBlocking {
        val call = FakeCall()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            call.consumeCancellable { it.code }
        }

        result.cancel()
        result.join()

        assertTrue(call.isCanceled())
        assertTrue(result.isCancelled)
    }

    @Test
    fun lateResponseAfterCancellationIsClosedWithoutBeingConsumed() = runBlocking {
        val call = FakeCall()
        val body = TrackingBody()
        var consumed = false
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            call.consumeCancellable { consumed = true }
        }
        result.cancel()

        call.respond(body)
        result.join()

        assertFalse(consumed)
        assertTrue(body.closed)
    }

    @Test
    fun cancellationRemainsAttachedWhileBodyIsBeingRead() = runBlocking {
        val reading = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val call = FakeCall(onCancel = cancelled::countDown)
        val body = TrackingBody()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            call.consumeCancellable {
                reading.countDown()
                check(cancelled.await(5, TimeUnit.SECONDS)) { "Body read was not interrupted" }
                "late result"
            }
        }
        val callbackThread = thread(isDaemon = true) { call.respond(body) }
        assertTrue(reading.await(5, TimeUnit.SECONDS))

        result.cancel()
        result.join()
        callbackThread.join(5_000)

        assertTrue(call.isCanceled())
        assertFalse(callbackThread.isAlive)
        assertTrue(body.closed)
        assertTrue(result.isCancelled)
    }

    private fun assertPropagatedIOException(expected: IOException, actual: Throwable?) {
        assertTrue(actual is IOException)
        assertEquals(expected.message, actual?.message)
        // Coroutine stack-trace recovery can copy IOException and retain the
        // original as its cause. Verify the original failure survives either way.
        assertTrue(generateSequence(actual) { it.cause }.any { it === expected })
    }

    private class FakeCall(private val onCancel: () -> Unit = {}) : Call {
        private val request = Request.Builder().url("https://example.test/video").build()
        private lateinit var callback: Callback
        @Volatile private var cancelled = false

        override fun request(): Request = request
        override fun execute(): Response = error("The cloud client must not block with execute()")
        override fun enqueue(responseCallback: Callback) { callback = responseCallback }
        override fun cancel() { cancelled = true; onCancel() }
        override fun isExecuted(): Boolean = ::callback.isInitialized
        override fun isCanceled(): Boolean = cancelled
        override fun timeout(): Timeout = Timeout.NONE
        override fun clone(): Call = FakeCall(onCancel)

        fun respond(body: ResponseBody) {
            callback.onResponse(this, Response.Builder()
                .request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body).build())
        }

        fun fail(error: IOException) { callback.onFailure(this, error) }
    }

    private class TrackingBody : ResponseBody() {
        @Volatile var closed = false
        private val contents = Buffer().writeUtf8("video-data")
        private val stream = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = contents.read(sink, byteCount)
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() { closed = true }
        }.buffer()

        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = 10L
        override fun source(): BufferedSource = stream
    }
}
