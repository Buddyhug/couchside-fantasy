package com.buddyhug.couchside.ui

import android.content.Context
import android.content.Intent
import android.os.Process
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.backup.Backup
import com.buddyhug.couchside.core.backup.BackupServer
import com.buddyhug.couchside.data.BackupStore
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException
import kotlin.system.exitProcess

/**
 * Shows the address and code of the backup page ([BackupServer]), which a phone
 * or computer on the same network opens. The page is served while this screen is open.
 */
@Composable
internal fun BackupScreen(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val view = LocalView.current
    var shut by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    val done = remember { FocusRequester() }

    DisposableEffect(Unit) {
        val store = BackupStore(context)
        val server = BackupServer(
            export = { password -> Backup.seal(store.read(), password) },
            restore = { file, password -> store.write(Backup.open(file, password)) },
            restored = { view.postDelayed({ restart(context) }, 1_500) },
            locked = { view.post { shut = true } },
        )
        val port = server.start()
        address = localAddress()?.let { "http://$it:$port" }
        code = server.code
        // The screensaver would cover the code while it's being typed elsewhere.
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            server.close()
        }
    }
    LaunchedEffect(Unit) { done.requestFocus() }

    Column(
        Modifier.fillMaxSize().padding(start = 96.dp, end = 96.dp, top = 48.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenTitle("Backup & restore", "Settings")
        when {
            shut -> Message("Too many wrong codes. Go back and open this screen again for a new one.")
            address == null -> Message("Connect the TV to your home network first.")
            else -> {
                Message("On a phone or computer on the same Wi-Fi, open this address:")
                Text(address.orEmpty(), color = Palette.cream, fontSize = 34.sp)
                Message("Then type this code:")
                Text(code, color = Palette.cream, fontSize = 46.sp, letterSpacing = 8.sp)
                Message(
                    "There you can save a backup of your sources, logins, favorites and settings, or restore one. " +
                        "The page isn't encrypted on the way, so use your own network. It closes when you leave this screen.",
                )
            }
        }
        ActionButton("Done", onClick = onClose, modifier = Modifier.focusRequester(done))
    }
}

/** This TV's address on the home network. */
private fun localAddress(): String? = try {
    NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { it.isUp && !it.isLoopback }
        // The home network's cable or Wi-Fi, ahead of a VPN's.
        .sortedBy { if (it.name.startsWith("eth") || it.name.startsWith("wlan")) 0 else 1 }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        ?.hostAddress
} catch (e: SocketException) {
    null
}

/** Starts Couchside afresh, so it reads what was just restored. */
private fun restart(context: Context) {
    val intent = context.packageManager.getLeanbackLaunchIntentForPackage(context.packageName)
        ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
    intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    intent?.let(context::startActivity)
    Process.killProcess(Process.myPid())
    exitProcess(0)
}
