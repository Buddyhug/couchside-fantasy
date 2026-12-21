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
import com.buddyhug.couchside.data.WatchProgressStore
import com.buddyhug.couchside.data.ViewingPrefs
import com.buddyhug.couchside.data.WatchlistStore
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import kotlinx.coroutines.MainScope
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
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

    /**
     * Dedicated HTTP client for live video streams (single player and multiview).
     * Uses its own Dispatcher and ConnectionPool so live segments never queue
     * behind Coil logos, EPG fetches, or channel-list downloads on the same host,
     * forces HTTP/1.1 to avoid Nginx/Xtream HTTP/2 flow-control stalls, and uses
     * a short keep-alive window so stale edge sockets don't hang reads.
     */
    val streamHttp: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(8, 30, TimeUnit.SECONDS))
            .protocols(listOf(Protocol.HTTP_1_1))
            .retryOnConnectionFailure(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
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
        AppModel(
            SourceStore(this),
            ChannelEditStore(this, scope),
            RecentChannelStore(this, scope),
            OkHttpGetting(http, cacheDir),
            scope,
            watchProgressStore = WatchProgressStore(this),
            watchlistStore = WatchlistStore(this),
            viewingPrefs = ViewingPrefs(this),
        )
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
