package com.codespace.ide.chat.panel

import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Composable
import com.codespace.ide.chat.panel.voice.EmotionProsody
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/**
 * P7.D - reading a reply aloud, with the same honesty as dictation.
 *
 * Input already existed (`ChatVoice.rememberVoiceLoop`, honest outcomes, no invented transcript).
 * Output did not. This is the output half: the platform speech engine, one utterance at a time, a
 * cancel that actually stops it, and a state that says whether it is speaking, idle, or unavailable.
 *
 * Nothing here touches normal text chat: a device with no TTS engine reports [SpeechState.Unavailable]
 * and the composer, the transcript and the send path are unaffected.
 */
sealed class SpeechState {
    data object Idle : SpeechState()
    data object Loading : SpeechState()
    data object Speaking : SpeechState()
    data class Unavailable(val reason: String) : SpeechState()
}

/** Pure: how much of [text] is worth speaking, so a long answer is bounded rather than endless. */
internal object SpeechText {
    const val MAX_CHARS = 1_200

    /**
     * The spoken form: fenced code is dropped (reading source aloud is noise), markers are stripped,
     * whitespace collapsed, and the whole thing capped. Returns null when nothing is left to say.
     */
    fun spoken(text: String): String? {
        val noCode = text.replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("^\\s*[-*+]\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("#{1,6}\\s*"), "")
            .replace(Regex("\\[(.*?)]\\(.*?\\)"), "$1")
        val flat = noCode.replace(Regex("\\s+"), " ").trim()
        if (flat.isEmpty()) return null
        if (flat.length <= MAX_CHARS) return flat
        val cut = flat.take(MAX_CHARS)
        val atSentence = cut.lastIndexOfAny(charArrayOf('.', '!', '?'))
        val body = if (atSentence > MAX_CHARS / 2) cut.take(atSentence + 1) else cut
        return body.trim() + " ... (the rest is in the chat.)"
    }
}

/**
 * A speaker bound to the composition. [speak] replaces whatever is currently being said (one reply at
 * a time, never a queue the user cannot stop), [stop] halts immediately, and both are safe to call
 * when the engine failed to initialise.
 */
internal class Speaker {
    var state: SpeechState = SpeechState.Loading
        private set
    /** Called when the queue drains: the voice loop uses it to leave SPEAKING on its own. */
    var onFinished: (() -> Unit)? = null
    private var tts: TextToSpeech? = null
    private var onState: (SpeechState) -> Unit = {}

    /**
     * 2026-12-22 (owner): "offline, online, phone voice". The speaker used to have exactly one way
     * to talk - the device engine - so the choice in settings had nowhere to go. These two are the
     * door: the panel sets the context and the source, and [speak] picks the path.
     */
    var appContext: android.content.Context? = null
    var source: () -> com.codespace.ide.agent.voice.VoiceSettings.Source =
        { com.codespace.ide.agent.voice.VoiceSettings.Source.PHONE }

    /** Sentences waiting to be spoken, each with the emotion it was classified as. */
    private val pending = ArrayDeque<EmotionProsody.Line>()
    private var speakingId: String? = null
    private var seq = 0

