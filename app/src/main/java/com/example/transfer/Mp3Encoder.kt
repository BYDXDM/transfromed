package com.example.transfer

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.example.utils.AppLogger
import de.sciss.jump3r.mpg.MPGLib
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.VbrMode
import de.sciss.jump3r.mp3.Version
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.min

// ============================================================================
// 真 MP3 编码：MediaCodec 解码 PCM → jump3r（LAME 的纯 Java 移植）压成 MP3 帧
// AOSP 的 MediaCodec 只有 MP3 解码器、没有编码器，MediaMuxer 只能封装 MP4/M4A，
// ffmpeg-kit 已退役，所以 MP3 只能自己编，jump3r 是唯一可用的纯 Java 路线。
// ============================================================================

/** LAME 固定以 1152 个采样点（每声道）编码一个 MPEG-1 Layer III 帧。 */
private const val FRAME_SAMPLES = 1152

/**
 * 按采样率算出该采样率所属 MPEG 版本允许的码率区间（kbps）。
 *
 * LAME 的码率表按 MPEG 版本分三档，超出区间 lame_init_params 会直接失败（返回负错误码），
 * 而不是自动取最近的合法值——所以必须自己钳：B站/YouTube 常给 22050Hz 音频，配 192kbps 就是必挂。
 * MPEG-1（>=32000Hz）32..320；MPEG-2（16000..31999Hz）8..160；MPEG-2.5（<16000Hz）8..64。
 */
private fun bitrateRangeFor(sampleRate: Int): IntRange = when {
    sampleRate >= 32_000 -> 32..320
    sampleRate >= 16_000 -> 8..160
    else -> 8..64
}

/** 单帧 MP3 输出上限：LAME 经验值 1.25 * 1152 + 7200 ≈ 8640 字节，这里留足余量。 */
private const val FRAME_OUT_BUFFER = 16384

/**
 * jump3r 的薄封装：只负责「PCM 采样 → MP3 字节」，不引用任何 Android API，JVM 单测可直接跑。
 *
 * jump3r 没有便捷入口，[Lame] 的各子模块必须手工接线、且顺序固定；参数也必须在
 * [Lame.lame_init] 之后、[Lame.lame_init_params] 之前按固定顺序设置，否则编码阶段会 NPE。
 */
