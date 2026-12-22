package com.codespace.ide.agent.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/**
 * 2026-12-22 (owner): "add a place for downloaded offline voice models to be able to work too so
 * offline, online, phone voice".
 *
 * THE ENGINE WAS ALREADY IN THE APP. The bundled sherpa-onnx 2.0.3 AAR that this app uses for
 * offline recognition also ships OfflineTts (verified: com/k2fsa/sherpa/onnx/OfflineTts.class in
 * app/libs/sherpa-onnx-2.0.3-static.aar), so an offline voice needs no new dependency, only a model
 * on disk and this file to load it.
 *
 * WHAT A MODEL IS. A directory under filesDir/voice-models containing model.onnx and tokens.txt.
 * That is the layout every sherpa-onnx TTS release uses (vits and kokoro alike); espeak-ng-data and
 * a lexicon are optional and are passed through when present, because a model that needs them fails
 * to load without them.
 *
 * NOTHING HERE GUESSES. A model that is missing a required file is listed as unusable with the file
 * it lacks, and a model that fails to load reports the engine's own words instead of a silent
 * fallback, because "the voice you picked is not speaking" is the failure this exists to prevent.
 */
object OfflineVoice {

    /** The folder the owner drops a model into. Created on first read so the path always exists. */
    fun root(context: Context): File = File(context.filesDir, "voice-models").apply { mkdirs() }

    data class Model(
        val id: String,
        val dir: File,
        val modelFile: File,
        val tokens: File?,
        val lexicon: File?,
        val espeakData: File?,
        val bytes: Long,
    ) {
        val usable: Boolean get() = modelFile.isFile && tokens?.isFile == true
        val sizeMb: Long get() = (bytes / (1024L * 1024L)).coerceAtLeast(1L)
        val missing: String
            get() = when {
                !modelFile.isFile -> "model.onnx"
                tokens?.isFile != true -> "tokens.txt"
                else -> ""
            }
    }

    /** Every model folder found, usable ones first, then by name. Never throws. */
    fun list(context: Context): List<Model> {
        val root = root(context)
        val found = runCatching {
            root.listFiles { f -> f.isDirectory }?.map { dir -> describe(dir) }.orEmpty()
        }.getOrDefault(emptyList())
        return found.sortedWith(compareByDescending<Model> { it.usable }.thenBy { it.id })
    }

    fun find(context: Context, id: String): Model? =
        list(context).firstOrNull { it.id == id && it.usable }

    private fun describe(dir: File): Model {
        val model = File(dir, "model.onnx")
        val tokens = File(dir, "tokens.txt").takeIf { it.isFile }
        val lexicon = File(dir, "lexicon.txt").takeIf { it.isFile }
        val espeak = File(dir, "espeak-ng-data").takeIf { it.isDirectory }
        val bytes = runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
        return Model(dir.name, dir, model, tokens, lexicon, espeak, bytes)
    }

    /** The config for one model. Public so a test can build it without loading the engine. */
    fun config(model: Model): OfflineTtsConfig {
        val vits = OfflineTtsVitsModelConfig(
            model = model.modelFile.absolutePath,
            lexicon = model.lexicon?.absolutePath ?: "",
            tokens = model.tokens?.absolutePath ?: "",
            dataDir = model.espeakData?.absolutePath ?: "",
            dictDir = "",
            noiseScale = 0.667f,
            noiseScaleW = 0.8f,
            lengthScale = 1.0f,
        )
        val modelConfig = OfflineTtsModelConfig(
            vits = vits,
            numThreads = 2,
            debug = false,
            provider = "cpu",
        )
        return OfflineTtsConfig(model = modelConfig, maxNumSentences = 1, silenceScale = 0.2f)
    }

    sealed class Result {
        data class Spoken(val milliseconds: Long) : Result()
        data class Failed(val reason: String) : Result()
    }

    /**
     * Load, generate and play. Blocking on purpose: the caller is a coroutine on IO, and a voice
     * that returns before it has spoken is how a second reply talks over the first.
     */
    fun speak(context: Context, model: Model, text: String, speed: Float = 1.0f): Result {
        if (!model.usable) return Result.Failed("the model is missing " + model.missing)
        if (text.isBlank()) return Result.Failed("there is nothing to say")
        val engine = runCatching {
            OfflineTts(assetManager = context.assets, config = config(model))
        }.getOrElse { t ->
            return Result.Failed("the engine refused this model: " + (t.message ?: t.javaClass.simpleName))
        }
        val audio = runCatching { engine.generate(text, 0, speed) }.getOrElse { t ->
            return Result.Failed("the model could not generate speech: " + (t.message ?: t.javaClass.simpleName))
        }
        val samples = audio.samples
        if (samples == null || samples.isEmpty()) return Result.Failed("the model produced no audio")
        return play(samples, audio.sampleRate)
    }

    /** float samples in [-1,1] to 16-bit PCM, then one blocking playback. */
    private fun play(samples: FloatArray, sampleRate: Int): Result {
        val pcm = ShortArray(samples.size)
        for (i in samples.indices) {
            val v = (samples[i] * 32767f).toInt().coerceIn(-32768, 32767)
            pcm[i] = v.toShort()
        }
        val bytes = pcm.size * 2
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(if (sampleRate > 0) sampleRate else 22050)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(bytes)
                .build()
        }.getOrElse { t ->
            return Result.Failed("this device would not open an audio track: " + (t.message ?: "unknown"))
        }
        return runCatching {
            track.write(pcm, 0, pcm.size)
            track.play()
            val ms = (pcm.size.toLong() * 1000L) / (if (sampleRate > 0) sampleRate else 22050).toLong()
            Thread.sleep(ms.coerceAtMost(120_000L))
            track.release()
            Result.Spoken(ms)
        }.getOrElse { t ->
            runCatching { track.release() }
            Result.Failed("playback failed: " + (t.message ?: "unknown"))
        }
    }
}
