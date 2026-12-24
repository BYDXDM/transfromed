package com.example

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliMediaSelectionTest {
    @Test
    fun `prefers muxed durl for mp4`() {
        val data = JSONObject("""
            {"durl":[{"url":"https://cdn.example/video.mp4"}],"dash":{"video":[{"baseUrl":"https://cdn.example/video-only"}]}}
        """.trimIndent())

        val selection = NetworkDownloader.selectBilibiliMedia(data, isMp3 = false)

        assertEquals("https://cdn.example/video.mp4", selection.mediaUrl)
        assertFalse(selection.isAudioStreamDirect)
    }

    @Test
    fun `uses dash audio directly for mp3 even when durl exists`() {
        val data = JSONObject("""
            {"durl":[{"url":"https://cdn.example/video.mp4"}],"dash":{"audio":[{"baseUrl":"","backupUrl":["https://cdn.example/audio.m4a"]}]}}
        """.trimIndent())

        val selection = NetworkDownloader.selectBilibiliMedia(data, isMp3 = true)

        assertEquals("https://cdn.example/audio.m4a", selection.mediaUrl)
        assertTrue(selection.isAudioStreamDirect)
    }

    @Test
    fun `MP4 never falls back to a video-only DASH track`() {
        val data = JSONObject("""
            {"dash":{"video":[{"baseUrl":"https://cdn.example/video-only.m4s"}],"audio":[{"baseUrl":"https://cdn.example/audio.m4a"}]}}
        """.trimIndent())

        val selection = NetworkDownloader.selectBilibiliMedia(data, isMp3 = false)

        assertEquals(null, selection.mediaUrl)
        assertFalse(selection.isAudioStreamDirect)
    }

    @Test
    fun `picks highest bandwidth dash audio regardless of array order`() {
        val data = JSONObject(
            """
            {"dash":{"audio":[
              {"id":30216,"bandwidth":65698,"baseUrl":"https://cdn.example/low-65k.m4a"},
              {"id":30280,"bandwidth":184052,"baseUrl":"https://cdn.example/high-184k.m4a"},
              {"id":30232,"bandwidth":82687,"baseUrl":"https://cdn.example/mid-82k.m4a"}
            ]}}
            """.trimIndent()
        )
        val selection = NetworkDownloader.selectBilibiliMedia(data, isMp3 = true)
        assertEquals("https://cdn.example/high-184k.m4a", selection.mediaUrl)
        assertTrue(selection.isAudioStreamDirect)
    }

    @Test
    fun `skips invalid urls when picking highest bandwidth dash audio`() {
        val data = JSONObject(
            """
            {"dash":{"audio":[
              {"id":30280,"bandwidth":184052,"baseUrl":"javascript:bad"},
              {"id":30232,"bandwidth":82687,"baseUrl":"","backupUrl":["https://cdn.example/backup.m4a"]}
            ]}}
            """.trimIndent()
        )
        val selection = NetworkDownloader.selectBilibiliMedia(data, isMp3 = true)
        assertEquals("https://cdn.example/backup.m4a", selection.mediaUrl)
    }

    @Test
    fun `rejects non-http media urls`() {
        val data = JSONObject("""
            {"durl":[{"url":"javascript:bad"}],"dash":{"video":[{"baseUrl":"file:///bad"}]}}
        """.trimIndent())

        val selection = NetworkDownloader.selectBilibiliMedia(data, isMp3 = false)

        assertEquals(null, selection.mediaUrl)
    }
}