internal class Mp3StreamEncoder(
    private val sampleRate: Int,
    private val channels: Int,
    bitrateKbps: Int,
    private val sink: (ByteArray) -> Unit
) {
    private val lame = Lame()
    private val flags: LameGlobalFlags
    private val frameLeft = IntArray(FRAME_SAMPLES)
    private val frameRight = IntArray(FRAME_SAMPLES)
    private val scaledLeft = IntArray(FRAME_SAMPLES)
    private val scaledRight = IntArray(FRAME_SAMPLES)
    private val outBuffer = ByteArray(FRAME_OUT_BUFFER)
    private var frameFill = 0
    private var closed = false

    init {
        require(channels == 1 || channels == 2) { "只支持单声道或立体声，实际 $channels 声道" }
        require(sampleRate > 0) { "采样率非法: $sampleRate" }

        val gainAnalysis = GainAnalysis()
        val bitStream = BitStream()
        val presets = Presets()
        val quantizePvt = QuantizePVT()
        val quantize = Quantize()
        val vbrTag = VBRTag()
        val version = Version()
        val id3 = ID3Tag()
        val reservoir = Reservoir()
        val takehiro = Takehiro()
        val mpgLib = MPGLib()

        lame.setModules(gainAnalysis, bitStream, presets, quantizePvt, quantize, vbrTag, version, id3, mpgLib)
        bitStream.setModules(gainAnalysis, mpgLib, version, vbrTag)
        id3.setModules(bitStream, version)
        presets.setModules(lame)
        quantize.setModules(bitStream, reservoir, quantizePvt, takehiro)

        flags = lame.lame_init()
        quantizePvt.setModules(takehiro, reservoir, lame.enc.psy)
        reservoir.setModules(bitStream)
        takehiro.setModules(quantizePvt)
        vbrTag.setModules(lame, bitStream, version)

        flags.num_channels = channels
        flags.in_samplerate = sampleRate
        flags.brate = bitrateKbps
        // 立体声用 JOINT_STEREO（LAME 默认，192kbps/44.1kHz 的头是 FF FB B0 64）
        flags.mode = if (channels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        flags.VBR = VbrMode.vbr_off
        flags.quality = 5
        id3.id3tag_init(flags)
        flags.write_id3tag_automatic = false
        // 关掉 ReplayGain：jump3r 的 BitStream.flush_bitstream 里有
        // assert (NEQ(RadioGain, GAIN_NOT_ENOUGH_SAMPLES))，样本数不足（空输入、极短文件）时会直接抛 AssertionError；
        // 我们输出的是不带 Xing/LAME 标签的纯 CBR，ReplayGain 本来也用不上
        flags.findReplayGain = false
        val rc = lame.lame_init_params(flags)
        check(rc >= 0) { "lame_init_params 失败，错误码 $rc" }
    }

    /**
     * 追加任意长度的 PCM 采样（每声道 [count] 个，取值范围与 16bit PCM 相同），
     * 攒满 1152 个就编一帧。单声道时 [right] 直接传 [left] 本身即可。
     */
    fun write(left: IntArray, right: IntArray, count: Int) {
        require(count <= left.size) { "左声道采样数 $count 超过数组长度 ${left.size}" }
        require(channels == 1 || count <= right.size) { "右声道采样数 $count 超过数组长度 ${right.size}" }
        var offset = 0
        while (offset < count) {
            val n = min(FRAME_SAMPLES - frameFill, count - offset)
            System.arraycopy(left, offset, frameLeft, frameFill, n)
            if (channels == 2) System.arraycopy(right, offset, frameRight, frameFill, n)
            frameFill += n
            offset += n
            if (frameFill == FRAME_SAMPLES) {
                emitFrame(FRAME_SAMPLES)
                frameFill = 0
            }
        }
    }

    /** 编掉不足一帧的尾巴，再 flush 出 LAME 的收尾帧，然后关闭。 */
    fun finish() {
        try {
            if (frameFill > 0) {
                emitFrame(frameFill)
                frameFill = 0
            }
            val n = lame.lame_encode_flush(flags, outBuffer, 0, outBuffer.size)
            check(n >= 0) { "lame_encode_flush 失败，错误码 $n" }
            if (n > 0) sink(outBuffer.copyOf(n))
        } finally {
            close()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        try {
            lame.lame_close(flags)
        } catch (_: Exception) {
        }
    }

    private fun emitFrame(count: Int) {
        // jump3r 的 lame_encode_buffer_int 把入参当 16.16 定点：内部先 *1/65536 还原成 16bit 量级，
        // 再按 16bit 满量程归一化。直接传 16bit PCM 会被压成 ~1e-5 的全静音帧，必须先左移 16 位。
        for (i in 0 until count) {
            scaledLeft[i] = frameLeft[i] shl 16
            if (channels == 2) scaledRight[i] = frameRight[i] shl 16
        }
        val right = if (channels == 1) scaledLeft else scaledRight
        val n = lame.lame_encode_buffer_int(flags, scaledLeft, right, count, outBuffer, 0, outBuffer.size)
        check(n >= 0) { "lame_encode_buffer_int 失败，错误码 $n" }
        if (n > 0) sink(outBuffer.copyOf(n))
    }
}

/**
 * 纯 JVM 的「PCM → MP3 字节」，不依赖任何 Android API，供单测验证帧同步字节等编码正确性。
 * Android 侧的 [encodeToMp3] 复用同一个 [Mp3StreamEncoder]，只是把 sink 换成文件流以便边编边写。
 */
internal fun encodePcmToMp3(
    pcmLeft: IntArray,
    pcmRight: IntArray,
    sampleRate: Int,
    channels: Int,
    bitrateKbps: Int
): ByteArray {
    val out = ByteArrayOutputStream()
    val encoder = Mp3StreamEncoder(sampleRate, channels, bitrateKbps) { out.write(it, 0, it.size) }
    try {
        val count = if (channels == 1) pcmLeft.size else min(pcmLeft.size, pcmRight.size)
        if (count > 0) encoder.write(pcmLeft, pcmRight, count)
        encoder.finish()
    } finally {
        encoder.close()
    }
    return out.toByteArray()
}

/**
 * 整文件原生双线程管道：一次 JNI 进入 C 层，解码喂料与 LAME 编码写盘并发执行。
 * 失败返回 false 由调用方走兜底路径（输出文件会被兜底路径用 "wt" 重新截断写入）。
 */
private suspend fun runNativePipelineOnce(
    context: Context,
    inputUri: Uri,
    outputUri: Uri,
    bitrateKbps: Int,
    onProgress: ((Float, String) -> Unit)?,
    basePct: Float,
    pctRange: Float,
    taskLabel: String
): Boolean {
    val resolver = context.contentResolver
    var inputPfd: ParcelFileDescriptor? = null
    var outputPfd: ParcelFileDescriptor? = null
    var cancelToken = 0L
    val tokenLock = Any()
    return try {
        inputPfd = resolver.openFileDescriptor(inputUri, "r") ?: return false
        outputPfd = resolver.openFileDescriptor(outputUri, "rwt") ?: return false
        cancelToken = NativeLameBridge.nativeCreateCancelToken()
        if (cancelToken == 0L) return false
        val tokenForCallback = cancelToken
        val handle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) {
                synchronized(tokenLock) {
                    if (cancelToken != 0L) NativeLameBridge.nativeCancelToken(cancelToken)
                }
            }
        }
        val progressArr = IntArray(1)
        val res = coroutineScope {
            val ticker = launch(Dispatchers.Default) {
                var lastShown = -1
                while (isActive) {
                    val permille = progressArr[0]
                    val pct10 = (permille / 10).coerceIn(0, 99)
                    if (pct10 > lastShown && onProgress != null) {
                        lastShown = pct10
                        val totalPct = basePct + (permille / 1000f) * pctRange
                        onProgress(totalPct, "$taskLabel: ${(totalPct * 100).toInt().coerceIn(0, 100)}%")
                    }
                    delay(150)
                }
            }
            try {
                NativeLameBridge.nativeTranscodeFd(inputPfd.fd, outputPfd.fd, tokenForCallback, bitrateKbps, 7, progressArr)
            } finally {
                ticker.cancel()
            }
        }
        currentCoroutineContext().ensureActive()
        val ok = res != null && res.size >= 6 && res[0] == 1L && res[3] > 0L
        if (ok) {
            AppLogger.log(
                context,
                "原生双线程转码完成: ${res[1]}Hz ${res[2]}声道，输出 ${res[4]} 字节，耗时 ${res[5]}ms"
            )
        }
        ok
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLogger.log(context, "原生双线程转码异常: ${e.message}")
        false
    } finally {
        try { inputPfd?.close() } catch (_: Exception) {}
        try { outputPfd?.close() } catch (_: Exception) {}
        synchronized(tokenLock) {
            if (cancelToken != 0L) {
                try { NativeLameBridge.nativeFreeCancelToken(cancelToken) } catch (_: Exception) {}
                cancelToken = 0L
            }
        }
    }
}

