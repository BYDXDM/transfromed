package com.example

import com.example.transfer.Mp3StreamEncoder
import com.example.transfer.encodePcmToMp3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Arrays
import kotlin.math.PI
import kotlin.math.sin

/**
 * jump3r 编码链路的纯 JVM 验证。
 * Android 的 MediaCodec 在 JVM 单测里跑不了，所以只测「PCM 采样 → MP3 字节」这一段，
 * 重点断言 MPEG 帧同步字节与帧头字段，而不是只看长度。
 */
class Mp3EncoderTest {

    private fun sine(freqHz: Double, sampleRate: Int, sampleCount: Int, amplitude: Int): IntArray {
        val samples = IntArray(sampleCount)
        for (i in 0 until sampleCount) {
            samples[i] = (sin(2.0 * PI * freqHz * i / sampleRate) * amplitude).toInt()
        }
        return samples
    }

    private fun byteAt(bytes: ByteArray, index: Int): Int = bytes[index].toInt() and 0xFF

    private fun hex(bytes: ByteArray, count: Int = 4): String =
        (0 until minOf(count, bytes.size)).joinToString(" ") { String.format("%02X", byteAt(bytes, it)) }

    @Test
    fun `立体声 1 秒 44100Hz 正弦波编出 192kbps MPEG-1 Layer III 帧头`() {
        val sampleRate = 44100
        val left = sine(440.0, sampleRate, sampleRate, 12000)
        val right = sine(660.0, sampleRate, sampleRate, 9000)

        val mp3 = encodePcmToMp3(left, right, sampleRate, 2, 192)

        println("stereo first4=${hex(mp3)} size=${mp3.size}")
        assertTrue("编码结果不能为空", mp3.size > 0)
        assertTrue("1 秒 192kbps 至少应有 20000 字节，实际 ${mp3.size}", mp3.size > 20000)
        // 帧同步 11 位全 1，紧跟 MPEG-1(11) + Layer III(01)
        assertEquals(0xFF, byteAt(mp3, 0))
        assertEquals(0xFB, byteAt(mp3, 1))
        assertEquals(3, (byteAt(mp3, 1) shr 3) and 0x03) // MPEG-1
        assertEquals(1, (byteAt(mp3, 1) shr 1) and 0x03) // Layer III
        assertEquals(11, (byteAt(mp3, 2) shr 4) and 0x0F) // 192kbps
        assertEquals(0, (byteAt(mp3, 2) shr 2) and 0x03) // 44100Hz
        assertEquals(1, (byteAt(mp3, 3) shr 6) and 0x03) // joint stereo
    }

    @Test
    fun `单声道 48000Hz 走 MONO 路径也能产出合法帧头`() {
        val sampleRate = 48000
        val mono = sine(440.0, sampleRate, sampleRate / 2, 10000)

        val mp3 = encodePcmToMp3(mono, mono, sampleRate, 1, 128)

        println("mono first4=${hex(mp3)} size=${mp3.size}")
        assertTrue("编码结果不能为空", mp3.size > 0)
        assertEquals(0xFF, byteAt(mp3, 0))
        assertEquals(0xFB, byteAt(mp3, 1))
        assertEquals(9, (byteAt(mp3, 2) shr 4) and 0x0F) // 128kbps
        assertEquals(1, (byteAt(mp3, 2) shr 2) and 0x03) // 48000Hz
        assertEquals(3, (byteAt(mp3, 3) shr 6) and 0x03) // mono
    }

    @Test
    fun `有声输入不会被压成静音帧`() {
        val sampleRate = 48000
        val loud = sine(440.0, sampleRate, sampleRate, 12000)
        val silent = IntArray(sampleRate)

        val loudMp3 = encodePcmToMp3(loud, loud, sampleRate, 2, 192)
        val silentMp3 = encodePcmToMp3(silent, silent, sampleRate, 2, 192)

        // 直接把 16bit PCM 当 int 采样喂给 lame_encode_buffer_int 时，两者输出会完全一致（都是全静音帧）
        assertFalse(
            "有声输入与全零输入的编码结果完全相同，说明 PCM 被压成了静音",
            loudMp3.contentEquals(silentMp3)
        )
        val nonZero = loudMp3.count { it != 0.toByte() }
        println("loud nonZero=$nonZero/${loudMp3.size} silentSize=${silentMp3.size}")
        assertTrue("有声输入编码后非零字节仅 $nonZero/${loudMp3.size}，结果接近静音", nonZero > loudMp3.size / 4)
    }

    @Test
    fun `0 样本的空输入不崩溃`() {
        val mp3 = encodePcmToMp3(IntArray(0), IntArray(0), 44100, 2, 192)

        println("empty first4=${hex(mp3)} size=${mp3.size}")
        // 没有 PCM 时 LAME 仍会 flush 出一个合法的收尾帧，绝不能抛异常
        assertTrue("空输入也应产出合法收尾帧，实际 ${mp3.size} 字节", mp3.size >= 4)
        assertEquals(0xFF, byteAt(mp3, 0))
        assertEquals(0xFB, byteAt(mp3, 1))
    }

    @Test
    fun `分块写入与一次性编码产出完全相同的 MP3 字节`() {
        val sampleRate = 44100
        val sampleCount = sampleRate + 777 // 1 秒多，保证跨帧且末尾不足一帧
        val left = sine(440.0, sampleRate, sampleCount, 12000)
        // 左右幅度/频率不同，才能发现左右声道被写串
        val right = sine(660.0, sampleRate, sampleCount, 9000)

        // A：全量一次编码（encodePcmToMp3 内部自己 finish）
        val whole = encodePcmToMp3(left, right, sampleRate, 2, 192)

        // B：按不规则块长逐次 write，模拟设备上 MediaCodec 每次给 4096 字节≈1024 个样本、
        // 与 1152 的帧长不对齐的必经路径，覆盖 write() 里跨帧累积的逻辑
        val chunkSizes = intArrayOf(1000, 153, 1152, 7, 4096)
        val out = ByteArrayOutputStream()
        val encoder = Mp3StreamEncoder(sampleRate, 2, 192) { out.write(it, 0, it.size) }
        try {
            var offset = 0
            var turn = 0
            while (offset < sampleCount) {
                val n = minOf(chunkSizes[turn % chunkSizes.size], sampleCount - offset)
                encoder.write(
                    Arrays.copyOfRange(left, offset, offset + n),
                    Arrays.copyOfRange(right, offset, offset + n),
                    n
                )
                offset += n
                turn++
            }
            encoder.finish()
        } finally {
            encoder.close()
        }
        val chunked = out.toByteArray()

        println("whole size=${whole.size} chunked size=${chunked.size} equal=${whole.contentEquals(chunked)}")
        assertTrue("一次性编码结果不能为空", whole.size > 0)
        assertArrayEquals("分块写入与一次性编码的 MP3 字节必须完全一致", whole, chunked)
    }
}
