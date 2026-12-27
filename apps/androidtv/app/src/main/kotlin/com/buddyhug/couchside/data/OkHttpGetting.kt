package com.buddyhug.couchside.data

import com.buddyhug.couchside.core.HttpDownload
import com.buddyhug.couchside.core.HttpGetting
import com.buddyhug.couchside.core.HttpResponse
import com.buddyhug.couchside.core.PlayerAgent
import com.buddyhug.couchside.core.toHttpResponse
import com.buddyhug.couchside.core.xmltv.GuideImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The core's HTTP, through OkHttp. Big answers, such as a week of guide,
 * go to a file in [downloads] instead of memory, and an answer held in
 * memory stops at [com.buddyhug.couchside.core.MAX_RESPONSE_BYTES]. URLs
 * carry logins, so nothing here logs them.
 */
class OkHttpGetting(
    private val client: OkHttpClient,
    private val downloads: File,
    /** Who the server is asked as. Null leaves the User-Agent to the client, which sends Couchside's. */
    private val player: PlayerAgent? = null,
) : HttpGetting {
    override suspend fun get(url: String): HttpResponse = withContext(Dispatchers.IO) {
        client.newCall(request(url)).await().use { it.toHttpResponse() }
    }

    override suspend fun download(url: String): HttpDownload = download(url, guide = false)

    override suspend fun downloadGuide(url: String): HttpDownload = download(url, guide = true)

    private suspend fun download(url: String, guide: Boolean): HttpDownload {
        var temp: File? = null
        try {
            return withContext(Dispatchers.IO) {
                client.newCall(request(url)).await().use { response ->
                    val file = File.createTempFile("couchside", ".download", downloads)
                    temp = file
                    response.body.byteStream().use { input ->
                        file.outputStream().use { output ->
                            if (guide) GuideImport.copy(input, output, response.body.contentLength(), { file.usableSpace })
                            else copy(input, output)
                        }
                    }
                    HttpDownload(file, response.code)
                }
            }
        } catch (error: Throwable) {
            // Includes cancellation while returning from the IO dispatcher.
            temp?.delete()
            throw error
        }
    }

    override fun askingAs(player: PlayerAgent?): HttpGetting = OkHttpGetting(client, downloads, player)

    private fun request(url: String) = Request.Builder()
        .url(url)
        .apply { player?.let { header("User-Agent", it.userAgent) } }
        .build()

    /** Copies in chunks, stopping when the caller is cancelled. */
    private suspend fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) return
            output.write(buffer, 0, read)
        }
    }
}

/** Runs the call, cancelling it when the caller is cancelled. */
private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { _, _, _ -> response.close() }
            }
        },
    )
}
