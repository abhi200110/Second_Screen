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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
    val frameLength: Int,          // Total frame length in bytes including 7/9-byte header
    val protectionAbsent: Boolean = true // True -> 7-byte header; false -> 9-byte header (2B CRC)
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
            val protectionAbsent = (b1 and 0x01) != 0
            val headerLen = if (protectionAbsent) 7 else 9
            if (frameLength < headerLen || frameLength > 8192) return null

            return AdtsHeader(profile, sampleRate, channelCount, frameLength, protectionAbsent)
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
    private var activeTrackSampleRate = 0
    @Volatile
    private var activeTrackChannelCount = 0
    @Volatile
    private var isCodecConfigured = false
    private val lifecycleLock = Any()
    private val codecLock = Any()
    private val mediaLock = Any()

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
    fun start() {
        stop()
        log("Starting Audio Player engine (default 48000 Hz Stereo)...")
        initAudioTrack(currentSampleRate, currentChannelCount)
        startWorkers()
    }

    /**
     * Stop and flush current audio playback.
     */
    fun stop() {
        val prevIn: Job?
        val prevOut: Job?
        synchronized(lifecycleLock) {
            isCodecConfigured = false
            prevIn = inputJob
            prevOut = outputJob
            inputJob = null
            outputJob = null
            inputQueue.clear()
        }

        // Wait outside mediaLock/lifecycleLock for worker coroutines to unwind before releasing native handles
        if (prevIn != null || prevOut != null) {
            try {
                runBlocking {
                    withTimeoutOrNull(400) {
                        prevIn?.cancelAndJoin()
                        prevOut?.cancelAndJoin()
                    }
                }
            } catch (_: Exception) {}
        }

        synchronized(codecLock) {
            try {
                audioCodec?.stop()
                audioCodec?.release()
            } catch (_: Exception) {}
            audioCodec = null
        }

        synchronized(mediaLock) {
            try {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.stop()
                audioTrack?.release()
            } catch (_: Exception) {}
            audioTrack = null
            activeTrackSampleRate = 0
            activeTrackChannelCount = 0
        }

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
            var pcmScratch = ByteArray(8192)
            while (isActive) {
                var pcmBytesToWrite = 0
                var newSampleRate = 0
                var newChannels = 0
                var formatChanged = false
                var hasCodec = false

                synchronized(codecLock) {
                    val codec = audioCodec
                    if (codec != null && isCodecConfigured) {
                        hasCodec = true
                        try {
                            val outIndex = codec.dequeueOutputBuffer(bufferInfo, 5000)
                            when {
                                outIndex >= 0 -> {
                                    try {
                                        val outBuf = codec.getOutputBuffer(outIndex)
                                        if (outBuf != null && bufferInfo.size > 0) {
                                            if (pcmScratch.size < bufferInfo.size) {
                                                pcmScratch = ByteArray(bufferInfo.size)
                                            }
                                            outBuf.position(bufferInfo.offset)
                                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                            outBuf.get(pcmScratch, 0, bufferInfo.size)
                                            pcmBytesToWrite = bufferInfo.size
                                        }
                                    } finally {
                                        codec.releaseOutputBuffer(outIndex, false)
                                    }
                                }
                                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    val newFormat = codec.outputFormat
                                    newSampleRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                    newChannels = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                    formatChanged = true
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

                if (!hasCodec) {
                    delay(10)
                    continue
                }

                if (pcmBytesToWrite > 0) {
                    writePcmSafe(pcmScratch, pcmBytesToWrite)
                }

                if (formatChanged) {
                    log("AAC decoder output format changed: ${newSampleRate}Hz, $newChannels ch")
                    currentSampleRate = newSampleRate
                    currentChannelCount = newChannels
                    _audioCodecInfo.value = "AAC ${newSampleRate}Hz ${if (newChannels == 1) "Mono" else "Stereo"}"
                    initAudioTrack(newSampleRate, newChannels)
                }
            }
        }
    }

    private fun processAacFrame(unit: AudioAccessUnit) {
        var pos = 0
        while (pos + 7 <= unit.length) {
            val header = AdtsHeader.parse(unit.data, pos, unit.length - pos)
            if (header != null) {
                if (audioCodec == null || header.sampleRate != currentSampleRate || header.channelCount != currentChannelCount) {
                    log("Discovered AAC audio stream: ${header.sampleRate} Hz, ${header.channelCount} ch, profile ${header.profile}")
                    currentSampleRate = header.sampleRate
                    currentChannelCount = header.channelCount
                    _audioCodecInfo.value = "AAC ${header.sampleRate}Hz ${if (header.channelCount == 1) "Mono" else "Stereo"}"
                    initAacCodec(header.sampleRate, header.channelCount)
                    initAudioTrack(header.sampleRate, header.channelCount)
                }

                val adtsHeaderBytes = if (header.protectionAbsent) 7 else 9
                val frameEnd = (pos + header.frameLength).coerceAtMost(unit.length)
                val rawOffset = pos + adtsHeaderBytes
                val rawLen = frameEnd - rawOffset
                if (rawLen > 0) {
                    submitRawAacToCodec(unit.data, rawOffset, rawLen, unit.ptsUs)
                }
                pos = frameEnd
            } else {
                // No ADTS header at offset 0: feed raw ES bytes if codec is already configured
                if (pos == 0) {
                    submitRawAacToCodec(unit.data, 0, unit.length, unit.ptsUs)
                }
                break
            }
        }
    }

    private fun submitRawAacToCodec(data: ByteArray, offset: Int, length: Int, ptsUs: Long) {
        if (length <= 0) return

        synchronized(codecLock) {
            val codec = audioCodec ?: return
            if (!isCodecConfigured) return
            try {
                val inIndex = codec.dequeueInputBuffer(5000)
                if (inIndex >= 0) {
                    val inBuf = codec.getInputBuffer(inIndex)
                    if (inBuf != null) {
                        inBuf.clear()
                        val toCopy = length.coerceAtMost(inBuf.capacity())
                        inBuf.put(data, offset, toCopy)
                        codec.queueInputBuffer(inIndex, 0, toCopy, ptsUs, 0)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun writePcmSafe(data: ByteArray, length: Int) {
        val track = audioTrack ?: return
        if (length <= 0) return
        try {
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track.write(data, 0, length, AudioTrack.WRITE_BLOCKING)
            }
        } catch (_: IllegalStateException) {
            // AudioTrack was stopped or released concurrently during sample-rate switch or shutdown
        }
    }

    private fun processLpcmFrame(unit: AudioAccessUnit) {
        // WFD Spec v1.1 Section 5.2.2.1: LPCM private stream (0xBD) begins with a 4-byte sub-header
        val payloadOffset = if (unit.length > 4 && (unit.data[0].toInt() and 0xFF) == 0xA0) 4 else if (unit.length > 4) 4 else 0
        val sampleRate = if (payloadOffset == 4) {
            val freqBits = (unit.data[2].toInt() ushr 3) and 0x07
            if (freqBits == 1) 44100 else 48000
        } else {
            48000
        }

        val infoLabel = "LPCM ${if (sampleRate == 44100) "44.1kHz" else "48kHz"} Stereo"
        if (_audioCodecInfo.value != infoLabel || audioTrack == null) {
            _audioCodecInfo.value = infoLabel
            log("Discovered LPCM audio stream: $sampleRate Hz Stereo")
            initAudioTrack(sampleRate, 2)
        }

        if (audioTrack == null) return
        val pcmLen = ((unit.length - payloadOffset) / 2) * 2
        if (pcmLen <= 0) return
        if (lpcmSwapBuffer.size < pcmLen) {
            lpcmSwapBuffer = ByteArray(pcmLen)
        }
        val leData = lpcmSwapBuffer
        var outIdx = 0
        while (outIdx < pcmLen) {
            val srcIdx = payloadOffset + outIdx
            leData[outIdx] = unit.data[srcIdx + 1]
            leData[outIdx + 1] = unit.data[srcIdx]
            outIdx += 2
        }
        writePcmSafe(leData, pcmLen)
    }

    private fun initAacCodec(sampleRate: Int, channelCount: Int) {
        synchronized(codecLock) {
            isCodecConfigured = false
            try {
                audioCodec?.stop()
                audioCodec?.release()
            } catch (_: Exception) {}
            audioCodec = null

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
    }

    private fun initAudioTrack(sampleRate: Int, channelCount: Int) {
        val oldTrack: AudioTrack?
        synchronized(mediaLock) {
            if (audioTrack != null && activeTrackSampleRate == sampleRate && activeTrackChannelCount == channelCount) {
                return
            }

            val newTrack = try {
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

                log("Low-latency AudioTrack initialized (buffer: $bufferSize B, sampleRate: $sampleRate Hz, channels: $channelCount)")
                track
            } catch (e: Exception) {
                log("Error initializing AudioTrack: ${e.message}")
                return
            }

            // Assign the new AudioTrack before retiring the old one so outputJob never writes to a half-released reference
            oldTrack = audioTrack
            audioTrack = newTrack
            activeTrackSampleRate = sampleRate
            activeTrackChannelCount = channelCount
        }

        if (oldTrack != null) {
            try {
                oldTrack.pause()
                oldTrack.flush()
                oldTrack.stop()
                oldTrack.release()
            } catch (_: Exception) {}
        }
    }
}
