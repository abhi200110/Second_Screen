package com.example.pad2display.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Surface
import com.example.pad2display.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue

private const val TAG = "VideoDecoder"

data class NalUnitInfo(val type: Int, val offset: Int, val length: Int)

/**
 * Supported video coding standards for Miracast / Wi-Fi Display.
 */
enum class VideoCodecType(
    val mimeType: String,
    val displayName: String,
    val defaultDecoderName: String
) {
    AVC(
        mimeType = MediaFormat.MIMETYPE_VIDEO_AVC,
        displayName = "H.264 / AVC",
        defaultDecoderName = "c2.qti.avc.decoder"
    ),
    HEVC(
        mimeType = MediaFormat.MIMETYPE_VIDEO_HEVC,
        displayName = "H.265 / HEVC",
        defaultDecoderName = "c2.qti.hevc.decoder"
    )
}

class VideoDecoder(
    private val onLog: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile
    private var codec: MediaCodec? = null
    @Volatile
    private var renderSurface: Surface? = null
    private var outputJob: Job? = null
    private var inputJob: Job? = null
    @Volatile
    private var isConfigured = false
    @Volatile
    private var configuredWithCsd = false
    @Volatile
    private var framesRendered = 0L
    @Volatile
    private var lastLoggedCodecErrorMs = 0L
    @Volatile
    private var lastLoggedOverflowMs = 0L
    private var suppressedOverflowLogs = 0
    @Volatile
    private var awaitingKeyframe = false

    val framesRenderedCount: Long
        get() = framesRendered

    var onRequestKeyframe: (() -> Unit)? = null

    // Active codec standard state
    private val _activeCodecType = MutableStateFlow(VideoCodecType.AVC)
    val activeCodecType: StateFlow<VideoCodecType> = _activeCodecType.asStateFlow()

    private val _decoderName = MutableStateFlow(VideoCodecType.AVC.defaultDecoderName)
    val decoderName: StateFlow<String> = _decoderName.asStateFlow()

    // Cached Parameter Sets for immediate decoder bootstrapping
    @Volatile
    var cachedVps: ByteArray? = null
        private set
    @Volatile
    var cachedSps: ByteArray? = null
        private set
    @Volatile
    var cachedPps: ByteArray? = null
        private set
    @Volatile
    private var pendingKeyframe: ByteArray? = null

    private data class AccessUnit(
        val data: ByteArray,
        val length: Int,
        val ptsUs: Long,
        val isKeyframe: Boolean
    )

    // Decoupled input queue so RTP UDP reception is never blocked by MediaCodec.
    // Dedicated lightweight lock guards queue + awaitingKeyframe transitions without contending with codec init/release.
    private val inputQueue = LinkedBlockingQueue<AccessUnit>(60)
    private val queueStateLock = Any()

    private val _activeFormat = MutableStateFlow<VideoFormatInfo?>(null)
    val activeFormat: StateFlow<VideoFormatInfo?> = _activeFormat.asStateFlow()

    private val _latencyProfile = MutableStateFlow(LatencyProfile.BALANCED)
    val latencyProfile: StateFlow<LatencyProfile> = _latencyProfile.asStateFlow()

    fun setLatencyProfile(profile: LatencyProfile) {
        var trimmedForKeyframe = false
        synchronized(queueStateLock) {
            if (_latencyProfile.value == profile) return
            _latencyProfile.value = profile
            if (inputQueue.size >= profile.maxQueueFrames) {
                awaitingKeyframe = true
                inputQueue.clear()
                trimmedForKeyframe = true
            }
        }
        log("Latency profile set to ${profile.title} (queue cap=${profile.maxQueueFrames} frames)")
        if (trimmedForKeyframe) {
            onRequestKeyframe?.invoke()
        }
    }

    private data class DetachedCodec(
        val codec: MediaCodec?,
        val inputJob: Job?,
        val outputJob: Job?
    )

    fun setCodecType(newType: VideoCodecType) {
        val surface = synchronized(this) {
            if (_activeCodecType.value == newType) return
            val oldType = _activeCodecType.value
            log("Switching video codec standard: ${oldType.displayName} -> ${newType.displayName}")
            _activeCodecType.value = newType
            _decoderName.value = newType.defaultDecoderName

            // Reset parameter sets for new codec type
            cachedVps = null
            cachedSps = null
            cachedPps = null
            pendingKeyframe = null
            renderSurface
        }

        if (surface != null && surface.isValid) {
            initCodec(surface)
            onRequestKeyframe?.invoke()
        }
    }

    fun isSurfaceAttached(surface: Surface): Boolean =
        renderSurface === surface && codec != null && isConfigured

    fun setSurface(surface: Surface?) {
        if (surface != null && surface.isValid) {
            val needsInit = synchronized(this) {
                val hasCsd = cachedSps != null && cachedPps != null &&
                    (_activeCodecType.value != VideoCodecType.HEVC || cachedVps != null)
                if (renderSurface === surface && ((codec != null && isConfigured) || !hasCsd)) {
                    return
                }
                renderSurface = surface
                val c = codec
                if (c != null && isConfigured) {
                    try {
                        c.setOutputSurface(surface)
                        log("Dynamically re-attached Surface to active hardware decoder (${_activeFormat.value?.displayString ?: "running"})")
                        false
                    } catch (e: Exception) {
                        log("Dynamic setOutputSurface failed ($e), re-initializing codec on new surface")
                        true
                    }
                } else {
                    true
                }
            }
            if (needsInit) {
                initCodec(surface)
            }
            // Request fresh IDR keyframe to paint the new surface immediately
            onRequestKeyframe?.invoke()
        } else {
            synchronized(this) {
                renderSurface = surface
            }
            // When surface is detached (e.g. app in background or device rotating),
            // do not release codec immediately so SPS/PPS state and decoder continuity are kept alive!
            log("Surface detached (in background / rotating). Decoder keeping state alive.")
        }
    }

    private fun initCodec(surface: Surface) {
        val detached = synchronized(this) { detachCodecLocked() }
        finishReleaseCodec(detached)

        synchronized(this) {
            if (renderSurface !== surface || !surface.isValid) {
                return
            }
            val currentType = _activeCodecType.value
            val vps = cachedVps
            val sps = cachedSps
            val pps = cachedPps
            val hasCompleteCsd = sps != null && pps != null &&
                (currentType != VideoCodecType.HEVC || vps != null)
            if (!hasCompleteCsd) {
                // Defer MediaCodec creation until the first SPS/PPS keyframe arrives so the codec is configured once cleanly.
                renderSurface = surface
                log("Surface ready; waiting for initial ${currentType.displayName} SPS/PPS before starting decoder")
                return
            }
            if (codec != null && isConfigured) {
                return
            }
            try {
            val formatWithOperatingRate = buildDecoderFormat(
                codecType = currentType,
                vps = vps,
                sps = sps!!,
                pps = pps!!,
                includeOperatingRate = true
            )
            log(
                if (currentType == VideoCodecType.HEVC) {
                    "Configured MediaCodec for HEVC with cached VPS/SPS/PPS (${formatWithOperatingRate.getByteBuffer("csd-0")?.remaining() ?: 0} B in csd-0)"
                } else {
                    "Configured MediaCodec for AVC with cached SPS (${sps.size} B) & PPS (${pps.size} B)"
                }
            )
            val hasCsd = true

            val preferredCodec = createPreferredDecoder(currentType.mimeType)
            val preferredName = preferredCodec.name
            val newCodec: MediaCodec = try {
                preferredCodec.configure(formatWithOperatingRate, surface, null, 0)
                preferredCodec
            } catch (firstEx: Exception) {
                // Retry without 120fps operating-rate hint for 60Hz-capped SoC decoders
                log("Decoder $preferredName rejected KEY_OPERATING_RATE=120 (${firstEx.message}); retrying standard low-latency format")
                try {
                    preferredCodec.reset()
                    val fallbackFormat = buildDecoderFormat(
                        codecType = currentType,
                        vps = vps,
                        sps = sps,
                        pps = pps,
                        includeOperatingRate = false
                    )
                    preferredCodec.configure(fallbackFormat, surface, null, 0)
                    preferredCodec
                } catch (_: Exception) {
                    try { preferredCodec.release() } catch (_: Exception) {}
                    // If a vendor low-latency decoder rejected configuration, retry with system default decoder
                    val defaultCodec = MediaCodec.createDecoderByType(currentType.mimeType)
                    try {
                        val fallbackFormat = buildDecoderFormat(
                            codecType = currentType,
                            vps = vps,
                            sps = sps,
                            pps = pps,
                            includeOperatingRate = false
                        )
                        defaultCodec.configure(fallbackFormat, surface, null, 0)
                        log("Fell back to default decoder ${defaultCodec.name} after $preferredName failed")
                    } catch (fallbackEx: Exception) {
                        try { defaultCodec.release() } catch (_: Exception) {}
                        throw fallbackEx
                    }
                    defaultCodec
                }
            }
            newCodec.start()

            codec = newCodec
            isConfigured = true
            configuredWithCsd = hasCsd
            renderSurface = surface
            framesRendered = 0L
            _decoderName.value = newCodec.name
            log("Hardware ${currentType.displayName} Video Decoder started on Surface (${newCodec.name})")

            // Start dedicated input feeding worker (URGENT_DISPLAY priority prevents starvation during heavy pen input)
            inputJob = scope.launch {
                val tid = Process.myTid()
                val prevPriority = try {
                    Process.getThreadPriority(tid).also {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
                    }
                } catch (_: Throwable) {
                    null
                }
                try {
                while (isActive) {
                    val unit = try {
                        runInterruptible { inputQueue.take() }
                    } catch (_: InterruptedException) {
                        break
                    } catch (e: CancellationException) {
                        throw e
                    }

                    val c = codec ?: continue
                    if (!isConfigured) continue

                    try {
                        val maxAttempts = if (unit.isKeyframe) 4 else 2
                        var inIndex = -1
                        var attempt = 0
                        while (attempt < maxAttempts && isActive && isConfigured) {
                            inIndex = c.dequeueInputBuffer(if (unit.isKeyframe) 15000 else 10000)
                            if (inIndex >= 0) break
                            attempt++
                        }
                        if (inIndex >= 0) {
                            val inBuffer: ByteBuffer? = c.getInputBuffer(inIndex)
                            if (inBuffer != null) {
                                val capacity = inBuffer.capacity()
                                if (unit.length > capacity) {
                                    log("Warning: NAL size (${unit.length} B) exceeds buffer ($capacity B)")
                                    c.queueInputBuffer(inIndex, 0, 0, unit.ptsUs, 0)
                                } else {
                                    inBuffer.clear()
                                    inBuffer.put(unit.data, 0, unit.length)
                                    val flags = if (unit.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                                    c.queueInputBuffer(inIndex, 0, unit.length, unit.ptsUs, flags)
                                }
                            }
                        } else if (isActive && isConfigured) {
                            synchronized(queueStateLock) {
                                awaitingKeyframe = true
                                inputQueue.clear()
                            }
                            log("Warning: Dropped ${if (unit.isKeyframe) "IDR keyframe" else "P-frame"} (no decoder input buffer after $maxAttempts tries); requesting IDR")
                            onRequestKeyframe?.invoke()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (isActive && isConfigured) {
                            val now = System.currentTimeMillis()
                            if (now - lastLoggedCodecErrorMs > 2000) {
                                lastLoggedCodecErrorMs = now
                                log("Codec input exception: ${e.javaClass.simpleName}: ${e.message}")
                            }
                        }
                    }
                }
                } finally {
                    if (prevPriority != null && Process.myTid() == tid) {
                        try { Process.setThreadPriority(tid, prevPriority) } catch (_: Throwable) {}
                    }
                }
            }

            // Start output buffer polling loop (URGENT_DISPLAY priority for consistent low-latency rendering)
            outputJob = scope.launch {
                val tid = Process.myTid()
                val prevPriority = try {
                    Process.getThreadPriority(tid).also {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
                    }
                } catch (_: Throwable) {
                    null
                }
                val bufferInfo = MediaCodec.BufferInfo()
                var lastRenderTime = System.currentTimeMillis()
                try {

                while (isActive) {
                    val c = codec ?: break
                    try {
                        val outIndex = c.dequeueOutputBuffer(bufferInfo, 10000)
                        if (outIndex >= 0) {
                            val currentSurface = renderSurface
                            val shouldRender = currentSurface != null && currentSurface.isValid
                            c.releaseOutputBuffer(outIndex, shouldRender)
                            if (shouldRender) {
                                framesRendered++
                                lastRenderTime = System.currentTimeMillis()
                                if (framesRendered % 300L == 1L) {
                                    log("Video pipeline rendering active: $framesRendered frames displayed (${_decoderName.value})")
                                }
                            } else {
                                val now = System.currentTimeMillis()
                                if (now - lastLoggedCodecErrorMs > 2000) {
                                    lastLoggedCodecErrorMs = now
                                    log("Decoded output frame dropped because renderSurface is null/invalid")
                                }
                            }
                        } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val newFormat = c.outputFormat
                            log("Decoder output format changed: $newFormat")
                            val width = if (newFormat.containsKey("crop-right") && newFormat.containsKey("crop-left")) {
                                newFormat.getInteger("crop-right") - newFormat.getInteger("crop-left") + 1
                            } else {
                                newFormat.getInteger(MediaFormat.KEY_WIDTH)
                            }
                            val height = if (newFormat.containsKey("crop-bottom") && newFormat.containsKey("crop-top")) {
                                newFormat.getInteger("crop-bottom") - newFormat.getInteger("crop-top") + 1
                            } else {
                                newFormat.getInteger(MediaFormat.KEY_HEIGHT)
                            }
                            if (width > 0 && height > 0) {
                                val fmt = VideoFormatInfo(width, height)
                                _activeFormat.value = fmt
                                log("Active Video Format: ${fmt.displayString} (${_activeCodecType.value.displayName})")
                            }
                        }

                        // Auto-recovery: If frames are arriving in queue but not rendering for > 2.5s, request keyframe
                        if (inputQueue.isNotEmpty() && (System.currentTimeMillis() - lastRenderTime > 2500)) {
                            log("Self-healing: Decoder output quiet for 2.5s while frames queued. Requesting IDR keyframe...")
                            lastRenderTime = System.currentTimeMillis()
                            onRequestKeyframe?.invoke()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (isActive && isConfigured) {
                            val now = System.currentTimeMillis()
                            if (now - lastLoggedCodecErrorMs > 2000) {
                                lastLoggedCodecErrorMs = now
                                log("Codec output exception: ${e.javaClass.simpleName}: ${e.message}")
                            }
                        }
                    }
                }
                } finally {
                    if (prevPriority != null && Process.myTid() == tid) {
                        try { Process.setThreadPriority(tid, prevPriority) } catch (_: Throwable) {}
                    }
                }
            }

            // If a cached keyframe was stored before surface attached, queue it immediately
            pendingKeyframe?.let { kf ->
                inputQueue.offer(AccessUnit(kf, kf.size, System.nanoTime() / 1000, true))
            }
            } catch (e: Exception) {
                log("Failed to initialize MediaCodec (${currentType.mimeType}): ${e.message}")
            }
        }
    }

    /**
     * Feed video elementary stream access unit from TsDemuxer.
     * Extracts VPS/SPS/PPS, caches keyframes, and submits asynchronously to input queue.
     */
    fun decodeAccessUnit(data: ByteArray, length: Int, ptsUs: Long) {
        if (length <= 0 || length > data.size) return
        val isHevc = _activeCodecType.value == VideoCodecType.HEVC
        val nals = extractNalUnits(data, length, isHevc)
        var hasKeyframe = false

        if (isHevc) {
            for (nal in nals) {
                when (nal.type) {
                    32 -> { // VPS
                        val vpsBytes = normalizeNalWithStartCode(data.copyOfRange(nal.offset, nal.offset + nal.length))
                        if (cachedVps == null || !vpsBytes.contentEquals(cachedVps)) {
                            cachedVps = vpsBytes
                            log("Extracted and cached HEVC VPS (${vpsBytes.size} bytes)")
                        }
                    }
                    33 -> { // SPS
                        val spsBytes = normalizeNalWithStartCode(data.copyOfRange(nal.offset, nal.offset + nal.length))
                        if (cachedSps == null || !spsBytes.contentEquals(cachedSps)) {
                            cachedSps = spsBytes
                            log("Extracted and cached HEVC SPS (${spsBytes.size} bytes)")
                        }
                    }
                    34 -> { // PPS
                        val ppsBytes = normalizeNalWithStartCode(data.copyOfRange(nal.offset, nal.offset + nal.length))
                        if (cachedPps == null || !ppsBytes.contentEquals(cachedPps)) {
                            cachedPps = ppsBytes
                            log("Extracted and cached HEVC PPS (${ppsBytes.size} bytes)")
                        }
                    }
                    19, 20, 21 -> { // IDR_W_RADL, IDR_N_LP, CRA_NUT
                        hasKeyframe = true
                    }
                }
            }
        } else {
            for (nal in nals) {
                when (nal.type) {
                    7 -> { // SPS
                        val spsBytes = normalizeNalWithStartCode(data.copyOfRange(nal.offset, nal.offset + nal.length))
                        if (cachedSps == null || !spsBytes.contentEquals(cachedSps)) {
                            cachedSps = spsBytes
                            log("Extracted and cached AVC SPS (${spsBytes.size} bytes)")
                        }
                    }
                    8 -> { // PPS
                        val ppsBytes = normalizeNalWithStartCode(data.copyOfRange(nal.offset, nal.offset + nal.length))
                        if (cachedPps == null || !ppsBytes.contentEquals(cachedPps)) {
                            cachedPps = ppsBytes
                            log("Extracted and cached AVC PPS (${ppsBytes.size} bytes)")
                        }
                    }
                    5 -> { // IDR Keyframe
                        hasKeyframe = true
                    }
                }
            }
        }

        if (hasKeyframe) {
            pendingKeyframe = data.copyOf(length)
            if (reconfigureWithCsdIfNeeded()) {
                synchronized(queueStateLock) {
                    awaitingKeyframe = false
                }
                return
            }
        }

        var requestKeyframeForOverflow = false
        var trimmedToQueuedIdr = false
        var overflowQueuedCount = 0
        var overflowCap = 0
        synchronized(queueStateLock) {
            if (hasKeyframe) {
                awaitingKeyframe = false
                // Drop stale buffered frames when a fresh IDR keyframe arrives to minimize end-to-end latency
                inputQueue.clear()
            } else if (awaitingKeyframe) {
                // Skip corrupted P/B frames until the requested IDR keyframe arrives cleanly
                return
            }

            // Dynamic queue cap driven by LatencyProfile (4 / 16 / 36 frames) prevents wireless latency buildup.
            // Allow transient Wi-Fi arrival burst headroom when an IDR is already queued so bursts do not
            // thrash the GOP or spam wfd_idr_request.
            val maxQueued = _latencyProfile.value.maxQueueFrames
            if (inputQueue.size >= maxQueued && !hasKeyframe) {
                overflowQueuedCount = inputQueue.size
                overflowCap = maxQueued
                val queued = inputQueue.toList()
                val lastIdrIdx = queued.indexOfLast { it.isKeyframe }
                val burstCap = minOf(60, maxQueued + 12)
                if (lastIdrIdx > 0) {
                    // Trim stale frames strictly before the newest queued IDR to free headroom immediately
                    inputQueue.clear()
                    for (i in lastIdrIdx until queued.size) {
                        inputQueue.offer(queued[i])
                    }
                    val payload = if (length == data.size) data else data.copyOf(length)
                    if (inputQueue.size < burstCap) {
                        inputQueue.offer(AccessUnit(payload, length, ptsUs, false))
                    }
                    trimmedToQueuedIdr = true
                } else if (lastIdrIdx == 0 && inputQueue.size < burstCap) {
                    // IDR is still at head of queue during a brief Wi-Fi clump; absorb burst without dropping GOP
                    val payload = if (length == data.size) data else data.copyOf(length)
                    inputQueue.offer(AccessUnit(payload, length, ptsUs, false))
                } else {
                    awaitingKeyframe = true
                    inputQueue.clear()
                    requestKeyframeForOverflow = true
                }
            } else {
                val payload = if (length == data.size) data else data.copyOf(length)
                inputQueue.offer(AccessUnit(payload, length, ptsUs, hasKeyframe))
            }
        }
        if (trimmedToQueuedIdr) {
            logOverflowThrottled("Decoder input queue overflow ($overflowQueuedCount/$overflowCap frames); trimmed backlog to newest queued IDR")
        } else if (requestKeyframeForOverflow) {
            logOverflowThrottled("Decoder input queue overflow ($overflowQueuedCount/$overflowCap frames); dropping backlog & requesting IDR")
            onRequestKeyframe?.invoke()
        }
    }

    internal val isAwaitingKeyframeForTest: Boolean
        get() = awaitingKeyframe

    internal val queuedFrameCountForTest: Int
        get() = inputQueue.size

    private fun detachCodecLocked(): DetachedCodec? {
        val prevCodec = codec
        val prevIn = inputJob
        val prevOut = outputJob
        isConfigured = false
        configuredWithCsd = false
        codec = null
        inputJob = null
        outputJob = null
        synchronized(queueStateLock) {
            awaitingKeyframe = false
            inputQueue.clear()
        }
        return if (prevCodec != null || prevIn != null || prevOut != null) {
            DetachedCodec(prevCodec, prevIn, prevOut)
        } else {
            null
        }
    }

    private fun finishReleaseCodec(detached: DetachedCodec?) {
        if (detached == null) return
        val prevIn = detached.inputJob
        val prevOut = detached.outputJob
        // Join workers outside any lock before stopping/releasing MediaCodec so workers never race with native teardown
        if (prevIn != null || prevOut != null) {
            try {
                runBlocking {
                    withTimeoutOrNull(500) {
                        prevIn?.cancelAndJoin()
                        prevOut?.cancelAndJoin()
                    }
                }
            } catch (_: Exception) {}
        }

        val prevCodec = detached.codec
        if (prevCodec != null) {
            try {
                prevCodec.stop()
                prevCodec.release()
            } catch (_: Exception) {}
            log("Hardware Video Decoder released")
        }
        _activeFormat.value = null
    }

    fun releaseCodec() {
        val detached = synchronized(this) { detachCodecLocked() }
        finishReleaseCodec(detached)
    }

    private fun reconfigureWithCsdIfNeeded(): Boolean {
        val surface = synchronized(this) {
            if (configuredWithCsd) return false
            val s = renderSurface ?: return false
            if (!s.isValid) return false
            val sps = cachedSps ?: return false
            val pps = cachedPps ?: return false
            if (_activeCodecType.value == VideoCodecType.HEVC && cachedVps == null) return false

            log("Bootstrapping decoder with initial stream CSD (SPS ${sps.size}B, PPS ${pps.size}B)...")
            s
        }
        initCodec(surface)
        return true
    }

    internal fun buildDecoderFormat(
        codecType: VideoCodecType,
        vps: ByteArray?,
        sps: ByteArray,
        pps: ByteArray,
        includeOperatingRate: Boolean
    ): MediaFormat {
        val format = MediaFormat.createVideoFormat(codecType.mimeType, 1920, 1080)
        // Explicit 60 fps hint prevents Qualcomm C2 decoder from defaulting to frame-rate=1 & deep reorder queues
        format.setInteger(MediaFormat.KEY_FRAME_RATE, 60)
        // Low latency & realtime decoding flags for Snapdragon / Android 11+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        try {
            format.setInteger(MediaFormat.KEY_PRIORITY, 0) // 0 = realtime priority
            if (includeOperatingRate) {
                format.setInteger(MediaFormat.KEY_OPERATING_RATE, 120)
            }
        } catch (_: Exception) {}
        // 3 MB input buffer accommodating high-detail 3K / 4K IDR keyframes for HEVC, 2 MB for AVC
        val maxInputSize = if (codecType == VideoCodecType.HEVC) 3 * 1024 * 1024 else 2 * 1024 * 1024
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxInputSize)

        if (codecType == VideoCodecType.HEVC) {
            val csd0 = buildHevcCsd0(vps, sps, pps)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(csd0))
        } else {
            format.setByteBuffer("csd-0", ByteBuffer.wrap(sps))
            format.setByteBuffer("csd-1", ByteBuffer.wrap(pps))
        }
        return format
    }

    fun resetSession() {
        val detached = synchronized(this) {
            synchronized(queueStateLock) {
                awaitingKeyframe = false
            }
            val d = detachCodecLocked()
            cachedVps = null
            cachedSps = null
            cachedPps = null
            pendingKeyframe = null
            d
        }
        finishReleaseCodec(detached)
    }

    fun release() {
        resetSession()
        scope.coroutineContext[Job]?.cancel()
    }

    /**
     * Parse NAL units from Annex-B elementary stream.
     * For AVC (H.264), NAL type is (byte0 & 0x1F).
     * For HEVC (H.265), NAL type is ((byte0 ushr 1) & 0x3F).
     */
    fun extractNalUnits(data: ByteArray, length: Int, isHevc: Boolean): List<NalUnitInfo> {
        val list = mutableListOf<NalUnitInfo>()
        var i = 0
        var lastStart = -1
        var lastType = -1

        while (i <= length - 4) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                var startCodeLen = 0
                if (data[i + 2] == 1.toByte()) {
                    startCodeLen = 3
                } else if (data[i + 2] == 0.toByte() && i <= length - 5 && data[i + 3] == 1.toByte()) {
                    startCodeLen = 4
                }
                if (startCodeLen > 0) {
                    if (lastStart >= 0) {
                        list.add(NalUnitInfo(lastType, lastStart, i - lastStart))
                    }
                    val headerByte = data[i + startCodeLen].toInt()
                    lastType = if (isHevc) {
                        (headerByte ushr 1) and 0x3F
                    } else {
                        headerByte and 0x1F
                    }
                    lastStart = i
                    i += startCodeLen
                    continue
                }
            }
            i++
        }
        if (lastStart >= 0 && lastStart < length) {
            list.add(NalUnitInfo(lastType, lastStart, length - lastStart))
        }
        return list
    }

    fun buildHevcCsd0(vps: ByteArray?, sps: ByteArray, pps: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        vps?.let { out.write(normalizeNalWithStartCode(it)) }
        out.write(normalizeNalWithStartCode(sps))
        out.write(normalizeNalWithStartCode(pps))
        return out.toByteArray()
    }

    fun normalizeNalWithStartCode(raw: ByteArray): ByteArray {
        if (raw.size >= 4 && raw[0] == 0.toByte() && raw[1] == 0.toByte() && raw[2] == 0.toByte() && raw[3] == 1.toByte()) {
            return raw
        }
        if (raw.size >= 3 && raw[0] == 0.toByte() && raw[1] == 0.toByte() && raw[2] == 1.toByte()) {
            val out = ByteArray(raw.size + 1)
            out[0] = 0
            System.arraycopy(raw, 0, out, 1, raw.size)
            return out
        }
        val out = ByteArray(raw.size + 4)
        out[0] = 0; out[1] = 0; out[2] = 0; out[3] = 1
        System.arraycopy(raw, 0, out, 4, raw.size)
        return out
    }

    private fun log(msg: String) {
        onLog("[Decoder] $msg")
    }

    private fun logOverflowThrottled(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastLoggedOverflowMs >= 1000L) {
            val extra = if (suppressedOverflowLogs > 0) " (+$suppressedOverflowLogs suppressed)" else ""
            suppressedOverflowLogs = 0
            lastLoggedOverflowMs = now
            log("$msg$extra")
        } else {
            suppressedOverflowLogs++
        }
    }

    /**
     * Prefers a hardware-accelerated low-latency decoder (e.g. Qualcomm `c2.qti.avc.decoder.low_latency`
     * / `c2.qti.hevc.decoder.low_latency`) to minimize decode pipeline depth and frame jitter.
     * Falls back cleanly to MediaCodec.createDecoderByType(mimeType).
     */
    private fun createPreferredDecoder(mimeType: String): MediaCodec {
        val preferredName = findPreferredLowLatencyDecoderName(mimeType)
        if (preferredName != null) {
            try {
                return MediaCodec.createByCodecName(preferredName)
            } catch (e: Exception) {
                log("Preferred low-latency decoder $preferredName unavailable (${e.message}); falling back")
            }
        }
        return MediaCodec.createDecoderByType(mimeType)
    }

    companion object {
        internal fun findPreferredLowLatencyDecoderName(mimeType: String): String? {
            return try {
                val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
                val candidates = list.codecInfos.filter { info ->
                    !info.isEncoder &&
                        info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) } &&
                        isHardwareCodec(info)
                }
                // 1) Explicit *.low_latency vendor decoder name (e.g. c2.qti.avc.decoder.low_latency)
                candidates.firstOrNull { info ->
                    val n = info.name.lowercase()
                    n.contains("low_latency") || n.contains("low-latency") || n.contains("lowlatency")
                }?.name
                    // 2) Hardware decoder explicitly advertising FEATURE_LowLatency (API 30+)
                    ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        candidates.firstOrNull { info ->
                            try {
                                info.getCapabilitiesForType(mimeType)
                                    .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
                            } catch (_: Exception) {
                                false
                            }
                        }?.name
                    } else null
            } catch (_: Throwable) {
                null
            }
        }

        private fun isHardwareCodec(info: MediaCodecInfo): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                val n = info.name.lowercase()
                !n.startsWith("omx.google.") && !n.startsWith("c2.android.") && !n.contains(".sw")
            }
        }
    }
}
