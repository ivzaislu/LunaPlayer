package com.lunaplayer.player

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class DeferredHttpCallFactoryTest {
    @Test
    fun `client is not created until a call is requested and is reused afterwards`() {
        var created = 0
        val factory = DeferredHttpCallFactory {
            created++
            OkHttpClient()
        }
        assertEquals(0, created)
        val request = Request.Builder().url("https://example.com/video").build()
        val first = factory.newCall(request)
        assertEquals(1, created)
        val second = factory.newCall(request)
        assertEquals(1, created)
        assertNotSame(first, second)
        assertEquals(request, first.request())
        assertEquals(request, second.request())
    }
}
