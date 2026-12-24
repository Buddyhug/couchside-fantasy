package com.buddyhug.couchside.data

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.size.Dimension
import com.buddyhug.couchside.core.Artwork
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.OkHttpClient

/** Loads posters, logos and every other picture, over [http]'s connections. */
fun pictureLoader(context: PlatformContext, http: OkHttpClient): ImageLoader =
    ImageLoader.Builder(context)
        .components {
            add(FittingSize)
            add(OkHttpNetworkFetcherFactory(callFactory = { picturesOf(http) }))
        }
        // Room for some 200 posters, so a long scroll down a category leaves Home's and Movies' in memory.
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, MEMORY).build() }
        .crossfade(true)
        .build()

/**
 * Pictures wait in queues of their own, so a page of posters never holds up a list, nor a list the
 * posters. A provider's own server is asked for as few at once as a browser would.
 */
private fun picturesOf(http: OkHttpClient): Call.Factory {
    fun atOnce(count: Int) = http.newBuilder().dispatcher(Dispatcher().apply { maxRequestsPerHost = count }).build()
    val hosts = atOnce(16)
    val others = atOnce(6)
    return Call.Factory { request -> (if (Artwork.isPictureHost(request.url.host)) hosts else others).newCall(request) }
}

/** Asks for a picture in the size it's shown at ([Artwork]), and as its address says when that one isn't there. */
private object FittingSize : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String
        val width = (chain.size.width as? Dimension.Pixels)?.px
        val height = (chain.size.height as? Dimension.Pixels)?.px
        if (url == null || width == null || height == null) return chain.proceed()
        val fitting = Artwork.fitting(url, width, height) ?: return chain.proceed()
        val result = chain.withRequest(chain.request.newBuilder().data(fitting).build()).proceed()
        return if (result is SuccessResult) result else chain.proceed()
    }
}

private const val MEMORY = 0.33
