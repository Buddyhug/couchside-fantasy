package com.buddyhug.couchside.data

import android.content.Context
import com.buddyhug.couchside.core.fantasy.BridgeSettings

/**
 * Keeps [BridgeSettings] in a file encrypted like the sources ([SealedFile]),
 * since the device token is a sign-in.
 */
class BridgeStore(context: Context) {
    private val file = SealedFile(context, "bridge.bin", "couchside.bridge")

    /** The saved settings, or the defaults when there are none or they can't be read. */
    fun load(): BridgeSettings {
        val plain = try {
            file.read()
        } catch (e: Exception) {
            // A key the Keystore lost, or a damaged file: start over and pair again.
            null
        } ?: return BridgeSettings()
        return BridgeSettings.fromJson(String(plain, Charsets.UTF_8))
    }

    fun save(settings: BridgeSettings) {
        file.write(settings.toJson().toByteArray(Charsets.UTF_8))
    }
}
