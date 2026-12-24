package com.buddyhug.couchside.core.karaoke

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** A karaoke video the bridge found on YouTube (docs/bridge-api.md, Karaoke videos). */
@Serializable
data class KaraokeVideo(val id: String, val title: String, val channel: String = "", val durationMs: Long = 0) {
    /** "Sing House · 4:13" */
    val line: String
        get() {
            val s = durationMs / 1000
            return listOf(channel, if (s > 0) "%d:%02d".format(s / 60, s % 60) else "").filter { it.isNotBlank() }.joinToString(" · ")
        }
}

@Serializable
data class KaraokeVideoList(val videos: List<KaraokeVideo> = emptyList()) {
    companion object {
        fun decode(body: String): KaraokeVideoList? = decodeKaraoke(serializer(), body)
    }
}

/** What YouTube's player says about itself, read from the page a few times a second. Times are in seconds, as YouTube gives them. */
@Serializable
data class YouTubeStatus(val state: Int = UNSTARTED, val at: Double = 0.0, val length: Double = 0.0, val error: Int = 0) {
    val playing: Boolean get() = state == PLAYING
    val ended: Boolean get() = state == ENDED
    val positionMs: Long get() = (at * 1000).toLong()
    val durationMs: Long get() = (length * 1000).toLong()

    /** Why the video won't play, in words to show; null while it's fine. */
    val problem: String?
        get() = when (error) {
            0 -> null
            100 -> "This video is gone from YouTube. Pick another one."
            101, 150 -> "This video's owner doesn't let it play outside YouTube. Pick another one."
            NO_NETWORK -> "YouTube's player didn't load. Check the TV's internet connection."
            else -> "YouTube can't play this video here (error $error). Pick another one."
        }

    companion object {
        const val UNSTARTED = -1
        const val ENDED = 0
        const val PLAYING = 1

        /** Ours, not YouTube's: the player's script never arrived. */
        const val NO_NETWORK = -1

        fun decode(body: String): YouTubeStatus? = decodeKaraoke(serializer(), body)
    }
}

/** The page that holds YouTube's own player, for the TV's web view. */
object YouTubePage {
    /** YouTube wants an app to say who it is by its application id, as the page's address (error 153 without it). */
    const val ORIGIN = "https://com.buddyhug.couchside"

    /**
     * Run in every frame before its page is, on a TV with no hardware for AV1. A web view says it plays AV1 and
     * VP9 either way, and YouTube then sends those: the processor has to work out every picture, and the whole TV
     * stalls. Told the truth, YouTube sends H.264, which every TV has hardware for. The sound may stay as it was.
     */
    const val ONLY_H264 = """(function(){
var heavy=/av01|av1|vp0?9|vp0?8/i;
var types=window.MediaSource&&MediaSource.isTypeSupported;
if(types)MediaSource.isTypeSupported=function(t){return !heavy.test(t)&&types.call(MediaSource,t)};
var managed=window.ManagedMediaSource&&ManagedMediaSource.isTypeSupported;
if(managed)ManagedMediaSource.isTypeSupported=function(t){return !heavy.test(t)&&managed.call(ManagedMediaSource,t)};
var can=HTMLMediaElement.prototype.canPlayType;
HTMLMediaElement.prototype.canPlayType=function(t){return heavy.test(t)?'':can.call(this,t)};
var caps=window.MediaCapabilities&&MediaCapabilities.prototype;
if(caps){var info=caps.decodingInfo;
caps.decodingInfo=function(c){return c&&c.video&&heavy.test(c.video.contentType)?Promise.resolve({supported:false,smooth:false,powerEfficient:false,configuration:c}):info.call(this,c)}}
})()"""

    private val ID = Regex("[A-Za-z0-9_-]{11}")

    fun isVideoId(id: String): Boolean = ID.matches(id)

    /** Only the player, filling the page, with nothing over it. `couchsideStatus()` gives a [YouTubeStatus]. */
    fun html(videoId: String): String {
        require(isVideoId(videoId)) { "not a YouTube video id" }
        return """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body,#p{margin:0;width:100%;height:100%;background:#000;overflow:hidden;border:0}</style></head><body><div id="p"></div><script>
var player=null,ready=false,err=0;
function onYouTubeIframeAPIReady(){player=new YT.Player('p',{width:'100%',height:'100%',videoId:'$videoId',
playerVars:{autoplay:1,playsinline:1,rel:0,fs:0,origin:'$ORIGIN'},
events:{onReady:function(){ready=true;player.playVideo()},onError:function(e){err=e.data}}})}
function couchsideStatus(){return ready?{state:player.getPlayerState(),at:player.getCurrentTime()||0,length:player.getDuration()||0,error:err}:{error:err}}
function play(){if(ready)player.playVideo()}
function pause(){if(ready)player.pauseVideo()}
function buttons(){if(ready)player.getIframe().focus()}
</script><script src="https://www.youtube.com/iframe_api" onerror="err=${YouTubeStatus.NO_NETWORK}"></script></body></html>"""
    }
}

/**
 * A just-for-fun score for songs with no notes, such as YouTube videos: out of 10,000, for how much the
 * singer sings and how steadily they hold their notes. It can't tell whether they're the right notes.
 */
class PartyScorer {
    private val recent = ArrayDeque<Double>()
    private var points = 0.0
    private var lastMs: Long? = null

    /** What the mic heard at song time [ms]: [midi], null for silence. Call it only while the song plays. */
    fun hear(ms: Long, midi: Double?) {
        val step = lastMs?.let { ms - it } ?: 0
        lastMs = ms
        if (midi == null) {
            recent.clear()
            return
        }
        recent += midi
        if (recent.size > WINDOW) recent.removeFirst()
        // A jump in the song, or no time gone by (an ad, or the video loading): nothing sung.
        if (step !in 1..500) return
        points += step * (0.4 + 0.6 * steadiness())
    }

    /** 1 when the last notes sit on one scale of semitones, near 0 when the voice slides about like speech. */
    private fun steadiness(): Double {
        if (recent.size < 4) return 0.0
        val x = recent.sumOf { cos(2 * PI * it) }
        val y = recent.sumOf { sin(2 * PI * it) }
        return hypot(x, y) / recent.size
    }

    /** Singing steadily through [FULL_SHARE] of a song [durationMs] long is a full score: songs have breaks. */
    fun score(durationMs: Long): Int =
        if (durationMs <= 0) 0 else (10_000 * points / (durationMs * FULL_SHARE)).roundToInt().coerceIn(0, 10_000)

    private companion object {
        const val WINDOW = 40
        const val FULL_SHARE = 0.45
    }
}

internal fun <T> decodeKaraoke(serializer: kotlinx.serialization.KSerializer<T>, body: String): T? = try {
    BridgeProtocol.json.decodeFromString(serializer, body)
} catch (_: SerializationException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
