package com.shipmantis.conformance

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import com.shipmantis.Client
import com.shipmantis.Mantis
import com.shipmantis.MantisException
import com.shipmantis.Query
import com.shipmantis.Subscription
import com.shipmantis.evaluateFlags
import com.shipmantis.flushEvents
import com.shipmantis.identifyUser
import com.shipmantis.refreshFlags
import com.shipmantis.schema
import com.shipmantis.stopCollection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import java.util.function.Supplier

private class KotlinAdapter : Adapter() {
    private val liveScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var sdk: Client

    override fun language(): String = "kotlin"

    override fun create(
        url: String,
        key: String,
        branch: String,
        tokens: Supplier<String?>?,
    ): Mantis {
        sdk = Client(url, key, branch, userToken = if (tokens == null) null else ({ tokens.get() }))
        return sdk.javaClient
    }

    override fun close() {
        super.close()
        if (::sdk.isInitialized) sdk.close()
    }

    override fun dispatch(
        op: String,
        table: String?,
        h: String?,
        a: JsonArray,
    ): Any? =
        runBlocking {
            val o = obj(a, 0)
            val p = obj(a, 1)
            val filter: Query.() -> Unit = { query(this, o) }

            fun arg(index: Int): String = string(a, index)

            fun path(index: Int): Path = Path.of(arg(index))
            val items by lazy { sdk.rows(requireNotNull(table)) }
            when (op) {
                "select" -> {
                    items.select(filter)
                }

                "insert" -> {
                    if (a[0].isJsonArray) items.insert(a[0].asJsonArray.map { fields(it) }) else items.insert(fields(o))
                }

                "update" -> {
                    items.update(fields(o["set"]), filter)
                }

                "delete" -> {
                    items.delete(filter)
                }

                "request" -> {
                    sdk.request<Any>(arg(0), arg(1), a.asList().getOrNull(2))
                }

                "live" -> {
                    val job =
                        liveScope.launch {
                            try {
                                items.live(filter).collect { event(h, "rows", it) }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (e: MantisException) {
                                event(h, "error", Adapter.error(e))
                            }
                        }
                    handles[h] = Subscription { runBlocking { job.cancelAndJoin() } }
                    null
                }

                "schema" -> {
                    JsonParser.parseString(schema { Adapter.schema(this, o) }.toJson())
                }

                "listenAuth" -> {
                    handles[h] = sdk.auth.onAuthChange { event(h, "auth", it) }
                    null
                }

                "signUp" -> {
                    sdk.auth.signUp(arg(0), arg(1), fields(obj(a, 2)))
                }

                "signIn" -> {
                    sdk.auth.signIn(arg(0), arg(1))
                }

                "signOut" -> {
                    sdk.auth.signOut()
                    null
                }

                "verifyCode" -> {
                    sdk.auth.verifyCode(arg(0), arg(1))
                }

                "sendCode" -> {
                    sdk.auth.sendCode(arg(0))
                }

                "me" -> {
                    sdk.auth.me()
                }

                "setToken" -> {
                    sdk.auth.token = string(a, 0)
                    null
                }

                "getToken" -> {
                    sdk.auth.token
                }

                "upload" -> {
                    sdk.storage.upload(arg(0), path(1), str(obj(a, 2), "contentType"))
                }

                "list" -> {
                    sdk.storage.list(arg(0))
                }

                "listPage" -> {
                    sdk.storage.listPage(arg(0), string(a, 1))
                }

                "url" -> {
                    sdk.storage.url(arg(0))
                }

                "remove" -> {
                    sdk.storage.remove(arg(0))
                    null
                }

                "playbackUrl" -> {
                    sdk.storage.playbackUrl(arg(0), p["expiresIn"]?.asInt, str(p, "userId"))
                }

                "identify" -> {
                    analytics.identifyUser(arg(0), fields(p))
                    null
                }

                "reloadFeatureFlags" -> {
                    analytics.refreshFlags()
                }

                "flagsFor" -> {
                    analytics.evaluateFlags(arg(0), fields(p))
                }

                "flush", "shutdown" -> {
                    if (op == "flush") analytics.flushEvents() else analytics.stopCollection()
                    null
                }

                "probe" -> {
                    sdk.video.probe(path(0), str(p, "ffprobe"))
                }

                "transcode" -> {
                    encoded(sdk.video.transcode(path(0), path(1), str(obj(a, 2), "ffmpeg"), str(obj(a, 2), "ffprobe")))
                }

                "uploadVideo" -> {
                    sdk.video.upload(path(0), str(p, "folder"), str(p, "id"))
                }

                else -> {
                    super.dispatch(op, table, h, a)
                }
            }
        }
}

internal fun main() {
    KotlinAdapter().use { it.run() }
}
