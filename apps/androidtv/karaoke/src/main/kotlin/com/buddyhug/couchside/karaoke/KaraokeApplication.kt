package com.buddyhug.couchside.karaoke

import android.app.Application
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Holds what lives as long as the app. */
class KaraokeApplication : Application() {
    /** For the bridge and its song files. No logging: requests carry this TV's sign-in. */
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    val couchside by lazy { CouchsideLink(this) }
    val model by lazy { KaraokeModel(this) }
    val bridge by lazy { KaraokeBridge(http) { (couchside.ask() as? CouchsideLink.Answer.Has)?.handover } }
}
