package com.buddyhug.couchside.core.playback

/**
 * Back still belongs to Android until a long press returns to the live player. Keep eating
 * that particular press through key-up, even though the new player has its own Back handler.
 */
class LiveReturnKey {
    enum class Result { PASS, OPEN, CONSUME }

    private var armed: Long? = null
    private var consumed: Long? = null

    fun handle(
        press: Long,
        firstDown: Boolean,
        up: Boolean,
        longPress: Boolean,
        cancelled: Boolean,
        available: Boolean,
    ): Result {
        if (firstDown) {
            armed = press.takeIf { available && !cancelled }
            consumed = null
            return Result.PASS
        }
        if (consumed == press) {
            if (up) consumed = null
            return Result.CONSUME
        }
        if (armed != press) return Result.PASS
        if (up || cancelled || !available) armed = null
        if (cancelled || !available || !longPress) return Result.PASS
        armed = null
        if (!up) consumed = press
        return Result.OPEN
    }
}
