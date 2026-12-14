package com.codespace.ide.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager

/**
 * 2026-12-14 (owner): "the optimization exemption once".
 *
 * The keep-alive in [BackendWarmup] pings every 10 minutes, but Android Doze defers a backgrounded
 * process' work, so on a sleeping phone the ping can slip past Render's 15 minute idle window and
 * the backend goes cold again. The only supported fix is the battery-optimisation exemption, which
 * the owner has to grant: Android does not allow an app to grant it to itself.
 *
 * Asked once, never nagged. The decision is a pure function so it is asserted without a device.
 */
object BatteryExemption {

    private const val PREFS = "vncode_battery_exemption"
    private const val KEY_ASKED = "asked_once"

    /** Pure: ask only if not already exempt and the owner has not been asked before. */
    fun shouldAsk(exempt: Boolean, alreadyAsked: Boolean): Boolean = !exempt && !alreadyAsked

    fun isExempt(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    private fun alreadyAsked(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ASKED, false)

    private fun markAsked(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ASKED, true).apply()
    }

    /**
     * Show the system prompt once. A refusal is recorded and never re-asked, because the owner's
     * answer is an answer: re-prompting on every launch is the nagging this is meant to avoid.
     */
    fun askOnce(context: Context) {
        try {
            if (!shouldAsk(isExempt(context), alreadyAsked(context))) return
            val intent = Intent(
                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + context.packageName),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            markAsked(context)
        } catch (_: Throwable) {
            // Some OEM builds refuse the intent. The warmup still works, just less reliably in Doze.
        }
    }
}
