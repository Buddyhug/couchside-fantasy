package com.buddyhug.couchside

import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Process
import androidx.compose.ui.text.font.createFontFamilyResolver
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import com.buddyhug.couchside.core.xtream.ListRefresh
import com.buddyhug.couchside.core.xtream.RefreshEvery
import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamException
import com.buddyhug.couchside.core.xtream.XtreamFiles
import com.buddyhug.couchside.data.BridgeStore
import com.buddyhug.couchside.data.CrashLog
import com.buddyhug.couchside.data.OkHttpGetting
import com.buddyhug.couchside.data.ProfileLibrary
import com.buddyhug.couchside.data.SourceStore
import com.buddyhug.couchside.data.ViewingPrefs
import com.buddyhug.couchside.data.pictureLoader
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.FirstLists
import com.buddyhug.couchside.model.SavedState
import com.buddyhug.couchside.ui.Quicksand
import com.buddyhug.couchside.ui.heroPicture
import com.buddyhug.couchside.refresh.RefreshJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Holds what lives as long as the app: the HTTP clients and the models. */
class CouchsideApplication : Application(), SingletonImageLoader.Factory {
    /**
     * Making the window takes Android a while. What the first screen needs is read on other threads
     * meanwhile, in the order it's needed, and the main thread only waits for what isn't here when it
     * gets to it. It's slow for its size: some of what's saved is sealed with a key in the Shield's
     * Keystore, and an HTTP client reads the certificates Android trusts.
     */
    override fun onCreate() {
        super.onCreate()
        // The process that only answers Couchside Karaoke needs none of this.
        if (isHandover()) return
        crashes.watch()
        val lists = FutureTask { FirstLists.read(files, saved, viewingPrefs.channelFilter) }
        firstLists = lists
        thread(name = "opening-saved") {
            session?.value?.pairing
            saved
            lists.run()
            inTime(lists)?.picture?.let(::readPicture)
        }
        thread(name = "opening-network") {
            streamHttp
            runBlocking { createFontFamilyResolver(this@CouchsideApplication).preload(Quicksand) }
        }
    }

    private fun isHandover(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) {
            getProcessName()
        } else {
            getSystemService(ActivityManager::class.java).runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName
        }
        return name?.endsWith(":handover") == true
    }

    /**
     * For provider APIs, guides, logos and streams alike. It has no logging:
     * stream and API addresses carry logins. Requests go out as Couchside,
     * unless they ask as another player (a source's [com.buddyhug.couchside.core.PlayerAgent]).
     */
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .apply {
                if (BuildConfig.BUILD_TYPE == "suite") {
                    proxy(java.net.Proxy.NO_PROXY)
                    followRedirects(false)
                    addInterceptor { chain ->
                        val url = chain.request().url
                        if (url.scheme != "http" || url.host != "127.0.0.1" || url.port != 18787) {
                            throw java.io.IOException("Outside the USB lab")
                        }
                        chain.proceed(chain.request())
                    }
                }
            }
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
     * a short keep-alive window so stale edge sockets don't hang reads. The rest is [http]'s,
     * down to the certificates it has read.
     */
    val streamHttp: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
        http.newBuilder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(8, 30, TimeUnit.SECONDS))
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val scope by lazy { MainScope() }
    private val sources by lazy { SourceStore(this) }
    private val profiles by lazy { ProfileLibrary(this, scope) }
    private val viewingPrefs by lazy { ViewingPrefs(this) }
    private val files by lazy { XtreamFiles(File(cacheDir, "lists")) }
    private val saved by lazy { SavedState.read(sources, profiles) }

    /** Why the app last closed by itself, for Settings. */
    val crashes by lazy { CrashLog(this, BuildConfig.VERSION_NAME) }

    /** Read as the app opens, and let go once [model] has them. */
    private var firstLists: FutureTask<FirstLists>? = null

    /** Whether Couchside is on screen: then it asks for what's shown itself, and [refreshLists] keeps out of the way. */
    var onScreen = false
        set(value) {
            field = value
            if (value) refreshing?.cancel()
        }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Android 11 also reports running-low and running-critical while the TV is visible.
        if (modelLazy.isInitialized() && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            model.trimCatalogs()
        }
    }

    private var refreshing: Job? = null

    /**
     * Asks again for the lists of the sources that a profile shows, for [RefreshJob], and calls
     * [done] when that's over, or the app came on screen or [stopRefresh] ended it. Call it on the
     * main thread.
     */
    fun refreshLists(done: () -> Unit) {
        val open = if (modelLazy.isInitialized()) model else null
        refreshing = scope.launch {
            try {
                val came = withContext(Dispatchers.IO) {
                    val profiles = (open?.profiles ?: saved.profiles).profiles
                    val sources = (open?.savedSources ?: saved.sources.orEmpty()).filter { source -> profiles.any { it.showsSource(source.id) } }
                    val getting = OkHttpGetting(http, cacheDir)
                    ListRefresh(files, { XtreamClient(it.xtream ?: throw XtreamException.MissingLogin, getting.askingAs(it.player)) }).run(sources)
                }
                if (came > 0) RefreshJob.finished(this@CouchsideApplication)
            } finally {
                // This can be the process the app opens in next, so what it has in memory is brought up to date.
                if (modelLazy.isInitialized()) {
                    model.takeNewerLists()
                } else {
                    val lists = FutureTask { FirstLists.read(files, saved, viewingPrefs.channelFilter) }
                    firstLists = lists
                    thread(name = "refreshed-lists") { lists.run() }
                }
                done()
            }
        }
    }

    fun stopRefresh() {
        refreshing?.cancel()
    }

    val refreshEvery: RefreshEvery get() = viewingPrefs.refreshEvery

    val model: AppModel get() = modelLazy.value

    private val modelLazy = lazy {
        AppModel(sources, profiles, OkHttpGetting(http, cacheDir), scope, files, saved, firstLists?.let(::inTime), viewingPrefs)
            .also { firstLists = null }
    }

    /**
     * What the first screen shows, if it's read or nearly. It's worth a short wait: without it, the
     * first frame is a page that's still loading. The page loads all the same when reading it failed.
     */
    private fun inTime(lists: FutureTask<FirstLists>): FirstLists? = try {
        lists.get(FIRST_LISTS_MS, TimeUnit.MILLISECONDS)
    } catch (e: Exception) {
        null
    }

    /** Keep even the pairing store and its Keystore alias out of the standalone build. */
    private class ConnectedSession(app: CouchsideApplication) {
        private val bridge = BridgeStore(app)
        val pairing by lazy { bridge.load() }
        val model by lazy { FantasyModel(bridge, pairing, app.http, BuildConfig.VERSION_NAME, MainScope()) }
    }

    private val session = if (IPTV_ONLY) null else lazy { ConnectedSession(this) }
    val fantasy: FantasyModel get() = checkNotNull(session) { "The IPTV player has no bridge" }.value.model

    /** Has the hero's first picture in memory by the time it shows, if it's on the Shield. */
    private fun readPicture(url: String) {
        val request = heroPicture(this, url).newBuilder().networkCachePolicy(CachePolicy.DISABLED).build()
        runBlocking { SingletonImageLoader.get(this@CouchsideApplication).execute(request) }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = pictureLoader(context, http)

    companion object {
        val USER_AGENT = "Couchside/${BuildConfig.VERSION_NAME} (Android TV)"

        private const val FIRST_LISTS_MS = 100L
    }
}
