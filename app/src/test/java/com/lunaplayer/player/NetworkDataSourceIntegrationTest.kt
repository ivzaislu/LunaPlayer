package com.lunaplayer.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Реальные TCP/HTTP ответы на loopback. Без внешних серверов и новых зависимостей. */
@RunWith(RobolectricTestRunner::class)
class NetworkDataSourceIntegrationTest {
    private class Server(vararg replies: (Socket) -> Unit) : Closeable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val executor = Executors.newSingleThreadExecutor()
        private val requests = LinkedBlockingQueue<List<String>>()
        val uri: Uri = Uri.parse("http://127.0.0.1:${socket.localPort}/video.ts")

        private val task = executor.submit {
            for (reply in replies) {
                socket.accept().use { client ->
                    client.soTimeout = 5000
                    val input = client.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val lines = mutableListOf<String>()
                    while (true) {
                        val line = input.readLine() ?: throw IOException("Incomplete HTTP request")
                        if (line.isEmpty()) break
                        lines.add(line)
                    }
                    requests.add(lines)
                    reply(client)
                }
            }
        }

        fun nextRequest(): List<String> = requireNotNull(requests.poll(5, TimeUnit.SECONDS))
        fun awaitReplies() { task.get(5, TimeUnit.SECONDS) }
        override fun close() {
            socket.close()
            executor.shutdownNow()
        }
    }

    private fun respond(status: String, data: ByteArray, length: Int = data.size,
                        extraHeaders: String = ""): (Socket) -> Unit = { socket ->
        val out = socket.getOutputStream()
        out.write(("HTTP/1.1 $status\r\nContent-Type: video/mp2t\r\n" +
            "Content-Length: $length\r\nConnection: close\r\n$extraHeaders\r\n").toByteArray(Charsets.US_ASCII))
        out.write(data)
        out.flush()
    }

    private fun source(timeoutMs: Long = 3000): DataSource {
        val client = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            // Ошибку передаём Media3, а не скрываем дополнительным повтором клиента теста.
            .retryOnConnectionFailure(false)
            .build()
        return ParsingDataSource(
            PrefetchingDataSource(OkHttpDataSource.Factory(client).createDataSource(), PrefetchStore()),
            { fail("TS must not produce MP4 track metadata") },
            { false }
        )
    }

    private fun spec(server: Server, position: Long = 0): DataSpec =
        DataSpec.Builder().setUri(server.uri).setPosition(position)
            .setHttpRequestHeaders(mapOf("X-Luna-Test" to "preserved")).build()

    private fun drain(source: DataSource, result: ByteArrayOutputStream = ByteArrayOutputStream()): ByteArray {
        val buffer = ByteArray(31)
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count == C.RESULT_END_OF_INPUT) return result.toByteArray()
            result.write(buffer, 0, count)
        }
    }

    private fun expectIo(action: () -> Unit): IOException {
        try {
            action()
        } catch (e: IOException) {
            return e
        }
        throw AssertionError("Expected IOException")
    }

    @Test
    fun `HTTP 503 surfaces as error and next open works`() {
        val bytes = ByteArray(188) { if (it == 0) 0x47.toByte() else 0 }
        Server(respond("503 Service Unavailable", ByteArray(0)), respond("200 OK", bytes)).use { server ->
            val ds = source()
            try {
                val error = expectIo { ds.open(spec(server)) }
                assertTrue(error is HttpDataSource.InvalidResponseCodeException)
                assertEquals(503, (error as HttpDataSource.InvalidResponseCodeException).responseCode)
            } finally { ds.close() }
            try {
                ds.open(spec(server))
                assertArrayEquals(bytes, drain(ds))
            } finally { ds.close() }
            repeat(2) {
                assertTrue(server.nextRequest().any { it.equals("X-Luna-Test: preserved", ignoreCase = true) })
            }
            server.awaitReplies()
        }
    }

    @Test
    fun `truncated HTTP response can be reopened at exact remaining byte`() {
        val bytes = ByteArray(188) { (it % 127).toByte() }.apply { this[0] = 0x47 }
        val cut = 64
        Server(
            respond("200 OK", bytes.copyOfRange(0, cut), bytes.size),
            respond("206 Partial Content", bytes.copyOfRange(cut, bytes.size),
                extraHeaders = "Content-Range: bytes $cut-${bytes.lastIndex}/${bytes.size}\r\n")
        ).use { server ->
            val ds = source()
            val received = ByteArrayOutputStream()
            try {
                ds.open(spec(server))
                expectIo { drain(ds, received) }
                assertEquals(cut, received.size())
            } finally { ds.close() }
            try {
                ds.open(spec(server, received.size().toLong()))
                assertArrayEquals(bytes, drain(ds, received))
            } finally { ds.close() }
            server.nextRequest()
            val retry = server.nextRequest()
            assertTrue(retry.any { it.equals("Range: bytes=$cut-", ignoreCase = true) })
            assertTrue(retry.any { it.equals("X-Luna-Test: preserved", ignoreCase = true) })
            server.awaitReplies()
        }
    }

    @Test
    fun `stalled response body times out and new request succeeds`() {
        val unblock = CountDownLatch(1)
        val bytes = ByteArray(188) { if (it == 0) 0x47.toByte() else 0 }
        Server({ socket ->
            respond("200 OK", ByteArray(0), bytes.size)(socket)
            check(unblock.await(10, TimeUnit.SECONDS))
        }, respond("200 OK", bytes)).use { server ->
            val ds = source(timeoutMs = 1000)
            try {
                ds.open(spec(server))
                val error = expectIo { drain(ds) }
                assertTrue(generateSequence<Throwable>(error) { it.cause }
                    .any { it is java.net.SocketTimeoutException })
            } finally {
                unblock.countDown()
                ds.close()
            }
            try {
                ds.open(spec(server))
                assertArrayEquals(bytes, drain(ds))
            } finally { ds.close() }
            server.awaitReplies()
        }
    }
}
