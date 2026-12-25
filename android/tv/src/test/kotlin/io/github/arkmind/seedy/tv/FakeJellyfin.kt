package io.github.arkmind.seedy.tv

import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A Jellyfin without Seedy that only knows who is asking: the token is the person's id. */
class FakeJellyfin(private vararg val people: String) {
    private val socket = ServerSocket(0)
    val port: Int = socket.localPort

    /** The language each request asked its titles in, in order ("en", "fr"). */
    val languages = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true) { runCatching { while (true) answer(socket.accept()) } }
    }

    private fun answer(client: Socket) = client.use {
        val head = generateSequence(it.getInputStream().bufferedReader()::readLine).takeWhile(String::isNotEmpty).toList()
        head.firstOrNull { line -> line.startsWith("X-Seedy-Language:", true) }?.let { line -> languages += line.substringAfter(':').trim() }
        val user = people.firstOrNull { id -> head.any { line -> line.startsWith("Authorization", true) && "Token=\"$id\"" in line } }
        val known = user != null && head.first().startsWith("GET /Users/Me ")
        val body = if (known) """{"Name":"$user","Id":"$user","HasPassword":true,"HasConfiguredPassword":true,"HasConfiguredEasyPassword":false,"EnableAutoLogin":false}""" else ""
        val status = if (known) "200 OK" else "404 Not Found"
        it.getOutputStream().write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
    }

    fun close() = socket.close()
}
