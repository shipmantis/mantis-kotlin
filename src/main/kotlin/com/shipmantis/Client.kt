package com.shipmantis

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.future.await
import kotlinx.coroutines.future.future
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.DoubleArraySerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import java.time.Duration

/** An untyped Mantis object. A missing key differs from an explicit null. */
public typealias Row = Map<String, Any?>

/** Creates a client whose optional token callback runs for each request and join. */
public class Client(
    url: String,
    key: String,
    branch: String = "",
    timeout: Duration = Duration.ofSeconds(30),
    userToken: (suspend () -> String?)? = null,
) : AutoCloseable {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** Underlying connection, shared by all services. */
    public val javaClient: Mantis =
        Mantis
            .builder(url, key)
            .branch(branch)
            .timeout(timeout)
            .apply {
                if (userToken != null) userToken { scope.future { userToken() } }
            }.build()

    /** Session operations. */
    public val auth: Sessions = Sessions(javaClient.auth())

    /** File operations. */
    public val storage: Files = Files(javaClient.storage())

    /** Local video processing and package uploads. */
    public val video: Videos = Videos(javaClient.video())

    /** Sends a raw project request. */
    public suspend inline fun <reified T> request(
        method: String,
        path: String,
        body: Any? = null,
    ): T? = javaClient.requestAsync(method, path, body, T::class.java).await()

    /** Reads dynamic rows. */
    public fun rows(name: String): Rows<Row> = Rows(javaClient.from(name))

    /** Reads ordinary Kotlin data classes. */
    public inline fun <reified T : Any> from(name: String): Rows<T> = Rows(javaClient.from(name, T::class.java))

    /** Uses the generated serializer for reads and typed inserts. */
    public inline fun <reified T : Any> serialized(
        name: String,
        json: Json = Json { ignoreUnknownKeys = true },
    ): Rows<T> {
        val codec = serializer<T>()
        return Rows(javaClient.fromJson(name) { json.decodeFromString(codec, it) }) { Mantis.newRow(json.encodeToString(codec, it)) }
    }

    /** Cancels token resolution and active calls. */
    override fun close() {
        scope.cancel()
        javaClient.close()
    }
}

/** A table supporting cancellable operations and cold live flows. */
public class Rows<T : Any>
    @PublishedApi
    internal constructor(
        private val table: Table<T>,
        private val encode: (T) -> Any = { it },
    ) {
        /** Returns the current snapshot. */
        public suspend fun select(block: Query.() -> Unit = {}): List<T> = table.selectAsync(Query().apply(block)).await()

        /** Inserts one typed row. */
        public suspend fun insert(row: T): List<T> = table.insertAsync(encode(row)).await()

        /** Inserts several typed rows. */
        public suspend fun insert(rows: List<T>): List<T> = table.insertAsync(rows.map(encode)).await()

        /** Inserts a partial record, omitting absent fields. */
        public suspend fun insertFields(fields: Row): List<T> = table.insertAsync(fields).await()

        /** Updates the matching rows. */
        public suspend fun update(
            changes: Row,
            block: Query.() -> Unit,
        ): List<T> = table.updateAsync(changes, Query().apply(block)).await()

        /** Removes matching rows. */
        public suspend fun delete(block: Query.() -> Unit): List<T> = table.deleteAsync(Query().apply(block)).await()

        /** Collects complete snapshots. Cancelling collection unsubscribes. */
        public fun live(block: Query.() -> Unit = {}): Flow<List<T>> =
            callbackFlow {
                val subscription = table.live(Query().apply(block), { trySend(it) }, { close(it) })
                awaitClose { subscription.close() }
            }.conflate()
    }

/** Builds a schema using the Java schema model. */
public fun schema(block: Schema.() -> Unit): Schema = Schema().apply(block)

/** Defines columns, indexes and rules for one table. */
public fun Schema.table(
    name: String,
    block: Schema.Definition.() -> Unit,
): Schema = table(name, Schema.Definition().apply(block))

/** Creates a schema column with optional default or nullability settings. */
public fun Schema.Definition.column(
    name: String,
    type: String,
    configure: Schema.Column.() -> Schema.Column = { this },
): Schema.Definition = column(name, Schema.column(type).configure())

/** Serializes a pgvector column as a JSON array while reading both pgvector text and JSON arrays. */
public object VectorSerializer : KSerializer<DoubleArray> {
    private val array = DoubleArraySerializer()

    override val descriptor: SerialDescriptor = array.descriptor

    override fun serialize(
        encoder: Encoder,
        value: DoubleArray,
    ) {
        array.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): DoubleArray {
        val json = decoder as? JsonDecoder ?: return array.deserialize(decoder)
        val element = json.decodeJsonElement()
        val items =
            if (element is JsonPrimitive && element.isString) {
                json.json.parseToJsonElement(element.content).jsonArray
            } else {
                element.jsonArray
            }
        return DoubleArray(items.size) { items[it].jsonPrimitive.double }
    }
}
