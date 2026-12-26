package com.buddyhug.couchside.karaoke

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.karaoke.BeatTest
import com.buddyhug.couchside.core.karaoke.CoachProgress
import com.buddyhug.couchside.core.karaoke.KaraokeHandover
import com.buddyhug.couchside.core.karaoke.KaraokeScore
import com.buddyhug.couchside.core.karaoke.KaraokeWords
import com.buddyhug.couchside.core.karaoke.VoiceMix
import com.buddyhug.couchside.core.profile.ViewerProfiles
import kotlinx.serialization.SerializationException

/**
 * Who sings on this TV, with their voice settings and scoreboards, and how late its speakers and mic are.
 * The people are Couchside's profiles; everything else is kept here, and starts as Couchside had it.
 */
class KaraokeModel(context: Context) {
    private val prefs = context.getSharedPreferences("karaoke", Context.MODE_PRIVATE)

    var profiles: ViewerProfiles by mutableStateOf(ViewerProfiles.fromJson(prefs.getString(KEY_PROFILES, null)) ?: ViewerProfiles.starting(""))
        private set

    /** How far behind this TV's speakers are, in ms: the words, notes and score wait that long. */
    var karaokeDelayMs: Int by mutableIntStateOf(prefs.getInt(KEY_DELAY, 0))
        private set

    /** How long the mic's sound takes to reach the TV, in ms: the score allows for it. */
    var karaokeMicDelayMs: Int by mutableIntStateOf(prefs.getInt(KEY_MIC_DELAY, 0))
        private set

    /** What the singing coach keeps about the profile in use. */
    var coach: CoachProgress by mutableStateOf(readCoach())
        private set

    /** Takes Couchside's profiles as they are now, and the first time its karaoke settings and scores too. */
    fun take(from: KaraokeHandover) {
        val theirs = from.profiles ?: return
        if (prefs.contains(KEY_PROFILES)) {
            keep(profiles.following(theirs))
            return
        }
        prefs.edit().apply { from.wordShifts.forEach { (video, ms) -> putInt(KEY_WORDS + video, ms) } }.apply()
        setKaraokeDelay(from.delayMs)
        setKaraokeMicDelay(from.micDelayMs)
        keep(theirs)
    }

    fun switchTo(profileId: String) = keep(profiles.switchedTo(profileId))

    fun setKaraokeWords(words: KaraokeWords) = keep(profiles.settingKaraokeWords(profiles.activeId, words))

    /** How loud the original singer is on split songs. */
    fun setKaraokeVocals(percent: Int) = keep(profiles.settingKaraokeVocals(profiles.activeId, percent))

    fun setKaraokeMix(mix: VoiceMix, scored: Boolean) = keep(profiles.settingKaraokeMix(profiles.activeId, mix, scored))

    fun setKaraokeDelay(ms: Int) {
        karaokeDelayMs = BeatTest.clamp(ms)
        prefs.edit().putInt(KEY_DELAY, karaokeDelayMs).apply()
    }

    fun setKaraokeMicDelay(ms: Int) {
        karaokeMicDelayMs = BeatTest.clamp(ms)
        prefs.edit().putInt(KEY_MIC_DELAY, karaokeMicDelayMs).apply()
    }

    /** How much later than timed the words of the YouTube video [videoId] show, in ms, as last set beside it. */
    fun karaokeWordShift(videoId: String): Int = prefs.getInt(KEY_WORDS + videoId, 0)

    fun setKaraokeWordShift(videoId: String, ms: Int) {
        prefs.edit().apply { if (ms == 0) remove(KEY_WORDS + videoId) else putInt(KEY_WORDS + videoId, ms) }.apply()
    }

    /** Puts a song on the singer's scoreboard. True when it's their best at that song. */
    fun addKaraokeScore(score: KaraokeScore): Boolean {
        val after = profiles.addingKaraokeScore(score)
        if (after === profiles) return false
        keep(after)
        return true
    }

    fun clearKaraokeScores(profileId: String) = keep(profiles.clearingKaraokeScores(profileId))

    fun keepCoach(progress: CoachProgress) {
        coach = progress
        prefs.edit().putString(KEY_COACH + profiles.activeId, BridgeProtocol.json.encodeToString(CoachProgress.serializer(), progress)).apply()
    }

    private fun readCoach(): CoachProgress = try {
        prefs.getString(KEY_COACH + profiles.activeId, null)?.let { BridgeProtocol.json.decodeFromString(CoachProgress.serializer(), it) }
    } catch (_: SerializationException) {
        null
    } ?: CoachProgress()

    private fun keep(book: ViewerProfiles) {
        val switched = book.activeId != profiles.activeId
        profiles = book
        prefs.edit().putString(KEY_PROFILES, book.toJson()).apply()
        if (switched) coach = readCoach()
    }

    private companion object {
        const val KEY_PROFILES = "profiles"
        const val KEY_DELAY = "delay_ms"
        const val KEY_MIC_DELAY = "mic_delay_ms"
        const val KEY_WORDS = "words_"
        const val KEY_COACH = "coach_"
    }
}
