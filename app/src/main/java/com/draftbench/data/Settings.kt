package com.draftbench.data

import android.content.Context

/**
 * App-wide preferences.
 *
 * SharedPreferences rather than DataStore: this is a handful of booleans read on
 * the main thread at composition time, and DataStore's coroutine API would buy
 * nothing here except ceremony.
 */
object Settings {

    private const val PREFS = "draftbench.settings"

    private const val KEY_BATTERY = "battery_saver"
    private const val KEY_GESTURES = "gestures"
    private const val KEY_REDUCED_MOTION = "reduced_motion"
    private const val KEY_KEEP_AWAKE = "keep_awake"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var Context.batterySaver: Boolean
        get() = prefs(this).getBoolean(KEY_BATTERY, false)
        set(value) { prefs(this).edit().putBoolean(KEY_BATTERY, value).apply() }

    var Context.gesturesEnabled: Boolean
        get() = prefs(this).getBoolean(KEY_GESTURES, true)
        set(value) { prefs(this).edit().putBoolean(KEY_GESTURES, value).apply() }

    var Context.reducedMotion: Boolean
        get() = prefs(this).getBoolean(KEY_REDUCED_MOTION, false)
        set(value) { prefs(this).edit().putBoolean(KEY_REDUCED_MOTION, value).apply() }

    var Context.keepAwake: Boolean
        get() = prefs(this).getBoolean(KEY_KEEP_AWAKE, true)
        set(value) { prefs(this).edit().putBoolean(KEY_KEEP_AWAKE, value).apply() }

    /**
     * Preview resolution used by live previews and estimates. Battery saver drops
     * it, which is most of the saving: previews re-render on every slider move.
     */
    fun previewEdge(context: Context): Int = if (context.batterySaver) 420 else 720
}
