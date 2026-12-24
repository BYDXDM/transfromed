package com.example.transfer

/**
 * 原生 LAME（libmp3lame C）桥接：用于把 MediaCodec 解码出的 16bit 交错 PCM 快速压成 MP3。
 * 若原生库因 ABI 缺失等原因加载失败，isAvailable 为 false，调用方回退到纯 Java jump3r。
 */
internal object NativeLameBridge {
    val isAvailable: Boolean = try {
        System.loadLibrary("lame_bridge")
        true
    } catch (_: Throwable) {
        false
    }

    external fun nativeInit(sampleRate: Int, channels: Int, bitrateKbps: Int, quality: Int): Long
    external fun nativeEncodeInterleaved(handle: Long, pcm: ShortArray, samplesPerChannel: Int, out: ByteArray): Int
    external fun nativeFlush(handle: Long, out: ByteArray): Int
    external fun nativeClose(handle: Long)

    external fun nativeCreateCancelToken(): Long
    external fun nativeCancelToken(token: Long)
    external fun nativeFreeCancelToken(token: Long)
    external fun nativeCancelAllTranscodes()
    external fun nativeTranscodeFd(
        inputFd: Int,
        outputFd: Int,
        cancelToken: Long,
        bitrateKbps: Int,
        quality: Int,
        progressArr: IntArray
    ): LongArray


    fun cancelAllTranscodes() {
        if (isAvailable) {
            try { nativeCancelAllTranscodes() } catch (_: Throwable) {}
        }
    }
}

/**
 * 原生 LAME 流式编码器：接收任意长度的交错 PCM，内部攒成固定块送入 C 编码器。
 */
internal class NativeLameEncoder(
    sampleRate: Int,
    private val channels: Int,
    bitrateKbps: Int,
    quality: Int = 5,
    private val sink: (ByteArray) -> Unit
) {
    private var handle: Long = NativeLameBridge.nativeInit(sampleRate, channels, bitrateKbps, quality)
    private val chunkSamplesPerChannel = 1152 * 8
    private val outBuffer = ByteArray(32 * 1024)
    private var pending = ShortArray(chunkSamplesPerChannel * channels * 2)
    private var pendingCount = 0
    private var closed = false

    val isOpen: Boolean get() = handle != 0L && !closed

    init {
        check(isOpen) { "原生 LAME 初始化失败" }
    }

    fun write(interleaved: ShortArray, sampleCountPerChannel: Int) {
        check(isOpen) { "原生编码器已关闭" }
        if (sampleCountPerChannel <= 0) return
        val needed = sampleCountPerChannel * channels
        var srcOffset = 0
        var remaining = sampleCountPerChannel
        while (remaining > 0) {
            if (pendingCount == pending.size) flushFullChunks()
            val capacitySamples = (pending.size - pendingCount) / channels
            val n = minOf(remaining, capacitySamples)
            System.arraycopy(interleaved, srcOffset * channels, pending, pendingCount, n * channels)
            pendingCount += n * channels
            srcOffset += n
            remaining -= n
            if (pendingCount >= chunkSamplesPerChannel * channels) flushFullChunks()
        }
    }

    private fun flushFullChunks() {
        while (pendingCount >= chunkSamplesPerChannel * channels) {
            val n = NativeLameBridge.nativeEncodeInterleaved(
                handle, pending, chunkSamplesPerChannel, outBuffer
            )
            check(n >= 0) { "原生 MP3 编码失败，错误码 $n" }
            if (n > 0) sink(outBuffer.copyOf(n))
            val consumed = chunkSamplesPerChannel * channels
            val left = pendingCount - consumed
            if (left > 0) System.arraycopy(pending, consumed, pending, 0, left)
            pendingCount = left
        }
    }

    fun finish() {
        if (!isOpen) return
        try {
            if (pendingCount > 0) {
                val n = NativeLameBridge.nativeEncodeInterleaved(
                    handle, pending, pendingCount / channels, outBuffer
                )
                check(n >= 0) { "原生 MP3 尾帧编码失败，错误码 $n" }
                if (n > 0) sink(outBuffer.copyOf(n))
                pendingCount = 0
            }
            val n = NativeLameBridge.nativeFlush(handle, outBuffer)
            check(n >= 0) { "原生 MP3 flush 失败，错误码 $n" }
            if (n > 0) sink(outBuffer.copyOf(n))
        } finally {
            close()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        if (handle != 0L) {
            NativeLameBridge.nativeClose(handle)
            handle = 0L
        }
    }
}
