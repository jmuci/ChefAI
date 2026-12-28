package com.tenmilelabs.chefai.core.di

import com.google.common.truth.Truth.assertThat
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicInteger

class ImageHttpClientTest {

    private val requests = AtomicInteger()
    private lateinit var server: ServerSocket

    @Before
    fun setUp() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        // A blocked request still connects, then closes without sending a line.
                        val reader = socket.getInputStream().bufferedReader()
                        if (reader.readLine() == null) return@use
                        requests.incrementAndGet()
                        while (!reader.readLine().isNullOrEmpty()) Unit
                        socket.getOutputStream().write(
                            "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(),
                        )
                    }
                }
            }
        }
    }

    @After
    fun tearDown() = server.close()

    private fun OkHttpClient.get(host: String): Int =
        newCall(Request.Builder().url("http://$host:${server.localPort}/x.jpg").build())
            .execute()
            .use { it.code }

    @Test
    fun `an image on a private address is never requested`() {
        val client = imageHttpClient(blockPrivateAddresses = true)

        // Both a literal address and a name that resolves to one.
        assertThrows(IOException::class.java) { client.get("127.0.0.1") }
        assertThrows(IOException::class.java) { client.get("localhost") }

        assertThat(requests.get()).isEqualTo(0)
    }

    @Test
    fun `a debug build can still load from its local backend`() {
        assertThat(imageHttpClient(blockPrivateAddresses = false).get("127.0.0.1")).isEqualTo(200)
    }
}
