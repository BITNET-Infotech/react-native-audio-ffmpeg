package com.audioffmpeg

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.naman14.androidlame.AndroidLame
import com.naman14.androidlame.LameBuilder
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * AudioFFmpegModule — Turbo Module implementation (Android / Kotlin)
 *
 * Wraps FFmpegKit + TAndroidLame. Exposes:
 *   execute()      → blocking FFmpeg run, resolves with AudioSession
 *   executeAsync() → non-blocking with live events streamed to JS
 *   cancel()       → cancel a running executeAsync session
 *   getVersion()   → FFmpegKit version string (synchronous)
 *
 * MP3 encoding is handled via a two-step pipeline:
 *   1. FFmpeg decodes any input → temp PCM WAV (ffmpeg-kit-min supports this)
 *   2. TAndroidLame encodes WAV PCM → MP3 (real libmp3lame, via JNI)
 */
class AudioFFmpegModule(reactContext: ReactApplicationContext) :
    NativeAudioFFmpegSpec(reactContext) {

    /** userSessionId → FFmpegKit native session ID (for cancel support) */
    private val activeSessions = ConcurrentHashMap<String, Long>()

    override fun getName(): String = NAME

    // ─── execute() ─────────────────────────────────────────────────────────────

    override fun execute(command: String, promise: Promise) {
        // Off the shared native modules thread, so other modules are not blocked
        Thread {
            try {
                // Detect MP3 output path in command and reroute through LAME
                val mp3Out = extractMp3OutputPath(command)
                if (mp3Out != null) {
                    promise.resolve(executeWithMp3Encoding(command, mp3Out))
                } else {
                    val session = FFmpegKit.execute(command)
                    promise.resolve(buildResult(
                        returnCode = session.returnCode?.value ?: -1,
                        output     = session.allLogsAsString ?: "",
                        duration   = session.duration
                    ))
                }
            } catch (e: Exception) {
                promise.reject("AUDIO_FFMPEG_EXCEPTION", e.message ?: "Unknown error")
            }
        }.start()
    }

    // ─── executeAsync() ────────────────────────────────────────────────────────

    override fun executeAsync(command: String, sessionId: String, promise: Promise) {
        try {
            // MP3 output: run two-step pipeline on a background thread, stream events manually
            val mp3Out = extractMp3OutputPath(command)
            if (mp3Out != null) {
                promise.resolve(null) // resolve immediately so JS gets the sessionId
                Thread {
                    try {
                        val result = executeWithMp3Encoding(command, mp3Out)
                        emitEvent("AudioFFmpegComplete", Arguments.createMap().apply {
                            putString("sessionId", sessionId)
                            putInt("returnCode",   result.getInt("returnCode"))
                            putString("output",    result.getString("output") ?: "")
                        })
                    } catch (e: Exception) {
                        emitEvent("AudioFFmpegComplete", Arguments.createMap().apply {
                            putString("sessionId", sessionId)
                            putInt("returnCode",   -1)
                            putString("output",    e.message ?: "Unknown error")
                        })
                    }
                }.start()
                return
            }

            val nativeSession = FFmpegKit.executeAsync(
                command,
                { done ->
                    emitEvent("AudioFFmpegComplete", Arguments.createMap().apply {
                        putString("sessionId",  sessionId)
                        putInt("returnCode",     done.returnCode?.value ?: -1)
                        putString("output",      done.allLogsAsString ?: "")
                    })
                    activeSessions.remove(sessionId)
                },
                { log ->
                    emitEvent("AudioFFmpegLog", Arguments.createMap().apply {
                        putString("sessionId", sessionId)
                        putString("line",      log.message ?: "")
                    })
                },
                { stats ->
                    emitEvent("AudioFFmpegProgress", Arguments.createMap().apply {
                        putString("sessionId", sessionId)
                        putDouble("time",      stats.time.toDouble())
                        putDouble("size",      stats.size.toDouble())
                        putDouble("bitrate",   stats.bitrate)
                        putDouble("speed",     stats.speed)
                    })
                }
            )

            if (nativeSession != null) {
                activeSessions[sessionId] = nativeSession.sessionId
                promise.resolve(null)
            } else {
                promise.reject("AUDIO_FFMPEG_ERROR", "Failed to start session")
            }
        } catch (e: Exception) {
            promise.reject("AUDIO_FFMPEG_EXCEPTION", e.message ?: "Unknown error")
        }
    }

    // ─── cancel() ──────────────────────────────────────────────────────────────

    override fun cancel(sessionId: String, promise: Promise) {
        activeSessions[sessionId]?.let { nativeId ->
            FFmpegKitConfig.getSession(nativeId)?.cancel()
            activeSessions.remove(sessionId)
        }
        promise.resolve(null)
    }

    // ─── getVersion() ──────────────────────────────────────────────────────────

    override fun getVersion(): String =
        try { FFmpegKitConfig.getVersion() ?: "6.0.1" }
        catch (_: Exception) { "6.0.1" }

    // ─── Events ────────────────────────────────────────────────────────────────
    
    override fun addListener(eventName: String) {
        // Keep: Required for RN built-in Event Emitter Calls.
    }

    override fun removeListeners(count: Double) {
        // Keep: Required for RN built-in Event Emitter Calls.
    }

    // ─── MP3 two-step encoding ─────────────────────────────────────────────────

    /**
     * The .mp3 output of a command: the path after -y, or the last argument.
     */
    private val mp3Output = Regex(
        """(?i)(?<=-y\s{1,3})("[^"]+\.mp3"|[^\s"]+\.mp3)(?=\s|$)|(?<!-i\s)(?<!\S)("[^"]+\.mp3"|[^\s"]+\.mp3)(?=(?:\s+-y)?\s*$)"""
    )

    private fun extractMp3OutputPath(command: String): String? =
        mp3Output.find(command)?.value?.removeSurrounding("\"")

    /**
     * Two-step MP3 pipeline:
     *  1. Replace .mp3 output with a temp .wav path and run FFmpeg → PCM WAV
     *  2. Encode WAV PCM → MP3 using TAndroidLame (real libmp3lame)
     *  3. Delete temp WAV
     */
    private fun executeWithMp3Encoding(command: String, mp3Out: String): WritableMap {
        val cacheDir = reactApplicationContext.cacheDir.absolutePath
        val wavTemp  = "$cacheDir/tmp_mp3_${System.currentTimeMillis()}.wav"
        val mp3Bitrate = extractAudioBitrateKbps(command) ?: 128
        val mp3Quality = (extractAudioQuality(command) ?: 3).coerceIn(0, 9)

        // Like FFmpeg, never overwrite an existing file without -y
        if (!Regex("""(?<!\S)-y(?!\S)""").containsMatchIn(command) && File(mp3Out).exists()) {
            return buildResult(returnCode = 1, output = "$mp3Out already exists (pass -y to overwrite)", duration = 0)
        }

        try {
            // Step 1 — FFmpeg decode → PCM WAV (s16le, keep original sample rate & channels)
            // Drop the caller's -c:a, then swap the .mp3 output for a PCM WAV one
            val wavCommand = mp3Output.replaceFirst(
                command.replace(Regex("""-c:a\s+\S+"""), ""),
                Regex.escapeReplacement("-c:a pcm_s16le \"$wavTemp\"")
            )

            val startTime = System.currentTimeMillis()
            val ffmpegSession = FFmpegKit.execute(wavCommand)
            val ffmpegDuration = System.currentTimeMillis() - startTime

            if (ffmpegSession.returnCode?.value != 0) {
                return buildResult(
                    returnCode = ffmpegSession.returnCode?.value ?: -1,
                    output     = ffmpegSession.allLogsAsString ?: "",
                    duration   = ffmpegDuration
                )
            }

            // LAME takes mono or stereo only: downmix anything wider (channel count is at byte 22)
            val header = ByteArray(24)
            FileInputStream(wavTemp).use { DataInputStream(it).readFully(header) }
            if (ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getShort(22) > 2) {
                val stereo = File("$wavTemp.stereo.wav")
                val downmix = FFmpegKit.execute("-i \"$wavTemp\" -ac 2 -c:a pcm_s16le \"${stereo.path}\"")
                if (downmix.returnCode?.value != 0 || !stereo.renameTo(File(wavTemp))) {
                    stereo.delete()
                    return buildResult(returnCode = -1, output = "Stereo downmix failed", duration = ffmpegDuration)
                }
            }

            // Step 2 — Read WAV header, encode PCM → MP3 with LAME
            val lameStart = System.currentTimeMillis()
            encodePcmWavToMp3(wavTemp, mp3Out, mp3Bitrate, mp3Quality)
            val totalDuration = ffmpegDuration + (System.currentTimeMillis() - lameStart)

            return buildResult(returnCode = 0, output = "MP3 encoding complete", duration = totalDuration)

        } finally {
            File(wavTemp).delete()
        }
    }

    /**
     * Reads a PCM WAV file and encodes it to MP3 using TAndroidLame.
     */
    private fun encodePcmWavToMp3(
        wavPath: String,
        mp3Path: String,
        outBitrateKbps: Int,
        quality: Int
    ) {
        FileInputStream(wavPath).use { fis ->
            FileOutputStream(mp3Path).use { fos ->

                // Walk the RIFF chunks: FFmpeg puts a LIST chunk before "data", so the header is not 44 bytes
                val input = DataInputStream(fis)
                var numChannels = 0
                var sampleRate = 0
                var bitsPerSample = 0
                val chunk = ByteArray(8)
                input.readFully(ByteArray(12))
                while (true) {
                    input.readFully(chunk) // throws EOFException if there is no "data" chunk
                    val id = String(chunk, 0, 4, Charsets.US_ASCII)
                    if (id == "data") break
                    val size = ByteBuffer.wrap(chunk, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    val body = ByteArray(size + (size and 1))
                    input.readFully(body)
                    if (id == "fmt ") {
                        val fmt = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
                        numChannels = fmt.getShort(2).toInt()
                        sampleRate = fmt.getInt(4)
                        bitsPerSample = fmt.getShort(14).toInt()
                    }
                }

                if (bitsPerSample != 16) {
                    throw IllegalStateException("Expected 16-bit PCM WAV, got ${bitsPerSample}-bit")
                }

                val lameBuilder = LameBuilder()
                    .setInSampleRate(sampleRate)
                    .setOutChannels(numChannels)
                    .setOutBitrate(outBitrateKbps)
                    .setOutSampleRate(sampleRate)
                    .setQuality(quality)

                if (numChannels == 1) {
                    lameBuilder.setMode(LameBuilder.Mode.MONO)
                }

                val lame = lameBuilder.build()

                val CHUNK   = 8192        // samples per channel per chunk
                val bytesPerSample = 2    // 16-bit = 2 bytes
                val frameBytes = CHUNK * numChannels * bytesPerSample
                val pcmBuf  = ByteArray(frameBytes)
                val mp3Buf  = ByteArray(frameBytes)

                var bytesRead: Int
                while (fis.read(pcmBuf).also { bytesRead = it } > 0) {
                    val samples = bytesRead / (numChannels * bytesPerSample)
                    val shortBuf = ShortArray(bytesRead / 2)
                    ByteBuffer.wrap(pcmBuf, 0, bytesRead)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .asShortBuffer()
                        .get(shortBuf, 0, bytesRead / 2)

                    val encoded = if (numChannels == 1) {
                        lame.encode(shortBuf, shortBuf, samples, mp3Buf)
                    } else {
                        lame.encodeBufferInterLeaved(shortBuf, samples, mp3Buf)
                    }
                    if (encoded > 0) fos.write(mp3Buf, 0, encoded)
                }

                val flushed = lame.flush(mp3Buf)
                if (flushed > 0) fos.write(mp3Buf, 0, flushed)
            }
        }
    }

    // ─── Helpers ───────────────────────────────────────────────────────────────

    private fun buildResult(returnCode: Int, output: String, duration: Long): WritableMap =
        Arguments.createMap().apply {
            putInt("returnCode", returnCode)
            putString("output",  output)
            putDouble("duration", duration.toDouble())
        }

    private fun extractAudioBitrateKbps(command: String): Int? {
        val match = Regex("""-b:a\s+(\d+)k\b""", RegexOption.IGNORE_CASE).find(command) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun extractAudioQuality(command: String): Int? {
        val match = Regex("""-q:a\s+([0-9]+)\b""", RegexOption.IGNORE_CASE).find(command) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun emitEvent(name: String, params: WritableMap) {
        reactApplicationContext
            .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit(name, params)
    }

    companion object {
        const val NAME = "NativeAudioFFmpeg"
    }
}
