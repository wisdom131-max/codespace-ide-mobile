package com.codespace.ide.data

import android.util.Log
import com.codespace.ide.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 2026-12-14 (owner): "I want the backend to be always polled so they'll be alive so long the app
 * is opened and there's internet connection."
 *
 * Measured, not assumed: the Render instance answered the first request after idle in over 20
 * seconds and the next two in 80ms and 4ms. Render's free tier sleeps after 15 minutes without
 * traffic, so the first connector tap after a coffee break was landing on a cold instance and
 * timing out. This keeps it awake while the app is in the foreground.
 *
 * It is a liveness ping, never a request for data: any HTTP answer, including 401 or 404, proves
 * the process is up, so nothing here touches a token, a connector or the user's data.
 */
object BackendWarmup {

    private const val TAG = "BackendWarmup"

    /** Render sleeps at 15 minutes; 10 leaves a margin for a slow wake. */
    const val INTERVAL_MS = 10L * 60L * 1000L

    /** Never ping faster than this, whatever a caller asks for. */
    const val MIN_INTERVAL_MS = 60L * 1000L

    private var job: Job? = null
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * The rule, pure: ping whenever there is a network and the last ping is old enough.
     *
     * 2026-12-14 (owner): "It still should be able to ping/work in the background because I built
     * the app to be able to hold up in the background just like Termux and that's how I want it."
     * An earlier version stopped the loop when no activity was on screen. That is now removed on
     * purpose: the process staying alive is the app's own design (TerminalService is a foreground
     * service), so a backgrounded VN Code must keep the backend awake exactly as a foregrounded one
     * does. The network check stays - pinging with no connection would only burn battery.
     */
    fun shouldPing(
        lastPingMs: Long,
        nowMs: Long,
        hasNetwork: Boolean,
        intervalMs: Long = INTERVAL_MS,
    ): Boolean {
        if (!hasNetwork) return false
        if (lastPingMs <= 0L) return true
        val wait = intervalMs.coerceAtLeast(MIN_INTERVAL_MS)
        return nowMs - lastPingMs >= wait
    }

    /** Start the loop once; calling it again is a no-op, so a resume cannot stack loops. */
    @Synchronized
    fun start(hasNetwork: () -> Boolean) {
        if (job?.isActive == true) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        job = scope.launch {
            var lastPing = 0L
            while (isActive) {
                val now = System.currentTimeMillis()
                if (shouldPing(lastPing, now, hasNetwork())) {
                    ping()
                    lastPing = System.currentTimeMillis()
                }
                delay(60_000L)
            }
        }
    }

    /**
     * Ping straight away if there is a network. Called when the app returns to the screen, so a
     * process that was frozen by Doze while backgrounded does not leave the backend cold until the
     * next scheduled tick. Safe to call as often as a resume happens: the ping is a bare HEAD.
     */
    fun pingNow(hasNetwork: () -> Boolean) {
        if (!hasNetwork()) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { ping() }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** One best-effort request. A failure is logged once and never retried in a tight loop. */
    private fun ping() {
        val url = BuildConfig.API_BASE_URL
        try {
            val request = Request.Builder().url(url).head().build()
            client.newCall(request).execute().use { response ->
                Log.d(TAG, "backend answered " + response.code + " - instance is warm")
            }
        } catch (io: IOException) {
            // Expected when the device is offline or Render is still waking. Nothing to fix here.
            Log.d(TAG, "warmup ping did not answer: " + (io.javaClass.simpleName))
        }
    }
}