    fun attach(engine: TextToSpeech?, ready: Boolean, reason: String?) {
        tts = engine
        // OWNER REQUEST (2026-11-23): read-aloud should "exercise emotions". Pitch and rate are set
        // per SENTENCE, and a sentence is only spoken once the previous one reports done - otherwise
        // changing pitch for sentence two can still colour sentence one, because the engine reads
        // the setting when it synthesises, not when it was queued.
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                if (utteranceId == null || utteranceId != speakingId) return
                val next = tts ?: return
                Handler(Looper.getMainLooper()).post { speakNext(next) }
            }
            override fun onError(utteranceId: String?) {
                fail(utteranceId)
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                fail(utteranceId)
            }
        })
        state = if (ready) SpeechState.Idle else SpeechState.Unavailable(reason ?: "No speech engine is available.")
        onState(state)
    }

    fun observe(listener: (SpeechState) -> Unit) {
        onState = listener
        listener(state)
    }

    fun speak(text: String) {
        // OFFLINE speaks from a downloaded model through the sherpa engine, which has no sentences
        // and no pitch setting, so it takes the text whole and reports what happened. Everything
        // below is the device engine, unchanged.
        val ctx = appContext
        if (ctx != null && source() == com.codespace.ide.agent.voice.VoiceSettings.Source.OFFLINE) {
            val body = SpeechText.spoken(text)
            if (body == null) {
                state = SpeechState.Idle
                onState(state)
                return
            }
            val store = com.codespace.ide.agent.voice.VoiceSettingsStore(ctx)
            val wanted = store.offlineModelId
            val model = com.codespace.ide.agent.voice.OfflineVoice.find(ctx, wanted)
                ?: com.codespace.ide.agent.voice.OfflineVoice.list(ctx).firstOrNull { it.usable }
            if (model == null) {
                val any = com.codespace.ide.agent.voice.OfflineVoice.list(ctx)
                state = SpeechState.Unavailable(
                    if (any.isEmpty())
                        "No offline voice model is installed. Put one in " +
                            com.codespace.ide.agent.voice.OfflineVoice.root(ctx).absolutePath +
                            " (a folder with model.onnx and tokens.txt)."
                    else
                        "The offline models found are not usable: " +
                            any.joinToString(", ") { it.id + " is missing " + it.missing },
                )
                onState(state)
                return
            }
            state = SpeechState.Speaking
            onState(state)
            Thread {
                val result = com.codespace.ide.agent.voice.OfflineVoice.speak(ctx, model, body)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    state = when (result) {
                        is com.codespace.ide.agent.voice.OfflineVoice.Result.Spoken -> SpeechState.Idle
                        is com.codespace.ide.agent.voice.OfflineVoice.Result.Failed ->
                            SpeechState.Unavailable("The offline voice " + model.id + ": " + result.reason)
                    }
                    onState(state)
                    if (result is com.codespace.ide.agent.voice.OfflineVoice.Result.Spoken) onFinished?.invoke()
                }
            }.start()
            return
        }
        // 2026-12-22 (owner): ONLINE is the provider's own speech model now, not the phone engine's
        // cloud voices. It is the same shape as the picture tool: the chat layer registers the live
        // provider and the audio model he set, and this branch posts the text and plays the answer.
        if (ctx != null && source() == com.codespace.ide.agent.voice.VoiceSettings.Source.ONLINE) {
            val body = SpeechText.spoken(text)
            if (body == null) {
                state = SpeechState.Idle
                onState(state)
                return
            }
            com.codespace.ide.agent.voice.SpeechBridge.refusal()?.let { why ->
                state = SpeechState.Unavailable(why)
                onState(state)
                return
            }
            state = SpeechState.Speaking
            onState(state)
            Thread {
                val result = kotlinx.coroutines.runBlocking {
                    com.codespace.ide.agent.voice.SpeechBridge.speak(body)
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    when (result) {
                        is com.codespace.ide.agent.voice.SpeechBridge.Result.Ok -> {
                            playFile(ctx, result.bytes, result.ext)
                        }
                        is com.codespace.ide.agent.voice.SpeechBridge.Result.Failed -> {
                            state = SpeechState.Unavailable(result.reason)
                            onState(state)
                        }
                    }
                }
            }.start()
            return
        }
        val engine = tts
        val body = SpeechText.spoken(text)
        if (engine == null || body == null) {
            state = if (engine == null) SpeechState.Unavailable("No speech engine is available.") else SpeechState.Idle
            onState(state)
            return
        }
        engine.stop()
        pending.clear()
        pending.addAll(EmotionProsody.plan(body))
        if (pending.isEmpty()) {
            state = SpeechState.Idle
            onState(state)
            return
        }
        state = SpeechState.Speaking
        onState(state)
        speakNext(engine)
    }

    /**
     * 2026-12-22: play bytes the provider returned. One player at a time, replaced on a new reply,
     * and a failure is reported as Unavailable with the reason instead of silence.
     */
    private var player: android.media.MediaPlayer? = null

    private fun playFile(context: android.content.Context, bytes: ByteArray, ext: String) {
        val file = try {
            com.codespace.ide.agent.voice.SpeechBridge.tempFile(context, ext)
                .also { it.writeBytes(bytes) }
        } catch (t: Throwable) {
            state = SpeechState.Unavailable("The speech audio could not be saved: " + (t.message ?: "write failed"))
            onState(state)
            return
        }
        runCatching {
            player?.release()
            player = android.media.MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    it.release()
                    if (player === it) player = null
                    file.delete()
                    speakingId = null
                    state = SpeechState.Idle
                    onState(state)
                    onFinished?.invoke()
                }
                setOnErrorListener { mp, _, _ ->
                    mp.release()
                    if (player === mp) player = null
                    file.delete()
                    state = SpeechState.Unavailable("The speech audio could not be played on this device.")
                    onState(state)
                    true
                }
                prepare()
                start()
            }
        }.onFailure { t ->
            file.delete()
            state = SpeechState.Unavailable("The speech audio could not be played: " + (t.message ?: "player error"))
            onState(state)
        }
    }

    /** Speak the next sentence at ITS own pitch and rate. */
    private fun speakNext(engine: TextToSpeech) {
        val line = pending.removeFirstOrNull()
        if (line == null) {
            speakingId = null
            state = SpeechState.Idle
            onState(state)
            onFinished?.invoke()
            return
        }
        engine.setPitch(line.prosody.pitch)
        engine.setSpeechRate(line.prosody.rate)
        val id = UTTERANCE + "-" + (seq++)
        speakingId = id
        if (engine.speak(line.text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            pending.clear()
            speakingId = null
            state = SpeechState.Idle
            onState(state)
        }
    }

    private fun fail(utteranceId: String?) {
        if (utteranceId != null && utteranceId != speakingId) return
        Handler(Looper.getMainLooper()).post {
            pending.clear()
            speakingId = null
            state = SpeechState.Idle
            onState(state)
        }
    }

    fun stop() {
        runCatching { player?.release() }
        player = null
        pending.clear()
        speakingId = null
        tts?.stop()
        if (state == SpeechState.Speaking) {
            state = SpeechState.Idle
            onState(state)
        }
    }

    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    internal fun onDone() {
        if (state == SpeechState.Speaking) {
            state = SpeechState.Idle
            onState(state)
        }
    }

    companion object {
        const val UTTERANCE = "vncode-reply"
    }
}

