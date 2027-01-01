# Mantis for Kotlin

Mantis is a managed backend platform providing PostgreSQL queries, live subscriptions, built-in authentication, object storage, HLS video packaging, analytics and feature flags.
Use Java 17 or newer and add `implementation("com.shipmantis:mantis-kotlin:0.1.0")` to Gradle.
Pass your project API URL and key to this example. It expects a writable `items` table with a text column named `title`.

```kotlin
package com.shipmantis.examples

import com.shipmantis.Client

data class Item(val title: String)

suspend fun run(url: String, key: String): String =
    Client(url, key).use { client ->
        val items = client.from<Item>("items")
        items.insert(Item("A first task"))
        val rows = items.select {
            where("title", "A first task")
            limit(1)
        }
        rows.first().title
    }
```

## Client

`Client(url, key, branch = "preview") { freshToken() }` takes a suspending token provider. Cancelling a coroutine cancels its HTTP future. Use `client.request<MyReply>("GET", "/v1/schema")` for raw JSON.
Keep the client open across calls. The default API timeout is 30 seconds and covers token resolution, request and response body.
Catch `MantisException` for status, detail and reasons. Status zero indicates a local failure with a cause.
A `MantisHeldException` carries the typed `change()` and the complete cleaned `rawChange` map with exact numbers. Inspect it before taking further action. Writes are never automatically retried.

## Queries

Use `client.rows("items")` for maps, `from<Item>` for data classes or `serialized<Item>` for generated kotlinx serializers. Enable the Kotlin serialization plugin for the last option. `items.update(mapOf("title" to null)) { where("id", id) }` clears a field.
Select columns, offset and limit with the query builder. Comparisons are eq, ne, lt, lte, gt, gte and in.
Pass a row or list to insert. Typed rows write `null` fields as JSON `null` and omit `id` and `createdAt`; a map leaves an absent field out, while an explicit `null` clears it.
For a delete, supply the matching filters. Use `similarTo` with cosine, inner or l2 and read `_distance` on the result. Use `DoubleArray` on a data class with `from<T>`, or annotate `@Serializable(with = VectorSerializer::class)` with `serialized<T>` to read both vector text and arrays and write JSON arrays:

```kotlin
@Serializable
data class Document(
    val title: String,
    @Serializable(with = VectorSerializer::class) val embedding: DoubleArray,
)
```

## Live queries

`items.live { limit(20) }.collect { rows -> render(rows) }` starts a subscription. Cancel collection to stop it.
Each snapshot replaces the previous one. Slow readers receive the newest waiting snapshot. Channels share a socket and resolve the user token again on reconnect.

## Authentication

Use `client.auth` to signUp with metadata, signIn with a password, sendCode and verifyCode, read me and signOut. Sessions stay in memory. Close the subscription returned by onAuthChange to stop notifications. An explicit token callback takes precedence over the stored session.

## Files

Use `client.storage` to upload a path, byte array or stream with its known length and content type. Keep streams open until completion. File parts have no API deadline. Cancel the call to stop a transfer.
The server rejects empty files (409) and names outside ASCII letters, digits, dot, underscore and hyphen (422).
Use list for all pages, listPage for a cursor, url for a temporary link, publicUrl for a public file and remove to delete one file. playbackUrl signs a video playlist.

## Schema

`schema { table("items") { column("title", "text") } }.toJson()` builds the schema locally.
Definitions support optional columns, defaults, indexes, vector indexes and access rules. Add auth, folders, guardrails, webhooks and crons to the schema with their JSON settings.

## Analytics

`Analytics(key).use { events -> events.capture("visit", emptyMap()); events.flushEvents() }` uses the hosted ingestion address. The longer constructor accepts a custom URL, key, distinct id, batch size and interval. Zero disables the timer. Up to 500 events are sent at once and the newest 1000 wait in memory.
Pass a person id to capture or captureException for a single event. evaluateFlags leaves the cache alone. identifyUser and refreshFlags update it. Reset rotates both ids.
Transient delivery failures retain unsent events. Permanent failures split the batch. Failed automatic deliveries and permanently refused events are logged through `System.Logger` `"com.shipmantis"` at `WARNING` with status and event name only; register `onDeliveryError` and `onDrop` to observe them in code. After a failed stopCollection, flush again before closing.

## Video

Install ffmpeg with libx264 and ffprobe. Use `client.video` to probe an input, transcode to a fresh directory and upload that directory into a folder. Probing and encoding have no SDK timeout; cancel the coroutine to stop the process. Uploads send up to four files at once with the master playlist last. Store the returned video id.

## Browser features

| Feature | Availability |
| --- | --- |
| Session replay | Browser SDK only |
| Page views and page leaves | Browser SDK only |
| Automatic error capture | Browser SDK only |
| Persistent browser identity | Browser SDK only |
| sendBeacon | Browser SDK only |
| React hooks | Browser SDK only |

## Development

Run `./gradlew --no-daemon spotlessCheck test dokkaGenerate assemble` with JDK 25. Set TEST_JAVA_HOME to test with JDK 17.
The build uses a sibling Java checkout when present. Use `-Preleased` to resolve the published Java artifact.

For the shared conformance runner, build the local adapter with `./gradlew --no-daemon -Pconformance prepareAdapter`. The Kotlin adapter shares the Java adapter’s JSON Lines framing, so keep the two checkouts side by side. The adapter is excluded from the published library.
