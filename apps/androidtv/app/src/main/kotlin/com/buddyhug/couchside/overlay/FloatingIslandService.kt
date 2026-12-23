package com.buddyhug.couchside.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import com.buddyhug.couchside.CouchsideApplication
import com.buddyhug.couchside.MainActivity
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.IslandSpot
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.SpoilerBuffer
import com.buddyhug.couchside.core.fantasy.SpoilerShield
import com.buddyhug.couchside.ui.NflTeamThemes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Lightweight Android TV system overlay service (`SYSTEM_ALERT_WINDOW`) that keeps
 * Couchside's compact Fantasy Island visible while watching external streaming apps
 * on the Shield (Prime Video, YouTube TV, Peacock, Sunday Ticket).
 *
 * Non-focusable and non-touchable so it never steals D-pad focus from the active app.
 */
class FloatingIslandService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val spoilerBuffer = SpoilerBuffer()
    private var windowManager: WindowManager? = null
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var backgroundDrawable: GradientDrawable? = null
    private var scoreView: TextView? = null
    private var metaView: TextView? = null
    private var alertView: TextView? = null
    private var appliedSpot: IslandSpot? = null
    private var appliedThemeKey: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Always satisfy startForeground() on Android 8+ before stopping if overlay permission was revoked.
        startForegroundNotification()
        if (!canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val app = application as CouchsideApplication
        app.fantasy.setFloatingOverlayActive(true)
        attachOverlay(app)
        observeFantasy(app)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        (application as? CouchsideApplication)?.fantasy?.setFloatingOverlayActive(false)
        rootView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
                // Already detached.
            }
        }
        rootView = null
        spoilerBuffer.clear()
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Floating Fantasy Island",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps your Couchside fantasy score visible over other TV apps"
            setShowBadge(false)
        }
        manager?.createNotificationChannel(channel)

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Couchside Fantasy Island")
            .setContentText("Showing live matchup over other apps")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun attachOverlay(app: CouchsideApplication) {
        val wm = getSystemService(WindowManager::class.java) ?: return
        windowManager = wm
        val settings = app.fantasy.settings
        val leagueTheme = settings.leagueTheme

        val bg = GradientDrawable().apply {
            cornerRadius = dp(24f).toFloat()
            setColor(if (leagueTheme) Color.argb(230, 24, 15, 9) else Color.argb(224, 6, 8, 12))
            setStroke(dp(1f), if (leagueTheme) Color.argb(72, 255, 226, 186) else Color.argb(48, 255, 255, 255))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            visibility = View.GONE
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val score = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (leagueTheme) Color.rgb(255, 201, 60) else Color.rgb(60, 240, 160))
        }
        val meta = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (leagueTheme) Color.rgb(201, 174, 146) else Color.rgb(138, 149, 168))
            setPadding(dp(10f), 0, 0, 0)
        }
        topRow.addView(score)
        topRow.addView(meta)

        val alert = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 77, 109))
            setPadding(0, dp(3f), 0, 0)
            visibility = View.GONE
        }

        container.addView(topRow)
        container.addView(alert)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = gravityFor(settings.islandSpot)
            x = dp(24f)
            y = dp(20f)
        }

        wm.addView(container, params)
        rootView = container
        layoutParams = params
        backgroundDrawable = bg
        scoreView = score
        metaView = meta
        alertView = alert
        applyAppearance(settings.leagueTheme, settings.nflTeamTheme, settings.islandSpot, settings.islandBackdropAlpha)
    }

    private fun applyAppearance(leagueTheme: Boolean, nflTeamCode: String?, spot: IslandSpot, backdropAlpha: Float) {
        val themeKey = "$leagueTheme:${nflTeamCode.orEmpty()}:$backdropAlpha"
        if (themeKey != appliedThemeKey) {
            appliedThemeKey = themeKey
            val team = if (leagueTheme) null else NflTeamThemes.byCode(nflTeamCode)
            backgroundDrawable?.apply {
                setColor(
                    when {
                        leagueTheme -> Color.argb((230 * backdropAlpha).toInt(), 24, 15, 9)
                        team != null -> (team.surfaceTint.toArgb() and 0x00FFFFFF) or ((230 * backdropAlpha).toInt() shl 24)
                        else -> Color.argb((224 * backdropAlpha).toInt(), 6, 8, 12)
                    },
                )
                setStroke(
                    dp(1f),
                    when {
                        leagueTheme -> Color.argb(72, 255, 226, 186)
                        team != null -> (team.primary.toArgb() and 0x00FFFFFF) or (110 shl 24)
                        else -> Color.argb(48, 255, 255, 255)
                    },
                )
            }
            scoreView?.setTextColor(
                when {
                    leagueTheme -> Color.rgb(255, 201, 60)
                    team != null -> team.primary.toArgb()
                    else -> Color.rgb(60, 240, 160)
                },
            )
            metaView?.setTextColor(
                if (leagueTheme) Color.rgb(201, 174, 146) else Color.rgb(138, 149, 168),
            )
        }
        if (spot != appliedSpot) {
            appliedSpot = spot
            val view = rootView
            val params = layoutParams
            if (view != null && params != null) {
                params.gravity = gravityFor(spot)
                try {
                    windowManager?.updateViewLayout(view, params)
                } catch (_: Exception) {
                    // View not attached.
                }
            }
        }
    }

    private fun observeFantasy(app: CouchsideApplication) {
        serviceScope.launch {
            app.fantasy.store.state.collect { raw ->
                spoilerBuffer.record(raw, Instant.now())
                render(app, raw)
            }
        }
        serviceScope.launch {
            while (isActive) {
                delay(1_000L)
                render(app, app.fantasy.store.state.value)
            }
        }
    }

    private fun render(app: CouchsideApplication, raw: FantasyState) {
        val container = rootView ?: return
        val settings = app.fantasy.settings
        applyAppearance(settings.leagueTheme, settings.nflTeamTheme, settings.islandSpot, settings.islandBackdropAlpha)
        val delaySec = if (settings.spoilerShield) {
            if (settings.delayOverrideSec > 0) settings.delayOverrideSec else SpoilerShield.DEFAULT_IPTV_DELAY_SEC
        } else {
            0
        }
        val state = spoilerBuffer.displayed(raw, delaySec, Instant.now())
        val matchup = state.matchup
        if (matchup == null) {
            container.showing(View.GONE)
            return
        }
        container.showing(View.VISIBLE)
        val marks = settings.leagueTheme
        val leftMark = if (marks) "😂 " else ""
        val rightMark = if (marks) " 💩" else ""
        scoreView?.showing("$leftMark${FantasyText.points(matchup.me.points)} – ${FantasyText.points(matchup.opp.points)}$rightMark")
        metaView?.showing("${matchup.winChance}% WIN")

        val redZoneStarter = matchup.me.starters.firstOrNull { it.state == PlayerState.RedZone }
        val latestScore = state.changes.firstOrNull()
        val line = when {
            redZoneStarter != null -> "🔴 ${redZoneStarter.name} in the red zone"
            latestScore != null -> "${if (latestScore.mine) "▲" else "▼"} ${latestScore.name} ${FantasyText.delta(latestScore.delta)}"
            else -> null
        }
        alertView?.apply {
            if (line != null) {
                showing(line)
                showing(View.VISIBLE)
            } else {
                showing(View.GONE)
            }
        }
    }

    // This runs every second over whatever app is in front. Setting a TextView's text, even to
    // the same words, makes Android measure and lay the island out again, so only what changed
    // is set.
    private fun TextView.showing(value: String) {
        if (text?.toString() != value) text = value
    }

    private fun View.showing(value: Int) {
        if (visibility != value) visibility = value
    }

    private fun gravityFor(spot: IslandSpot): Int = when (spot) {
        IslandSpot.TopLeft -> Gravity.TOP or Gravity.START
        IslandSpot.TopCenter -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
        IslandSpot.TopRight -> Gravity.TOP or Gravity.END
        IslandSpot.MiddleLeft -> Gravity.CENTER_VERTICAL or Gravity.START
        IslandSpot.MiddleCenter -> Gravity.CENTER
        IslandSpot.MiddleRight -> Gravity.CENTER_VERTICAL or Gravity.END
        IslandSpot.BottomLeft -> Gravity.BOTTOM or Gravity.START
        IslandSpot.BottomCenter -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        IslandSpot.BottomRight -> Gravity.BOTTOM or Gravity.END
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()

    companion object {
        private const val CHANNEL_ID = "couchside_floating_island"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_STOP = "com.buddyhug.couchside.overlay.STOP"

        fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

        fun permissionIntent(context: Context): Intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun start(context: Context) {
            if (!canDrawOverlays(context)) return
            val intent = Intent(context, FloatingIslandService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingIslandService::class.java))
        }
    }
}