/**
 * Binds a [Speaker] to the composition. The engine is created once, shut down on dispose, and reports
 * unavailable rather than throwing when the device has none.
 */
@Composable
internal fun rememberSpeaker(onState: (SpeechState) -> Unit = {}): Speaker {
    val context = LocalContext.current
    val speaker = remember { Speaker() }
    // 2026-12-22 (owner): the two things the offline path needs. The source is read on every reply
    // rather than once, so changing it in settings takes effect on the next sentence instead of
    // after a restart.
    speaker.appContext = context
    speaker.source = {
        com.codespace.ide.agent.voice.VoiceSettingsStore(context).source
    }
    DisposableEffect(speaker) {
        speaker.observe(onState)
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val ok = engine?.setLanguage(Locale.getDefault())
                val usable = ok != TextToSpeech.LANG_MISSING_DATA && ok != TextToSpeech.LANG_NOT_SUPPORTED
                // The progress listener lives in Speaker.attach() now: it is what advances one
                // sentence at a time with its own pitch and rate. Installing a second one here
                // would silently replace that chain.
                speaker.attach(engine, usable, if (usable) null else "This device has no voice for your language.")
            } else {
                speaker.attach(null, false, "This device has no speech engine installed.")
            }
        }
        onDispose {
            // Detach the listener chain first: a shutdown while the engine is still speaking a long
            // reply is the one case that can throw on some OEM builds.
            runCatching { speaker.stop() }
            speaker.release()
        }
    }
    return speaker
}
