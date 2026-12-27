package com.vknxworks.wrtctrl.data.api

import com.vknxworks.wrtctrl.data.router.Router
import com.vknxworks.wrtctrl.data.router.RouterSecrets
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

/** What takes "can't reach" away: an answer and a refusal, not a page in between and not silence. Nothing goes on the network. */
class HeardTest {
    private var heard = 0
    private var reply: () -> String = { "" }
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(reply().toResponseBody("application/json".toMediaType())).build()
    }.build()

    private fun ask(): String = runBlocking {
        val client = UbusClient(
            Router(id = "r", name = "Router", url = "http://127.0.0.1:9", username = "root"), http,
            { RouterSecrets(password = "made-up", session = "s1") }, onAnswer = { heard++ },
        )
        runCatching { client.call("system", "board") }.fold({ "ok" }, { it.javaClass.simpleName })
    }

    @Test fun whatCountsAsAnAnswer() {
        reply = { "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":[0,{}]}" }
        assertEquals("ok", ask())
        assertEquals(1, heard)
        reply = { "{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32002,\"message\":\"Access denied\"}}" }
        assertEquals("Unauthorized", ask())
        assertEquals(2, heard)
        reply = { "<html>Sign in to continue</html>" }
        assertEquals("NotOpenWrt", ask())
        reply = { throw java.net.ConnectException("made up") }
        assertEquals("Unreachable", ask())
        assertEquals(2, heard)
    }
}
