package com.uacspoofer.mobile.core

import android.content.Context

/**
 * Keeps [ConnectionStateStore.connectedSinceMs] on disk so the home timer survives the UI being
 * recreated or the app process being restarted while the tunnel service is still running.
 */
object SessionStartStore {
    private const val PREFS = "mooshvpn_session_v1"
    private const val KEY = "connected_since_ms"

    /** A saved start is only trusted for this long (a stale file never inflates a new session). */
    const val MAX_AGE_MS = 7L * 24 * 3600_000L

    /** Pure: the saved start to restore, or 0. */
    fun restorable(savedMs: Long, nowMs: Long, serviceAlive: Boolean): Long =
        if (serviceAlive && savedMs > 0L && savedMs <= nowMs && nowMs - savedMs <= MAX_AGE_MS) savedMs else 0L

    fun read(context: Context): Long =
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY, 0L) }.getOrDefault(0L)

    fun write(context: Context, ms: Long) {
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY, ms.coerceAtLeast(0L)).apply() }
    }
}
