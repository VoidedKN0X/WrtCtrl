package com.vknxworks.wrtctrl.data.api

import com.vknxworks.wrtctrl.data.router.Router
import com.vknxworks.wrtctrl.data.router.RouterSecrets
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** A stand-in router (this computer only) that takes a change and hangs up without an answer: it must have come once. */
class OnceTest {
    @Test fun aChangeWithoutAnAnswerGoesOutOnce() {
        val taken = java.util.concurrent.CopyOnWriteArrayList<String>()
        ServerSocket(0, 20, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val s = server.accept()
                        thread(isDaemon = true) { runCatching { s.use { serve(it, taken) } } }
                    }
                }
            }
            val url = "http://127.0.0.1:${server.localPort}"
            val client = UbusClient(Router(id = "r", name = "Router", url = url, username = "root"), OkHttpClient(), { RouterSecrets(password = "made-up", session = "s1") })
            runBlocking {
                // Answered: the connection is kept, which is when OkHttp repeats a request.
                client.call("system", "board")
                val e = runCatching { client.call("system", "reboot", write = true) }.exceptionOrNull()
                assertTrue("$e", e is RouterError.NoAnswer)
            }
            assertEquals(1, taken.count { "reboot" in it })
        }
    }

    /** Many servers end a kept connection after a few idle seconds without a word: a change must not get lost on it. */
    @Test fun aChangeDoesNotGoOutOnAConnectionTheRouterHasEnded() {
        val taken = java.util.concurrent.CopyOnWriteArrayList<String>()
        ServerSocket(0, 20, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) { runCatching { while (true) server.accept().use { serve(it, taken, one = true) } } }
            val client = UbusClient(Router(id = "r", name = "Router", url = "http://127.0.0.1:${server.localPort}", username = "root"), OkHttpClient(), { RouterSecrets(password = "made-up", session = "s1") })
            runBlocking {
                client.call("system", "board")
                Thread.sleep(200)
                client.call("system", "watchdog", write = true)
            }
            assertEquals(1, taken.count { "watchdog" in it })
        }
    }

    /** With [one] it answers one request and ends the connection without having said so. */
    private fun serve(s: java.net.Socket, taken: MutableList<String>, one: Boolean = false) {
        val input = s.getInputStream()
        while (true) {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) return; head.append(b.toChar()) }
            val size = Regex("(?i)content-length: (\\d+)").find(head)!!.groupValues[1].toInt()
            val body = String(input.readNBytes(size))
            taken += body
            if ("reboot" in body) return
            val answer = """{"jsonrpc":"2.0","id":1,"result":[0,{}]}"""
            s.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: ${answer.length}\r\n\r\n$answer".toByteArray()); flush() }
            if (one) return
        }
    }
}