/**
 * 把 [inputUri] 里的音频轨解码成 PCM，再用 LAME 编成真正的 MP3 写入 [outputUri]。
 *
 * 任何失败都返回 false 并写日志，不向调用方抛异常（协程取消除外）。
 */
suspend fun encodeToMp3(
    context: Context,
    inputUri: Uri,
    outputUri: Uri,
    bitrateKbps: Int = 192,
    onProgress: ((Float, String) -> Unit)? = null,
    basePct: Float = 0f,
    pctRange: Float = 1f,
    taskLabel: String = "转码 MP3"
): Boolean = withContext(Dispatchers.IO) {
    if (NativeLameBridge.isAvailable) {
        if (runNativePipelineOnce(context, inputUri, outputUri, bitrateKbps, onProgress, basePct, pctRange, taskLabel)) {
            val totalPct = basePct + pctRange
            onProgress?.invoke(totalPct, "$taskLabel: ${(totalPct * 100).toInt().coerceIn(0, 100)}%")
            return@withContext true
        }
        currentCoroutineContext().ensureActive()
        AppLogger.log(context, "原生双线程转码管道未完成，回退逐帧 Java 路径重试")
    }

    var inputPfd: ParcelFileDescriptor? = null
    var extractor: MediaExtractor? = null
    var decoder: MediaCodec? = null
    var outStream: java.io.OutputStream? = null
    var encoder: Mp3StreamEncoder? = null
    var nativeEncoder: NativeLameEncoder? = null
    try {
        val resolver = context.contentResolver
        inputPfd = resolver.openFileDescriptor(inputUri, "r")
        if (inputPfd == null) {
            AppLogger.log(context, "MP3 转码失败: 无法打开输入文件 $inputUri")
            return@withContext false
        }
        val ex = MediaExtractor()
        extractor = ex
        ex.setDataSource(inputPfd.fileDescriptor)

        var audioTrack = -1
        var audioFormat: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val format = ex.getTrackFormat(i)
            if (format.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                audioTrack = i
                audioFormat = format
                break
            }
        }
        val mime = audioFormat?.getString(MediaFormat.KEY_MIME)
        if (audioTrack < 0 || audioFormat == null || mime == null) {
            AppLogger.log(context, "MP3 转码失败: 输入文件中没有音频轨道")
            return@withContext false
        }
        ex.selectTrack(audioTrack)
        val durationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
            audioFormat.getLong(MediaFormat.KEY_DURATION)
        } else {
            -1L
        }

        // 用 "wt"（w + truncate）直接拿输出流：既保证已有的同名文件被截断（"w" 在部分
        // DocumentsProvider 实现里不截断，会留下旧文件尾巴变成坏 MP3），
        // 又避免自己 openFileDescriptor 后再包 FileOutputStream —— 那样同一个 fd 会被
        // 流和 pfd 各关一次，第二次关闭会以 EBADF 抛出来。
        val rawOut = resolver.openOutputStream(outputUri, "wt")
        if (rawOut == null) {
            AppLogger.log(context, "MP3 转码失败: 无法写入输出文件 $outputUri")
            return@withContext false
        }
        val out = java.io.BufferedOutputStream(rawOut, 256 * 1024)
        outStream = out

        val dec = MediaCodec.createDecoderByType(mime)
        decoder = dec
        dec.configure(audioFormat, null, null, 0)
        dec.start()

        val bufferInfo = MediaCodec.BufferInfo()
        var sampleRate = 0
        var channels = 0
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        var expectedSamples = -1L
        var decodedSamples = 0L
        var nextProgressAt = 0L
        var progressStep = 0L
        var writtenBytes = 0L
        var leftScratch = IntArray(0)
        var rightScratch = IntArray(0)
        var interleavedScratch = ShortArray(0)

        // 采样率/声道数以解码器实际输出格式为准，不能硬编码；第一个输出缓冲前必定先收到 FORMAT_CHANGED。
        // 返回 false 表示「格式不可编码」，调用方必须据此退出并返回失败，不能当作已处理过继续跑。
        fun applyOutputFormat(): Boolean {
            if (encoder != null || nativeEncoder != null) return true
            val format = dec.outputFormat
            sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            // 先读原始声道数再校验：以前用 coerceIn(1, 2) 把 5.1 直接当立体声，
            // 于是 samples = size / (bytesPerSample * 2) 被算成 3 倍、只取每 6 个交错样本里的前 2 个，
            // 产出变速变调的文件而且全程不报错。多声道现在明确失败，绝不静默降混。
            val sourceChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (sourceChannels !in 1..2) {
                AppLogger.log(
                    context,
                    "MP3 转码失败: 音频为 $sourceChannels 声道（仅支持单声道/立体声），已放弃转码"
                )
                return false
            }
            channels = sourceChannels
            pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else {
                AudioFormat.ENCODING_PCM_16BIT
            }
            expectedSamples = if (durationUs > 0) durationUs * sampleRate / 1_000_000L else -1L
            progressStep = (sampleRate / 2).toLong().coerceAtLeast(1L) // 约每 0.5 秒音频回调一次
            nextProgressAt = progressStep
            // 码率按采样率所属 MPEG 版本的合法区间钳制，否则 22050Hz + 192kbps 会让
            // lame_init_params 直接失败，整个下载白跑
            val allowedBitrates = bitrateRangeFor(sampleRate)
            val effectiveBitrate = bitrateKbps.coerceIn(allowedBitrates.first, allowedBitrates.last)
            if (effectiveBitrate != bitrateKbps) {
                AppLogger.log(
                    context,
                    "MP3 码率已按采样率调整: ${sampleRate}Hz 不支持 ${bitrateKbps}kbps" +
                        "（合法范围 ${allowedBitrates.first}..${allowedBitrates.last}kbps），改用 ${effectiveBitrate}kbps"
                )
            }
            if (pcmEncoding == AudioFormat.ENCODING_PCM_16BIT && NativeLameBridge.isAvailable) {
                try {
                    nativeEncoder = NativeLameEncoder(sampleRate, channels, effectiveBitrate) { bytes ->
                        out.write(bytes)
                        writtenBytes += bytes.size
                    }
                    AppLogger.log(context, "MP3 编码器: 原生 LAME (libmp3lame)")
                } catch (e: Exception) {
                    AppLogger.log(context, "原生 LAME 初始化失败，回退 jump3r: ${e.message}")
                    nativeEncoder = null
                }
            }
            if (nativeEncoder == null) {
                encoder = Mp3StreamEncoder(sampleRate, channels, effectiveBitrate) { bytes ->
                    out.write(bytes)
                    writtenBytes += bytes.size
                }
                AppLogger.log(context, "MP3 编码器: 纯 Java jump3r（回退）")
            }
            return true
        }

        var inputDone = false
        var outputDone = false
        var formatUnsupported = false
        var idleAfterEos = 0
        var lastProgressAtMs = 0L
        while (!outputDone) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) {
                val inIndex = dec.dequeueInputBuffer(10_000L)
                if (inIndex >= 0) {
                    val inBuffer = dec.getInputBuffer(inIndex)
                    val size = if (inBuffer == null) -1 else ex.readSampleData(inBuffer, 0)
                    if (size < 0) {
                        dec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        dec.queueInputBuffer(inIndex, 0, size, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }

            val outIndex = dec.dequeueOutputBuffer(bufferInfo, 10_000L)
            when (outIndex) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    // while 里不能直接 return，所以用标志位 + break 退出后再统一返回 false
                    if (!applyOutputFormat()) {
                        formatUnsupported = true
                        break
                    }
                }
                MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    // 输入已结束却迟迟收不到 EOS 时兜底退出，避免坏文件把线程挂死
                    if (inputDone) {
                        idleAfterEos++
                        if (idleAfterEos > 200) {
                            AppLogger.log(context, "MP3 转码警告: 解码器未返回结束标记，提前收尾")
                            break
                        }
                    }
                }
                else -> {
                    if (outIndex >= 0) {
                        idleAfterEos = 0
                        val eos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val outBuffer = dec.getOutputBuffer(outIndex)
                        if (outBuffer != null && bufferInfo.size > 0) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            outBuffer.order(ByteOrder.LITTLE_ENDIAN)
                            if (encoder == null && nativeEncoder == null && !applyOutputFormat()) {
                                // 惰性初始化这条路径同样可能判出多声道，必须退出循环而不是继续算下标
                                formatUnsupported = true
                                break
                            }
                            val bytesPerSample = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                            val samples = bufferInfo.size / (bytesPerSample * channels)
                            if (samples > 0) {
                                val ne = nativeEncoder
                                if (ne != null && bytesPerSample == 2) {
                                    val totalShorts = samples * channels
                                    if (interleavedScratch.size < totalShorts) interleavedScratch = ShortArray(totalShorts)
                                    outBuffer.asShortBuffer().get(interleavedScratch, 0, totalShorts)
                                    ne.write(interleavedScratch, samples)
                                } else {
                                    if (leftScratch.size < samples) {
                                        leftScratch = IntArray(samples)
                                        rightScratch = IntArray(samples)
                                    }
                                    if (bytesPerSample == 4) {
                                        val floats = outBuffer.asFloatBuffer()
                                        for (i in 0 until samples) {
                                            leftScratch[i] = (floats.get() * 32767f).toInt().coerceIn(-32768, 32767)
                                            if (channels == 2) {
                                                rightScratch[i] = (floats.get() * 32767f).toInt().coerceIn(-32768, 32767)
                                            }
                                        }
                                    } else {
                                        val shorts = outBuffer.asShortBuffer()
                                        for (i in 0 until samples) {
                                            leftScratch[i] = shorts.get().toInt()
                                            if (channels == 2) rightScratch[i] = shorts.get().toInt()
                                        }
                                    }
                                    encoder?.write(leftScratch, if (channels == 1) leftScratch else rightScratch, samples)
                                }
                                decodedSamples += samples
                                val nowMs = System.currentTimeMillis()
                                if (onProgress != null && decodedSamples >= nextProgressAt && nowMs - lastProgressAtMs >= 250L) {
                                    lastProgressAtMs = nowMs
                                    val localPct = if (expectedSamples > 0) {
                                        (decodedSamples.toFloat() / expectedSamples).coerceIn(0f, 1f)
                                    } else {
                                        // 容器没写时长时用指数逼近，避免进度条一直停在 0%
                                        (1f - exp(-decodedSamples.toDouble() / (sampleRate * 30.0))).toFloat()
                                            .coerceIn(0f, 0.95f)
                                    }
                                    val totalPct = basePct + localPct * pctRange
                                    onProgress(totalPct, "$taskLabel: ${(totalPct * 100).toInt().coerceIn(0, 100)}%")
                                    nextProgressAt = decodedSamples + progressStep
                                }
                            }
                        }
                        dec.releaseOutputBuffer(outIndex, false)
                        if (eos) outputDone = true
                    }
                }
            }
        }

        // 格式不支持（如 5.1）时循环是被 break 出来的，原因已在 applyOutputFormat 里记过，这里只负责返回失败
        if (formatUnsupported) return@withContext false

        val mp3 = encoder
        val nativeMp3 = nativeEncoder
        if (mp3 == null && nativeMp3 == null) {
            AppLogger.log(context, "MP3 转码失败: 解码器没有输出任何音频数据")
            return@withContext false
        }
        // 零样本必须显式失败：LAME 对零样本调用 lame_encode_flush 仍会吐一个 1252 字节的合法静音帧，
        // 不加这道闸就会返回 true、给用户一个 1KB 无声文件还显示任务成功
        if (decodedSamples == 0L) {
            AppLogger.log(context, "MP3 转码失败: 解码器未产出任何 PCM 采样")
            return@withContext false
        }
        if (nativeMp3 != null) nativeMp3.finish() else mp3!!.finish()
        out.flush()
        if (onProgress != null) {
            val totalPct = basePct + pctRange
            onProgress(totalPct, "$taskLabel: ${(totalPct * 100).toInt().coerceIn(0, 100)}%")
        }
        AppLogger.log(
            context,
            "MP3 转码完成: ${sampleRate}Hz ${channels}声道 ${bitrateKbps}kbps，输出 ${writtenBytes} 字节"
        )
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLogger.log(context, "MP3 转码失败: ${e.message}")
        false
    } catch (e: AssertionError) {
        // jump3r 内部用 assert 做参数校验，开启断言时（单测/Gradle 默认开 -ea）会抛 Error 而不是 Exception
        AppLogger.log(context, "MP3 转码失败(编码器断言): ${e.message}")
        false
    } finally {
        try { decoder?.stop() } catch (_: Exception) {}
        try { decoder?.release() } catch (_: Exception) {}
        try { extractor?.release() } catch (_: Exception) {}
        try { nativeEncoder?.close() } catch (_: Exception) {}
        try { encoder?.close() } catch (_: Exception) {}
        try { outStream?.flush() } catch (_: Exception) {}
        try { outStream?.close() } catch (_: Exception) {}
        try { inputPfd?.close() } catch (_: Exception) {}
    }
}
