package com.tenmilelabs.chefai.recipes.data.network

import android.net.Uri
import android.webkit.WebResourceRequest
import com.google.common.truth.Truth.assertThat
import com.tenmilelabs.chefai.recipes.domain.repository.HostResolver
import io.mockk.every
import io.mockk.mockk
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ScraperWebViewClientTest {

    /** "internal.example" points into the LAN; everything else is public. */
    private val resolver = object : HostResolver {
        override fun resolve(host: String): List<InetAddress> {
            val address = if (host == "internal.example") {
                byteArrayOf(192.toByte(), 168.toByte(), 1, 1)
            } else {
                byteArrayOf(93, 184.toByte(), 216.toByte(), 34)
            }
            return listOf(InetAddress.getByAddress(address))
        }
    }

    private fun request(url: String): WebResourceRequest = mockk {
        every { this@mockk.url } returns Uri.parse(url)
    }

    @Test
    fun `a navigation or redirect to a literal internal address is refused`() {
        val client = ScraperWebViewClient(resolver)

        listOf("https://192.168.1.1/admin", "https://127.0.0.1/", "https://localhost/", "intent://x").forEach {
            assertThat(client.shouldOverrideUrlLoading(null, request(it))).isTrue()
        }
        assertThat(client.shouldOverrideUrlLoading(null, request("https://example.com/r"))).isFalse()
    }

    @Test
    fun `a request to a name that resolves internally is answered with a 403`() {
        val response = blockDisallowedHost(request("https://internal.example/x"), resolver)

        assertThat(response?.statusCode).isEqualTo(403)
        assertThat(blockDisallowedHost(request("https://example.com/x"), resolver)).isNull()
    }

    @Test
    fun `a dead renderer is reported and does not kill the app`() {
        var reported = false
        val client = ScraperWebViewClient(resolver, onRendererGone = { reported = true })

        // true tells the platform the app handled it; false would kill the process.
        assertThat(client.onRenderProcessGone(null, null)).isTrue()
        assertThat(reported).isTrue()
    }
}
