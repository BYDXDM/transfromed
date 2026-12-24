package com.example

import android.media.MediaExtractor
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.transfer.NativeLameBridge
import com.example.transfer.NativeLameEncoder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class NativeMp3InstrumentedTest {

    @Test(timeout = 60_000)
    fun nativeLameEncodesPcmToValidMp3() {
        assertTrue("原生 LAME 库应已加载", NativeLameBridge.isAvailable)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outFile = File(context.cacheDir, "native_lame_unit.mp3")
        val chunk = 1152 * 8
        val pcm = ShortArray(chunk * 2) {
            (sin(it * 0.05) * 18000 + sin(it * 0.21) * 5000).toInt().toShort()
        }
        var totalBytes = 0L
        val head = ByteArray(3)
        val enc = NativeLameEncoder(44_100, 2, 192) { bytes ->
            if (totalBytes == 0L) System.arraycopy(bytes, 0, head, 0, minOf(3, bytes.size))
            totalBytes += bytes.size
            outFile.appendBytes(bytes)
        }
        outFile.writeBytes(ByteArray(0))
        try {
            val iterations = (44_100 * 10L / chunk).toInt()
            repeat(iterations) { enc.write(pcm, chunk) }
            enc.finish()
            // 10 秒 192kbps CBR 理论大小约 240KB，允许少量帧头余量
            assertTrue("输出字节数异常: $totalBytes", totalBytes in 200_000..300_000)
            assertEquals(0xFF, head[0].toInt() and 0xFF)
            assertEquals(0xE0, head[1].toInt() and 0xE0)
        } finally {
            outFile.delete()
        }
    }

    @Test(timeout = 180_000)
    fun bilibiliMp3DownloadEndToEnd(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        NetworkDownloader.updateVideoPreferences(64, "")
        val output = File(context.cacheDir, "it_bili_song.mp3")
        output.delete()
        var lastMsg = ""
        val intermediateTranscodeMsgs = java.util.Collections.synchronizedList(mutableListOf<String>())
        try {
            val ok = NetworkDownloader.downloadVideo(
                context = context,
                url = "https://www.bilibili.com/video/BV1BZbSzZEGT",
                outputUri = Uri.fromFile(output),
                isMp3 = true,
                onProgress = { pct, msg ->
                    lastMsg = msg
                    if (pct > 0.85f && pct < 0.999f) synchronized(intermediateTranscodeMsgs) {
                        intermediateTranscodeMsgs.add(msg)
                    }
                }
            )
            assertTrue("原生转码期间应有中间进度回调，避免进度条停在85%不动: $intermediateTranscodeMsgs",
                intermediateTranscodeMsgs.isNotEmpty())
            assertTrue("B站 MP3 下载应成功（最后状态: $lastMsg）", ok)
            assertTrue("MP3 文件大小异常: ${output.length()}", output.length() > 4_000_000)

            val ex = MediaExtractor()
            val durationUs = try {
                ex.setDataSource(context, Uri.fromFile(output), null)
                val format = ex.getTrackFormat(0)
                if (format.containsKey(android.media.MediaFormat.KEY_DURATION)) {
                    format.getLong(android.media.MediaFormat.KEY_DURATION)
                } else -1L
            } finally {
                ex.release()
            }
            // 原曲 4:30（约 270 秒）；旧实现若声道/采样换算错会出现成倍偏差
            assertTrue("MP3 时长应接近 270s，实际 ${durationUs / 1e6}s", durationUs in 250_000_000L..290_000_000L)
        } finally {
            output.delete()
        }
    }
}
