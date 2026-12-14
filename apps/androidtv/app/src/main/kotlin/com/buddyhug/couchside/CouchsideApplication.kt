package com.buddyhug.couchside

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.buddyhug.couchside.data.BridgeStore
import com.buddyhug.couchside.data.ChannelEditStore
import com.buddyhug.couchside.data.OkHttpGetting
import com.buddyhug.couchside.data.RecentChannelStore
import com.buddyhug.couchside.data.SourceStore
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import kotlinx.coroutines.MainScope
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Holds what lives as long as the app: the HTTP client and the model. */
class CouchsideApplication : Application(), SingletonImageLoader.Factory {
    /**
     * For provider APIs, guides, logos and streams alike. It has no logging:
     * stream and API addresses carry logins. Requests go out as Couchside,
     * unless they ask as another player (a source's [com.buddyhug.couchside.core.PlayerAgent]).
     */
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(
                    if (request.header("User-Agent") != null) request
                    else request.newBuilder().header("User-Agent", USER_AGENT).build(),
                )
            }
            .build()
    }

    val model: AppModel by lazy {
        val scope = MainScope()
        AppModel(SourceStore(this), ChannelEditStore(this, scope), RecentChannelStore(this, scope), OkHttpGetting(http, cacheDir), scope)
    }

    /** The fantasy bridge: pairing, the matchup over its WebSocket, and the overlay's settings. */
    val fantasy: FantasyModel by lazy {
        FantasyModel(BridgeStore(this), http, BuildConfig.VERSION_NAME, MainScope())
    }

    /** Channel logos come through the same client. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
            .crossfade(true)
            .build()

    companion object {
        val USER_AGENT = "Couchside/${BuildConfig.VERSION_NAME} (Android TV)"
    }
}
