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

    @Test fun nothingIsAskedWhileARefusedSignInStands() = runBlocking {
        val asked = mutableListOf<String>()
        var password = "wrong"
        val signIns = SignIns()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val body = okio.Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            asked += if ("\"login\"" in body) "login" else "call"
            val text = when {
                "\"login\"" in body && password == "right" -> "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":[0,{\"ubus_rpc_session\":\"s2\",\"timeout\":300,\"acls\":{\"ubus\":{\"*\":[\"*\"]}}}]}"
                "\"s2\"" in body -> "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":[0,{}]}"
                else -> "{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32002,\"message\":\"Access denied\"}}"
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(text.toResponseBody("application/json".toMediaType())).build()
        }.build()
        fun client() = UbusClient(
            Router(id = "quiet", name = "Router", url = "http://127.0.0.1:9", username = "root"), http,
            { RouterSecrets(password = password, session = "s1") }, signIn = signIns.of("quiet"), onAnswer = { heard++ },
        )
        val open = client()
        suspend fun page(c: UbusClient) = runCatching { c.call("system", "board") }.fold({ "ok" }, { it.javaClass.simpleName })
        assertEquals("Unauthorized", page(open))
        assertEquals(listOf("call", "login"), asked)
        asked.clear()
        heard = 0
        // The open pages, and a background check with a client of its own.
        repeat(20) { assertEquals("Unauthorized", page(open)) }
        assertEquals("Unauthorized", page(client()))
        assertEquals("Unauthorized", runCatching { client().refreshLogin() }.exceptionOrNull()?.javaClass?.simpleName)
        assertEquals(emptyList<String>(), asked)
        assertEquals(0, heard)
        // Retry: the password goes out once more, and then it is quiet again.
        signIns.tryAgain("quiet")
        assertEquals("Unauthorized", runCatching { open.refreshLogin(force = true) }.exceptionOrNull()?.javaClass?.simpleName)
        repeat(5) { page(open) }
        assertEquals(listOf("login"), asked)
        // Another password saved: the pages work without a restart.
        asked.clear()
        password = "right"
        signIns.savedAnew("quiet")
        val fresh = client()
        assertEquals("ok", page(fresh))
        assertEquals("ok", page(fresh))
        assertEquals(listOf("call", "login", "call", "call"), asked)
    }
}
