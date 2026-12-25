package com.example

import org.junit.Assert.assertEquals
import org.junit.Test

class FolderDisplayNameTest {

    @Test
    fun nestedPrimaryPath_showsLastTwoSegments() {
        assertEquals("Music/2", formatFolderDisplay("primary:Music/2", "2"))
        assertEquals("Download/Songs", formatFolderDisplay("primary:Download/Songs", "Songs"))
    }

    @Test
    fun rootChildPath_includesStorageRootContext() {
        assertEquals("内部存储/2", formatFolderDisplay("primary:2", "2"))
    }

    @Test
    fun rootTree_showsRootLabel() {
        assertEquals("内部存储根目录", formatFolderDisplay("primary:", "内部存储"))
        assertEquals("内部存储根目录", formatFolderDisplay("primary:/", ""))
    }

    @Test
    fun nonPrimaryVolumeOrInvalidId_fallsBackToDocumentName() {
        assertEquals("SD卡目录", formatFolderDisplay("1234-ABCD:Music", "SD卡目录"))
        assertEquals("下载目录", formatFolderDisplay("garbage-without-colon", "下载目录"))
        assertEquals("已选择文件夹", formatFolderDisplay(null, null))
    }
}
