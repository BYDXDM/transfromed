package com.example

import com.example.transfer.DownloadStatus
import com.example.transfer.TransferHub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class TransferHubConcurrencyTest {
    @Test
    fun `concurrent claim never assigns same task twice`() {
        // TransferHub 未绑定 Android Context 时 persistTasks 为空实现，可直接在 JVM 测
        val tasks = TransferHub.tasks.value
        assertTrue(tasks.isEmpty())
        val count = 24
        for (i in 1..count) {
            assertTrue(TransferHub.enqueueDownload("https://example.com/$i", true, "f$i.mp3", "content://tree/x"))
        }

        val claimedIds = Collections.synchronizedList(mutableListOf<Long>())
        val start = CountDownLatch(1)
        val threads = List(8) {
            thread {
                start.await()
                while (true) {
                    val t = TransferHub.claimNextDownloadTask() ?: break
                    claimedIds.add(t.id)
                }
            }
        }
        start.countDown()
        threads.forEach { it.join(5000) }

        assertEquals(count, claimedIds.size)
        assertEquals("同一任务不能被两个并发 worker 重复认领", count, claimedIds.distinct().size)
        assertTrue(TransferHub.tasks.value.all { it.status == DownloadStatus.RUNNING })
        assertEquals(null, TransferHub.claimNextDownloadTask())
    }
}
