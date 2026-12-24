package com.buddyhug.couchside.refresh

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import com.buddyhug.couchside.CouchsideApplication
import com.buddyhug.couchside.core.xtream.ListRefresh
import com.buddyhug.couchside.core.xtream.RefreshEvery
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Has Android start Couchside, with nothing on screen, to ask the sources for their lists again
 * ([ListRefresh]). Each run plans the next one, so overnight can be at a time of day, and turning it
 * on doesn't start one right away. While the app is on screen it asks for what's shown itself, so a
 * run that comes up then is put off. Android can run it late, but not without a network.
 *
 * It's Android's own JobScheduler, not WorkManager: one job needs no library and no database, which
 * would be opened each time the app starts.
 */
class RefreshJob : JobService() {
    private var running: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as CouchsideApplication
        if (app.onScreen) {
            planAfter(LATER)
            return false
        }
        running = params
        app.refreshLists {
            // Android has already ended it when it's not running any more.
            if (running === params) {
                running = null
                jobFinished(params, false)
                planAfter(null)
            }
        }
        return true
    }

    /** Android needs it to end, as when the network went or it took too long. What came is kept. */
    override fun onStopJob(params: JobParameters): Boolean {
        if (running == null) return false
        running = null
        (application as CouchsideApplication).stopRefresh()
        planAfter(LATER)
        return false
    }

    /**
     * Plans the next run once Android has heard that this one ended, which goes through the main
     * thread's queue too: planning a job that's still running ends it as if it had been stopped.
     */
    private fun planAfter(after: Duration?) {
        val app = application as CouchsideApplication
        Handler(Looper.getMainLooper()).post { plan(app, app.refreshEvery, after) }
    }

    companion object {
        /** `adb shell cmd jobscheduler run -f com.buddyhug.couchside 1` runs it now. */
        private const val ID = 1
        private const val EVERY = "every"
        private const val PREFS = "couchside_refresh"
        private const val LAST = "last_finished"
        private val LATER: Duration = Duration.ofHours(1)

        /** Plans the next run in place of any that's planned, [after] a while or when [every] says, or none for off. */
        fun plan(context: Context, every: RefreshEvery, after: Duration? = null) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val now = Instant.now()
            val next = every.nextRun(now, ZoneId.systemDefault())
            if (next == null) {
                scheduler.cancel(ID)
                return
            }
            scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, RefreshJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency((after ?: Duration.between(now, next)).toMillis())
                    .setPersisted(true)
                    .setExtras(PersistableBundle().apply { putString(EVERY, every.key) })
                    .build(),
            )
        }

        /** Plans a run unless one is planned for [every] already, as the first time and after a backup was restored. */
        fun keepPlanned(context: Context, every: RefreshEvery) {
            val planned = context.getSystemService(JobScheduler::class.java).getPendingJob(ID)?.extras?.getString(EVERY)
            if (planned != every.key && !(planned == null && every == RefreshEvery.OFF)) plan(context, every)
        }

        fun finished(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(LAST, System.currentTimeMillis()).apply()
        }

        /** When lists last came while the app was closed. */
        fun lastFinished(context: Context): Instant? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(LAST, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
    }
}
