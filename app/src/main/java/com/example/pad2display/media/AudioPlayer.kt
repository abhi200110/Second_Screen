package com.example.pad2display.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import com.example.pad2display.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "AudioPlayer"

/**
 * Parsed MPEG-4 Audio Definition Transport Stream (ADTS) frame header.
 */
data class AdtsHeader(
    val profile: Int,              // 1 = AAC Main, 2 = AAC LC (Low Complexity)
    val sampleRate: Int,           // Sampling rate in Hz (e.g. 48000, 44100)
    val channelCount: Int,         // Number of channels (1 = Mono, 2 = Stereo)
    val frameLength: Int           // Total frame length in bytes including 7/9-byte header
) {
    companion object {
        val SAMPLE_RATES = intArrayOf(
            96000, 88200, 64000, 48000, 44100, 32000,
            24000, 22050, 16000, 12000, 11025, 8000, 7350
        )

        /**
         * Parses an ADTS frame header from raw byte data.
         * Returns null if the syncword is missing or frame length is invalid.
         */
        fun parse(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): AdtsHeader? {
            if (length < 7) return null
            val b0 = data[offset].toInt() and 0xFF
            val b1 = data[offset + 1].toInt() and 0xFF

            // 12-bit syncword: 0xFFF
            if (b0 != 0xFF || (b1 and 0xF0) != 0xF0) return null

            val b2 = data[offset + 2].toInt() and 0xFF
            val b3 = data[offset + 3].toInt() and 0xFF
            val b4 = data[offset + 4].toInt() and 0xFF
            val b5 = data[offset + 5].toInt() and 0xFF

            val profile = ((b2 and 0xC0) ushr 6) + 1
            val sampleRateIdx = (b2 and 0x3C) ushr 2
            val sampleRate = if (sampleRateIdx in SAMPLE_RATES.indices) SAMPLE_RATES[sampleRateIdx] else 48000

            val channelConfig = ((b2 and 0x01) shl 2) or ((b3 and 0xC0) ushr 6)
            val channelCount = when (channelConfig) {
                1 -> 1
                2 -> 2
                3 -> 3
                4 -> 4
                5 -> 5
                6 -> 6
                8 -> 8
                else -> 2
            }

            val frameLength = ((b3 and 0x03) shl 11) or (b4 shl 3) or ((b5 and 0xE0) ushr 5)
            if (frameLength < 7 || frameLength > 8192) return null

            return AdtsHeader(profile, sampleRate, channelCount, frameLength)
        }

        /**
         * Builds a 2-byte AudioSpecificConfig (CSD-0) for MediaCodec initialization.
         */
        fun buildAudioSpecificConfig(profile: Int = 2, sampleRate: Int = 48000, channelCount: Int = 2): ByteArray {
            val sampleRateIdx = SAMPLE_RATES.indexOf(sampleRate).let { if (it >= 0) it else 3 }
            val config = ((profile and 0x1F) shl 11) or ((sampleRateIdx and 0x0F) shl 7) or ((channelCount and 0x0F) shl 3)
            return byteArrayOf(
                ((config shr 8) and 0xFF).toByte(),
                (config and 0xFF).toByte()
            )
        }
    }
}

/**
 * High-performance low-latency PC Audio decoder and playback engine for Wi-Fi Display (Miracast).
 *
 * Supports:
 * 1. AAC Audio (MPEG-4 AAC-LC in ADTS format) decoded via Android MediaCodec ("audio/mp4a-latm").
 * 2. LPCM Audio (16-bit 48kHz/44.1kHz Stereo per Wi-Fi Display Specification Section 5.2.2.1).
 * 3. Low-latency playback via Android AudioTrack with dynamic volume and mute controls.
 */
