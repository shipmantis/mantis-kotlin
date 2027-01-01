package com.shipmantis

import kotlinx.coroutines.future.await
import java.io.InputStream
import java.nio.file.Path

/** Built-in sign-in and identity operations. */
public class Sessions internal constructor(
    private val auth: Auth,
) {
    /** Locally stored session token. */
    public var token: String?
        get() = auth.token
        set(value) {
            auth.token = value
        }

    /** Registers a user. */
    public suspend fun signUp(
        email: String,
        password: String,
        metadata: Row = emptyMap(),
    ): Auth.Session = auth.signUpAsync(email, password, metadata).await()

    /** Starts a password session. */
    public suspend fun signIn(
        email: String,
        password: String,
    ): Auth.Session = auth.signInAsync(email, password).await()

    /** Requests an email code. */
    public suspend fun sendCode(email: String): Auth.Code = auth.sendCodeAsync(email).await()

    /** Exchanges a code for a session. */
    public suspend fun verifyCode(
        email: String,
        code: String,
    ): Auth.Session = auth.verifyCodeAsync(email, code).await()

    /** Reads the signed-in profile. */
    public suspend fun me(): Auth.User = auth.meAsync().await()

    /** Clears the session locally and remotely. */
    public suspend fun signOut() {
        auth.signOutAsync().await()
    }

    /** Observes sign-in and sign-out. */
    public fun onAuthChange(listener: (Auth.User?) -> Unit): Subscription = auth.onAuthChange(listener)
}

/** Storage with cancellable multipart transfers. */
public class Files internal constructor(
    private val storage: Storage,
) {
    /** Uploads a path without buffering the whole file. */
    public suspend fun upload(
        path: String,
        file: Path,
        type: String = "application/octet-stream",
    ): Storage.StoredFile = storage.uploadAsync(path, file, type).await()

    /** Uploads bytes. */
    public suspend fun upload(
        path: String,
        bytes: ByteArray,
        type: String = "application/octet-stream",
    ): Storage.StoredFile = storage.uploadAsync(path, bytes, type).await()

    /** Uploads a non-seekable source in order. */
    public suspend fun upload(
        path: String,
        stream: InputStream,
        size: Long,
        type: String = "application/octet-stream",
    ): Storage.StoredFile = storage.uploadAsync(path, stream, size, type).await()

    /** Returns a download link. */
    public suspend fun url(path: String): String = storage.urlAsync(path).await()

    /** Creates a viewer link. */
    public suspend fun playbackUrl(
        video: String,
        expiresIn: Int? = null,
        userId: String? = null,
    ): String = storage.playbackUrlAsync(video, expiresIn, userId).await()

    /** Reads every page. */
    public suspend fun list(prefix: String): List<Storage.StoredFile> = storage.listAsync(prefix).await()

    /** Reads one page. */
    public suspend fun listPage(
        prefix: String,
        after: String? = null,
    ): Storage.Page = storage.listPageAsync(prefix, after).await()

    /** Deletes one file. */
    public suspend fun remove(path: String) {
        storage.removeAsync(path).await()
    }
}

/** Cancellable local video processing. */
public class Videos internal constructor(
    private val video: Video,
) {
    /** Probes a local video. */
    public suspend fun probe(
        input: Path,
        ffprobe: String = "ffprobe",
    ): Video.Source = video.probeAsync(input, ffprobe).await()

    /** Encodes HLS variants and a poster. */
    public suspend fun transcode(
        input: Path,
        dir: Path,
        ffmpeg: String = "ffmpeg",
        ffprobe: String = "ffprobe",
        progress: (Double) -> Unit = {},
    ): Video.Transcoded = video.transcodeAsync(input, dir, ffmpeg, ffprobe, progress).await()

    /** Stores a local HLS package. */
    public suspend fun upload(
        dir: Path,
        folder: String,
        id: String? = null,
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): Video.Uploaded = video.uploadAsync(dir, folder, id, progress).await()
}

/** Flushes buffered events. */
public suspend fun Analytics.flushEvents() {
    flushAsync().await()
}

/** Identifies the active user and refreshes flags. */
public suspend fun Analytics.identifyUser(
    id: String,
    properties: Row = emptyMap(),
) {
    identifyAsync(id, properties).await()
}

/** Refreshes the active user's flags. */
public suspend fun Analytics.refreshFlags(): Row = reloadFeatureFlagsAsync().await()

/** Evaluates flags without changing the active user. */
public suspend fun Analytics.evaluateFlags(
    id: String,
    properties: Row = emptyMap(),
): Row = flagsForAsync(id, properties).await()

/** Ends collection while preserving a failed batch for explicit flushing. */
public suspend fun Analytics.stopCollection() {
    shutdownAsync().await()
}

/** Complete held change payload with exact numbers. */
public val MantisHeldException.rawChange: Row
    get() = rawChange()
