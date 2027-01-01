package com.shipmantis

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

internal class ClientTest {
    @Serializable
    data class Task(
        @SerialName("title") val name: String,
    )

    @Serializable
    data class Embedded(
        val title: String,
        @Serializable(with = VectorSerializer::class) val vec: DoubleArray,
    )

    @Test
    fun rowsAndReadme(): Unit =
        runBlocking {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val bodies = mutableListOf<String>()
            server.createContext("/") { exchange ->
                exchange.use {
                    bodies += it.requestBody.bufferedReader().readText()
                    val result = """{"rows":[{"title":"A first task","id":"r"}]}""".toByteArray()
                    it.sendResponseHeaders(200, result.size.toLong())
                    it.responseBody.write(result)
                }
            }
            server.start()
            try {
                val url = "http://127.0.0.1:" + server.address.port
                assertEquals("A first task", com.shipmantis.examples.run(url, "key"))
                Client(url, "key").use { client ->
                    val tasks = client.serialized<Task>("items")
                    assertEquals("A first task", tasks.insert(Task("hello")).first().name)
                    assertTrue(bodies.last().contains("\"title\":\"hello\""))
                    assertEquals("r", client.rows("items").select { where("n", "ne", null) }.first()["id"])
                }
                val definition = schema { table("items") { column("title", "text") { optional() } } }
                assertTrue(definition.toJson().contains("\"optional\":true"))
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun cancellationClosesHttpConnection(): Unit =
        runBlocking {
            ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 5000
                Client("http://127.0.0.1:" + server.localPort, "key").use { client ->
                    val task = launch(Dispatchers.IO) { client.rows("items").select() }
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream()
                        assertTrue(input.read() >= 0)
                        task.cancelAndJoin()
                        try {
                            while (input.read() >= 0) continue
                        } catch (reset: java.net.SocketException) {
                            assertTrue(task.isCancelled)
                        }
                    }
                }
            }
        }

    @Test
    fun serializedReadsVectorTextAndArrayAndWritesArray(): Unit =
        runBlocking {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val bodies = mutableListOf<String>()
            server.createContext("/") { exchange ->
                exchange.use {
                    bodies += it.requestBody.bufferedReader().readText()
                    val result =
                        """{"rows":[{"title":"text","vec":"[1,0.5,-2]"},{"title":"arr","vec":[3,4]}]}"""
                            .toByteArray()
                    it.sendResponseHeaders(200, result.size.toLong())
                    it.responseBody.write(result)
                }
            }
            server.start()
            try {
                val url = "http://127.0.0.1:" + server.address.port
                Client(url, "key").use { client ->
                    val docs = client.serialized<Embedded>("docs")
                    val rows = docs.select()
                    assertArrayEquals(doubleArrayOf(1.0, 0.5, -2.0), rows[0].vec)
                    assertArrayEquals(doubleArrayOf(3.0, 4.0), rows[1].vec)
                    docs.insert(Embedded("out", doubleArrayOf(1.5, 2.5)))
                    assertTrue(bodies.last().contains("\"vec\":[1.5,2.5]"), bodies.last())
                }
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun heldRawChangeDeliveryErrorAndShortOverloads(
        @TempDir dir: Path,
    ): Unit =
        runBlocking {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val contentTypes = mutableListOf<String>()
            var mode = "held"
            server.createContext("/") { exchange ->
                exchange.use {
                    val path = it.requestURI.path
                    val body =
                        if (it.requestMethod == "PUT") "" else it.requestBody.bufferedReader().readText()
                    when {
                        mode == "held" -> {
                            val resp =
                                """{"detail":"Held","change":{"id":"c1","kind":"write","status":"pending","origin":"api","createdAt":"2027-01-01T00:00:00Z","writeOp":{"table":"t","op":"delete","affectedRows":1,"unfiltered":true,"reason":"unfiltered_delete","detail":"d","query":{"op":"delete","table":"t","where":{}}}}}"""
                                    .toByteArray()
                            it.sendResponseHeaders(202, resp.size.toLong())
                            it.responseBody.write(resp)
                        }

                        mode == "fail503" -> {
                            val resp = "{}".toByteArray()
                            it.sendResponseHeaders(503, resp.size.toLong())
                            it.responseBody.write(resp)
                        }

                        it.requestMethod == "PUT" -> {
                            it.responseHeaders.add("etag", "\"e\"")
                            it.sendResponseHeaders(200, 0)
                        }

                        path == "/v1/auth/signup" -> {
                            val resp =
                                """{"user":{"id":"u1","email":"a@b.test","role":"user","metadata":{},"createdAt":"2027-01-01T00:00:00Z"},"token":"tok","expiresAt":"2027-02-01T00:00:00Z"}"""
                                    .toByteArray()
                            it.sendResponseHeaders(201, resp.size.toLong())
                            it.responseBody.write(resp)
                        }

                        path == "/v1/storage/uploads" -> {
                            val match = Regex("\"contentType\":\"([^\"]+)\"").find(body)
                            contentTypes += match?.groupValues?.get(1).orEmpty()
                            val url = "http://127.0.0.1:" + server.address.port + "/put"
                            val resp =
                                """{"uploadId":"u","partSize":1024,"parts":[{"number":1,"url":"$url"}]}"""
                                    .toByteArray()
                            it.sendResponseHeaders(201, resp.size.toLong())
                            it.responseBody.write(resp)
                        }

                        else -> {
                            val resp =
                                """{"file":{"path":"f","size":3,"contentType":"application/octet-stream","createdAt":"2027-01-01T00:00:00Z"}}"""
                                    .toByteArray()
                            it.sendResponseHeaders(200, resp.size.toLong())
                            it.responseBody.write(resp)
                        }
                    }
                }
            }
            server.start()
            try {
                val url = "http://127.0.0.1:" + server.address.port
                Client(url, "key").use { client ->
                    val held =
                        assertThrows(MantisHeldException::class.java) {
                            runBlocking { client.rows("t").delete {} }
                        }

                    @Suppress("UNCHECKED_CAST")
                    val writeOp = held.rawChange["writeOp"] as Map<String, Any?>

                    @Suppress("UNCHECKED_CAST")
                    val query = writeOp["query"] as Map<String, Any?>
                    assertEquals("delete", query["op"])

                    mode = "ok"
                    assertEquals(
                        "u1",
                        client.auth
                            .signUp("a@b.test", "secretpass")
                            .user.id,
                    )
                    val file = dir.resolve("a.bin")
                    Files.write(file, byteArrayOf(1, 2, 3))
                    client.storage.upload("a", file)
                    client.storage.upload("b", byteArrayOf(1, 2, 3))
                    client.storage.upload("c", ByteArrayInputStream(byteArrayOf(1, 2, 3)), 3)
                    assertEquals(
                        listOf("application/octet-stream", "application/octet-stream", "application/octet-stream"),
                        contentTypes,
                    )
                }

                mode = "fail503"
                val errors = LinkedBlockingQueue<MantisException>()
                Analytics(url, "key", "u1", 1, Duration.ZERO).use { events ->
                    events.onDeliveryError { errors.add(it) }
                    events.capture("ev", emptyMap<String, Any>())
                    val err = errors.poll(3, TimeUnit.SECONDS)
                    assertNotNull(err)
                    assertEquals(503, err.status())
                    mode = "ok"
                }
            } finally {
                server.stop(0)
            }
        }
}