class AudioPlayer(
    private val onLog: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile
    private var audioTrack: AudioTrack? = null
    @Volatile
    private var audioCodec: MediaCodec? = null

    private var inputJob: Job? = null
    private var outputJob: Job? = null

    @Volatile
    private var currentSampleRate = 48000
    @Volatile
    private var currentChannelCount = 2
    @Volatile
    private var isCodecConfigured = false

    private val packetCount = AtomicLong(0L)
    private var lpcmSwapBuffer = ByteArray(8192)

    private data class AudioAccessUnit(
        val data: ByteArray,
        val length: Int,
        val ptsUs: Long,
        val isAac: Boolean
    )

    // Decoupled input queue to ensure RTP reception is never blocked
    private val inputQueue = LinkedBlockingQueue<AudioAccessUnit>(120)

    // State flows for UI and diagnostics
    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _volume = MutableStateFlow(1.0f)
    val volume: StateFlow<Float> = _volume.asStateFlow()

    private val _audioCodecInfo = MutableStateFlow("Inactive")
    val audioCodecInfo: StateFlow<String> = _audioCodecInfo.asStateFlow()

    private val _audioPacketsReceived = MutableStateFlow(0L)
    val audioPacketsReceived: StateFlow<Long> = _audioPacketsReceived.asStateFlow()

    private fun log(message: String) {
        if (BuildConfig.DEBUG) {
            Log.i(TAG, message)
        }
        onLog("[Audio] $message")
    }

    /**
     * Start the audio player engine.
     */
    @Synchronized
    fun start() {
        stop()
        log("Starting Audio Player engine (default 48000 Hz Stereo)...")
        initAudioTrack(currentSampleRate, currentChannelCount)
        startWorkers()
    }

    /**
     * Stop and flush current audio playback.
     */
    @Synchronized
    fun stop() {
        inputJob?.cancel()
        inputJob = null
        outputJob?.cancel()
        outputJob = null

        inputQueue.clear()

        try {
            audioCodec?.stop()
            audioCodec?.release()
        } catch (_: Exception) {}
        audioCodec = null
        isCodecConfigured = false

        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null

        _audioCodecInfo.value = "Inactive"
        log("Audio Player engine stopped")
    }

    /**
     * Release all audio resources.
     */
    fun release() {
        stop()
        scope.coroutineContext[Job]?.cancel()
    }

    /**
     * Set playback volume (0.0f to 1.0f).
     */
    fun setVolume(vol: Float) {
        val clamped = vol.coerceIn(0.0f, 1.0f)
        _volume.value = clamped
        if (!_isMuted.value) {
            audioTrack?.setVolume(clamped)
        }
    }

    /**
     * Set audio mute state.
     */
    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        if (muted) {
            audioTrack?.setVolume(0.0f)
        } else {
            audioTrack?.setVolume(_volume.value)
        }
        log("Audio mute set to: $muted (volume: ${_volume.value})")
    }

    /**
     * Feed an elementary stream audio frame from TsDemuxer.
     */
    fun feedAudioData(data: ByteArray, length: Int, ptsUs: Long, isAac: Boolean) {
        if (length <= 0) return
        val unit = AudioAccessUnit(data, length, ptsUs, isAac)
        if (!inputQueue.offer(unit)) {
            // Buffer full: drop oldest frame to maintain low-latency sync with video
            inputQueue.poll()
            inputQueue.offer(unit)
        }
    }

    private fun startWorkers() {
        // Worker 1: Input feeding worker
        inputJob = scope.launch {
            while (isActive) {
                val unit = try {
                    inputQueue.poll(20, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                } ?: continue

                _audioPacketsReceived.value = packetCount.incrementAndGet()

                try {
                    if (unit.isAac) {
                        processAacFrame(unit)
                    } else {
                        processLpcmFrame(unit)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isActive && BuildConfig.DEBUG) {
                        Log.w(TAG, "Audio input warning: ${e.message}")
                    }
                }
            }
        }

        // Worker 2: AAC MediaCodec output polling worker
        outputJob = scope.launch {
            val bufferInfo = MediaCodec.BufferInfo()
            while (isActive) {
                val codec = audioCodec
                if (codec == null || !isCodecConfigured) {
                    delay(10)
                    continue
                }

                try {
                    val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10000)
                    when {
                        outIndex >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIndex)
                            if (outBuf != null && bufferInfo.size > 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)

                                val currentTrack = audioTrack
                                currentTrack?.write(outBuf, bufferInfo.size, AudioTrack.WRITE_BLOCKING)
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val newFormat = codec.outputFormat
                            val sampleRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            val channels = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            log("AAC decoder output format changed: ${sampleRate}Hz, $channels ch")
                            currentSampleRate = sampleRate
                            currentChannelCount = channels
                            _audioCodecInfo.value = "AAC ${sampleRate}Hz ${if (channels == 1) "Mono" else "Stereo"}"
                            initAudioTrack(sampleRate, channels)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isActive && isCodecConfigured && BuildConfig.DEBUG) {
                        Log.w(TAG, "Audio output dequeue warning: ${e.message}")
                    }
                }
            }
        }
    }

    private fun processAacFrame(unit: AudioAccessUnit) {
        val header = AdtsHeader.parse(unit.data, 0, unit.length)
        if (header != null) {
            if (audioCodec == null || header.sampleRate != currentSampleRate || header.channelCount != currentChannelCount) {
                log("Discovered AAC audio stream: ${header.sampleRate} Hz, ${header.channelCount} ch, profile ${header.profile}")
                currentSampleRate = header.sampleRate
                currentChannelCount = header.channelCount
                _audioCodecInfo.value = "AAC ${header.sampleRate}Hz ${if (header.channelCount == 1) "Mono" else "Stereo"}"
                initAacCodec(header.sampleRate, header.channelCount)
                initAudioTrack(header.sampleRate, header.channelCount)
            }
        }

        val codec = audioCodec ?: return
        if (!isCodecConfigured) return

        try {
            val inIndex = codec.dequeueInputBuffer(10000)
            if (inIndex >= 0) {
                val inBuf = codec.getInputBuffer(inIndex)
                if (inBuf != null) {
                    inBuf.clear()
                    val toCopy = unit.length.coerceAtMost(inBuf.capacity())
                    inBuf.put(unit.data, 0, toCopy)
                    codec.queueInputBuffer(inIndex, 0, toCopy, unit.ptsUs, 0)
                }
            }
        } catch (_: Exception) {}
    }

    private fun processLpcmFrame(unit: AudioAccessUnit) {
        if (_audioCodecInfo.value != "LPCM 48kHz Stereo") {
            _audioCodecInfo.value = "LPCM 48kHz Stereo"
            log("Discovered LPCM audio stream: 48000 Hz Stereo")
            initAudioTrack(48000, 2)
        }

        val track = audioTrack ?: return

        // Wi-Fi Display LPCM is 16-bit signed Big-Endian stereo.
        // Android AudioTrack expects 16-bit Little-Endian, so swap byte pairs:
        val limit = (unit.length / 2) * 2
        if (limit <= 0) return
        if (lpcmSwapBuffer.size < limit) {
            lpcmSwapBuffer = ByteArray(limit)
        }
        val leData = lpcmSwapBuffer
        for (i in 0 until limit step 2) {
            leData[i] = unit.data[i + 1]
            leData[i + 1] = unit.data[i]
        }
        track.write(leData, 0, limit, AudioTrack.WRITE_BLOCKING)
    }

    @Synchronized
    private fun initAacCodec(sampleRate: Int, channelCount: Int) {
        try {
            audioCodec?.stop()
            audioCodec?.release()
        } catch (_: Exception) {}

        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount)
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, 2) // AAC-LC
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)

            val csd0 = AdtsHeader.buildAudioSpecificConfig(2, sampleRate, channelCount)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(csd0))

            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, 0)
            codec.start()

            audioCodec = codec
            isCodecConfigured = true
            log("Hardware AAC Audio Decoder started (${codec.name}) for ${sampleRate}Hz $channelCount ch")
        } catch (e: Exception) {
            log("Error initializing AAC MediaCodec: ${e.message}")
            isCodecConfigured = false
        }
    }

    @Synchronized
    private fun initAudioTrack(sampleRate: Int, channelCount: Int) {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}

        try {
            val channelMask = if (channelCount == 1) {
                AudioFormat.CHANNEL_OUT_MONO
            } else {
                AudioFormat.CHANNEL_OUT_STEREO
            }

            val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            val bufferSize = (minBuf * 4).coerceAtLeast(8192)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelMask)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()

            val initialVol = if (_isMuted.value) 0.0f else _volume.value
            track.setVolume(initialVol)
            track.play()

            audioTrack = track
            log("Low-latency AudioTrack initialized (buffer: $bufferSize B, sampleRate: $sampleRate Hz, channels: $channelCount)")
        } catch (e: Exception) {
            log("Error initializing AudioTrack: ${e.message}")
        }
    }
}
