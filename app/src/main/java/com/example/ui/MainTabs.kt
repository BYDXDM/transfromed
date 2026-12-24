package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.net.Uri
import com.example.NetworkDownloader
import com.example.data.ConversionHistory
import com.example.transfer.DownloadStatus
import com.example.transfer.DownloadTask
import com.example.transfer.dateGroupKey
import com.example.transfer.getFileName
import com.example.viewmodel.MainViewModel

// ===================== 下载 Tab =====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadTabContent(
    cardColor: Color,
    mode: Int,
    onModeChange: (Int) -> Unit,
    songQuery: String,
    onSongQueryChange: (String) -> Unit,
    isSongSearching: Boolean,
    songToast: String,
    onSearchSong: () -> Unit,
    songResults: List<NetworkDownloader.SongResult>,
    selectedSongIds: Set<String>,
    onToggleSongSelect: (String) -> Unit,
    onSelectAllSongs: (Boolean) -> Unit,
    onDownloadOneSong: (NetworkDownloader.SongResult) -> Unit,
    onDownloadSelectedSongs: () -> Unit,
    videoUrl: String,
    onVideoUrlChange: (String) -> Unit,
    onPasteUrl: () -> Unit,
    isFetchingVideoTitle: Boolean,
    fetchedVideoTitle: String?,
    customVideoTitle: String,
    onCustomTitleChange: (String) -> Unit,
    biliPages: List<NetworkDownloader.BiliPage>,
    selectedPage: NetworkDownloader.BiliPage?,
    onSelectPage: (NetworkDownloader.BiliPage) -> Unit,
    videoQuality: Int,
    onQualityChange: (Int) -> Unit,
    onDownloadLink: (Boolean) -> Unit,
    tasks: List<DownloadTask>,
    onRetryTask: (Long) -> Unit,
    onRemoveTask: (Long) -> Unit,
    onClearFinished: () -> Unit,
    onCancelAll: () -> Unit,
    clipboardSuggestion: String?,
    onAcceptClipboard: () -> Unit,
    onDismissClipboard: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (clipboardSuggestion != null) {
            item(key = "clipboard_tip") {
                Card(
                    shape = SectionCardShape,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = cardColor.alpha)
                    )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("剪贴板有可用链接", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = onAcceptClipboard) { Text("填入解析") }
                        IconButton(onClick = onDismissClipboard, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Clear, contentDescription = "忽略", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // 搜歌 / 链接 分段切换
        item(key = "mode_switch") {
            Card(
                shape = SectionCardShape,
                colors = CardDefaults.cardColors(containerColor = cardColor)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TabRow(
                        selectedTabIndex = mode,
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.primary
                    ) {
                        Tab(selected = mode == 0, onClick = { onModeChange(0) }, text = { Text("搜歌") })
                        Tab(selected = mode == 1, onClick = { onModeChange(1) }, text = { Text("链接解析") })
                    }

                    if (mode == 0) {
                        OutlinedTextField(
                            value = songQuery,
                            onValueChange = onSongQueryChange,
                            placeholder = { Text("输入歌手 / 歌名，如：周杰伦 晴天") },
                            leadingIcon = { Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(20.dp)) },
                            trailingIcon = {
                                Row {
                                    if (songQuery.isNotEmpty()) {
                                        IconButton(onClick = { onSongQueryChange("") }) {
                                            Icon(Icons.Default.Clear, contentDescription = "清空", modifier = Modifier.size(20.dp))
                                        }
                                    }
                                    IconButton(onClick = onSearchSong, enabled = !isSongSearching) {
                                        if (isSongSearching) {
                                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.Default.Search, contentDescription = "搜索")
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { onSearchSong() })
                        )
                        Text(
                            text = if (songToast.isNotEmpty()) songToast else "B站优先、YouTube 兜底；点右侧 MP3 直接加入下载",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        OutlinedTextField(
                            value = videoUrl,
                            onValueChange = onVideoUrlChange,
                            label = { Text("视频链接") },
                            placeholder = { Text("B站(BV/AV) / b23.tv / X / YouTube / 直链") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            trailingIcon = {
                                Row {
                                    if (videoUrl.isNotEmpty()) {
                                        IconButton(onClick = { onVideoUrlChange("") }) {
                                            Icon(Icons.Default.Clear, contentDescription = "清空链接", modifier = Modifier.size(20.dp))
                                        }
                                    }
                                    IconButton(onClick = onPasteUrl) {
                                        Icon(Icons.Default.ContentPaste, contentDescription = "粘贴剪贴板", modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        )
                        if (isFetchingVideoTitle) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("正在抓取标题...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        } else if (fetchedVideoTitle != null || videoUrl.isNotBlank()) {
                            OutlinedTextField(
                                value = customVideoTitle,
                                onValueChange = onCustomTitleChange,
                                label = { Text("文件名标题") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                leadingIcon = { Icon(Icons.Default.Title, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                trailingIcon = {
                                    if (fetchedVideoTitle != null) {
                                        IconButton(onClick = { onCustomTitleChange(fetchedVideoTitle ?: "") }) {
                                            Icon(Icons.Default.Refresh, contentDescription = "重置标题", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            )
                        }
                        if (biliPages.size > 1) {
                            Text("分P选择（当前 P${selectedPage?.page ?: 1}）", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                biliPages.take(30).forEach { page ->
                                    FilterChip(
                                        selected = selectedPage?.cid == page.cid,
                                        onClick = { onSelectPage(page) },
                                        label = { Text("P${page.page}", maxLines = 1) }
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("画质", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            listOf(16 to "360P", 32 to "480P", 64 to "720P", 80 to "1080P").forEach { (qn, label) ->
                                FilterChip(selected = videoQuality == qn, onClick = { onQualityChange(qn) }, label = { Text(label) })
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { onDownloadLink(false) },
                                enabled = videoUrl.isNotEmpty(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("视频 MP4", maxLines = 1)
                            }
                            Button(
                                onClick = { onDownloadLink(true) },
                                enabled = videoUrl.isNotEmpty(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("音频 MP3", maxLines = 1)
                            }
                        }
                        Text("已有任务在跑也可继续加入队列，后台最多 3 首并发下载", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // 队列 / 进度就在输入框下方，首屏可见
        item(key = "queue_header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val runningCount = tasks.count { it.status == DownloadStatus.RUNNING }
                SectionHeader(
                    icon = Icons.Default.Queue,
                    title = if (runningCount > 0) "正在下载 ($runningCount/${tasks.size})" else "下载队列 (${tasks.size})",
                    modifier = Modifier.weight(1f)
                )
                Row {
                    if (tasks.any { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.WAITING }) {
                        TextButton(onClick = onCancelAll) { Text("取消全部", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge) }
                    } else if (tasks.isNotEmpty()) {
                        TextButton(onClick = onClearFinished) { Text("清空", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }

        if (tasks.isEmpty()) {
            item(key = "queue_empty") {
                Surface(
                    color = cardColor,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "暂无下载任务，点歌右侧「MP3」一键开始",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(tasks, key = { it.id }) { task ->
                DownloadTaskRow(task, cardColor, onRetryTask, onRemoveTask)
            }
        }

        // 搜歌模式下的多选操作条 + 内嵌结果
        if (mode == 0 && songResults.isNotEmpty()) {
            item(key = "results_header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "搜索结果（${songResults.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            val allSelected = songResults.all { selectedSongIds.contains(it.videoId) }
                            onSelectAllSongs(!allSelected)
                        }) {
                            val allSelected = songResults.all { selectedSongIds.contains(it.videoId) }
                            Text(if (allSelected) "取消全选" else "全选", style = MaterialTheme.typography.labelLarge)
                        }
                        if (selectedSongIds.isNotEmpty()) {
                            Button(onClick = onDownloadSelectedSongs, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                                Text("下载选中 (${selectedSongIds.size})", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
            items(songResults, key = { it.videoId + "_" + it.source }) { song ->
                SongResultRow(
                    song = song,
                    checked = selectedSongIds.contains(song.videoId),
                    cardColor = cardColor,
                    onToggle = { onToggleSongSelect(song.videoId) },
                    onDownload = { onDownloadOneSong(song) }
                )
            }
        }
    }
}

@Composable
private fun SongResultRow(
    song: NetworkDownloader.SongResult,
    checked: Boolean,
    cardColor: Color,
    onToggle: () -> Unit,
    onDownload: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f) else cardColor
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() }, modifier = Modifier.size(36.dp))
            Column(modifier = Modifier.weight(1f).clickable { onToggle() }) {
                Text(song.title, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text(
                    "${if (song.source == "bilibili") "B站" else "YouTube"} · ${song.channel} · ${song.duration}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Button(
                onClick = onDownload,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("MP3")
            }
        }
    }
}

@Composable
private fun DownloadTaskRow(
    task: DownloadTask,
    cardColor: Color,
    onRetryTask: (Long) -> Unit,
    onRemoveTask: (Long) -> Unit
) {
    val isTranscoding = task.message.contains("转码") && task.status == DownloadStatus.RUNNING
    val accent = when (task.status) {
        DownloadStatus.RUNNING -> if (isTranscoding) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
        DownloadStatus.DONE -> MaterialTheme.colorScheme.tertiary
        DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        DownloadStatus.WAITING -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = when (task.status) {
                DownloadStatus.RUNNING -> accent.copy(alpha = 0.13f * cardColor.alpha + 0.85f * cardColor.alpha)
                DownloadStatus.FAILED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                else -> cardColor
            }
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = when (task.status) {
                        DownloadStatus.WAITING -> Icons.Default.Schedule
                        DownloadStatus.RUNNING -> Icons.Default.Downloading
                        DownloadStatus.DONE -> Icons.Default.CheckCircle
                        DownloadStatus.FAILED -> Icons.Default.ErrorOutline
                    },
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(task.fileName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${if (task.isAudio) "MP3" else "MP4"} · ${task.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (task.status == DownloadStatus.DONE && !task.outputUri.isNullOrEmpty()) {
                    IconButton(onClick = {
                        com.example.ui.openFile(context, task.outputUri, if (task.isAudio) "下载音频(MP3)" else "下载视频(MP4)")
                    }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.OpenInNew, contentDescription = "打开", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    }
                }
                if (task.status == DownloadStatus.FAILED) {
                    IconButton(onClick = { onRetryTask(task.id) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "重试", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    }
                }
                if (task.status != DownloadStatus.RUNNING) {
                    IconButton(onClick = { onRemoveTask(task.id) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "移除", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (task.status == DownloadStatus.RUNNING || task.status == DownloadStatus.WAITING || task.status == DownloadStatus.DONE) {
                LinearProgressIndicator(
                    progress = { if (task.status == DownloadStatus.DONE) 1f else task.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = accent,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
}

// ===================== 转换 Tab =====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConvertTabContent(
    cardColor: Color,
    convertMode: Int,
    onConvertModeChange: (Int) -> Unit,
    fixedDirName: String?,
    onPickFixedDir: () -> Unit,
    onClearFixedDir: () -> Unit,
    currentUris: List<Uri>,
    fileSizeText: String,
    onImport: () -> Unit,
    onClearFiles: () -> Unit,
    onRemoveFile: (Uri) -> Unit,
    hasSavedDir: Boolean,
    onStartConvert: () -> Unit,
    onPickDirAndConvert: () -> Unit,
    activeTaskName: String?,
    activeTaskProgress: Float,
    activeTaskText: String?,
    onCancelAllTasks: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(shape = SectionCardShape, colors = CardDefaults.cardColors(containerColor = cardColor)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(icon = Icons.Default.Folder, title = "转换输出目录")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (fixedDirName != null) "📁 $fixedDirName" else "未设置固定目录（将沿用上次目录或让你选择）",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (fixedDirName != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onPickFixedDir) { Text(if (fixedDirName != null) "更换" else "设置") }
                    if (fixedDirName != null) {
                        TextButton(onClick = onClearFixedDir) { Text("清除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }

        Card(shape = SectionCardShape, colors = CardDefaults.cardColors(containerColor = cardColor)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TabRow(selectedTabIndex = convertMode, containerColor = Color.Transparent) {
                    Tab(selected = convertMode == 0, onClick = { onConvertModeChange(0) }, text = { Text("MP4→MP3", style = MaterialTheme.typography.labelLarge) })
                    Tab(selected = convertMode == 1, onClick = { onConvertModeChange(1) }, text = { Text("EPUB→TXT", style = MaterialTheme.typography.labelLarge) })
                    Tab(selected = convertMode == 2, onClick = { onConvertModeChange(2) }, text = { Text("WebP→JPG", style = MaterialTheme.typography.labelLarge) })
                }

                val (label, icon) = when (convertMode) {
                    0 -> "批量导入 MP4 视频" to Icons.Default.Movie
                    1 -> "批量导入 EPUB 文件" to Icons.Default.MenuBook
                    else -> "批量导入图片/WebP" to Icons.Default.Image
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onImport) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(label)
                    }
                    if (currentUris.isNotEmpty()) {
                        OutlinedButton(onClick = onClearFiles) { Text("清空 (${currentUris.size})") }
                    }
                }
                if (currentUris.isNotEmpty()) {
                    Text(fileSizeText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    currentUris.take(12).forEach { uri ->
                        Row(
                            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(getFileName(androidx.compose.ui.platform.LocalContext.current, uri), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            IconButton(onClick = { onRemoveFile(uri) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "移除文件", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    if (currentUris.size > 12) {
                        Text("… 其余 ${currentUris.size - 12} 个文件已一并加入", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // 内嵌进度卡：转换时就在按钮上方显示
        if (activeTaskName != null) {
            Card(
                shape = SectionCardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = cardColor.alpha))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("任务处理中（可切到其他页）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("${(activeTaskProgress * 100).toInt().coerceIn(0, 100)}%", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    LinearProgressIndicator(
                        progress = { activeTaskProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Text(activeTaskText ?: activeTaskName, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    OutlinedButton(onClick = onCancelAllTasks, modifier = Modifier.align(Alignment.End)) {
                        Text("取消任务", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        Button(
            onClick = onStartConvert,
            enabled = currentUris.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            Text(
                when {
                    currentUris.isEmpty() -> "请先选择要转换的文件"
                    fixedDirName != null -> "开始转换 ${currentUris.size} 个文件到固定目录"
                    hasSavedDir -> "开始转换 ${currentUris.size} 个文件到上次目录"
                    else -> "选择输出目录并转换 ${currentUris.size} 个文件"
                }
            )
        }
        if (currentUris.isNotEmpty()) {
            OutlinedButton(onClick = onPickDirAndConvert, modifier = Modifier.fillMaxWidth()) {
                Text("本次换目录并转换")
            }
        }
    }
}

// ===================== 历史 Tab =====================

@Composable
fun HistoryTabContent(
    cardAlpha: Float,
    historyList: List<ConversionHistory>,
    selectedFilterTag: String,
    onFilterChange: (String) -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    selectedIds: Set<Int>,
    onSelectToggle: (Int) -> Unit,
    onSelectAllIn: (List<Int>, Boolean) -> Unit,
    onDeleteSelected: () -> Unit,
    onDeleteSingle: (Int) -> Unit
) {
    val filtered = remember(historyList, selectedFilterTag, searchQuery) {
        val byTag = when (selectedFilterTag) {
            "EPUB" -> historyList.filter { it.conversionType.contains("EPUB", ignoreCase = true) }
            "MP4" -> historyList.filter { it.conversionType.contains("MP4", ignoreCase = true) }
            "WebP" -> historyList.filter { it.conversionType.contains("WebP", ignoreCase = true) }
            "网络" -> historyList.filter { it.conversionType.contains("下载", ignoreCase = true) }
            "B站" -> historyList.filter { it.fileName.contains("bilibili", ignoreCase = true) || it.conversionType.contains("B站", ignoreCase = true) }
            "YouTube" -> historyList.filter { it.fileName.contains("youtube", ignoreCase = true) || it.conversionType.contains("YouTube", ignoreCase = true) }
            "X" -> historyList.filter { it.fileName.contains("x_video", ignoreCase = true) || it.conversionType.contains("X", ignoreCase = true) }
            else -> historyList
        }
        if (searchQuery.isBlank()) byTag else byTag.filter { it.fileName.contains(searchQuery, ignoreCase = true) }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            placeholder = { Text("搜索文件名...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) { Icon(Icons.Default.Clear, contentDescription = "清除") }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp)
        )
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("全部", "EPUB", "MP4", "WebP", "网络", "B站", "YouTube", "X").forEach { tag ->
                FilterChip(selected = selectedFilterTag == tag, onClick = { onFilterChange(tag) }, label = { Text(tag) })
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("共 ${filtered.size} 条记录", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row {
                if (filtered.isNotEmpty()) {
                    val allSelected = filtered.all { selectedIds.contains(it.id) }
                    TextButton(onClick = { onSelectAllIn(filtered.map { it.id }, !allSelected) }) {
                        Text(if (allSelected) "取消全选" else "全选")
                    }
                }
                if (selectedIds.isNotEmpty()) {
                    TextButton(onClick = onDeleteSelected) { Text("删除 (${selectedIds.size})", color = MaterialTheme.colorScheme.error) }
                }
            }
        }

        if (filtered.isEmpty()) {
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = cardAlpha), shape = SectionCardShape, modifier = Modifier.fillMaxWidth()) {
                Text("暂无相关记录", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                var lastKey: String? = null
                filtered.forEach { h ->
                    val dk = dateGroupKey(h.timestamp)
                    if (dk != lastKey) {
                        lastKey = dk
                        item(key = "date_$dk") { DateHeaderRow(h.timestamp) }
                    }
                    item(key = "history_${h.id}") {
                        HistoryItemRow(
                            history = h,
                            isSelected = selectedIds.contains(h.id),
                            cardAlpha = cardAlpha,
                            onSelectToggle = { onSelectToggle(h.id) },
                            onDeleteSingle = { onDeleteSingle(h.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DateHeaderRow(timestamp: Long) {
    val label = remember(timestamp) {
        val zone = java.util.TimeZone.getDefault()
        val cal = java.util.Calendar.getInstance(zone).apply {
            timeInMillis = timestamp
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        val today = java.util.Calendar.getInstance(zone).apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        val dayMillis = 24L * 60 * 60 * 1000
        when {
            cal.timeInMillis == today.timeInMillis -> "今天"
            cal.timeInMillis == today.timeInMillis - dayMillis -> "昨天"
            else -> "${cal.get(java.util.Calendar.YEAR)}年${cal.get(java.util.Calendar.MONTH) + 1}月${cal.get(java.util.Calendar.DAY_OF_MONTH)}日"
        }
    }
    Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}

// ===================== 设置页 =====================

@Composable
fun SettingsPageContent(
    cardColor: Color,
    themeMode: com.example.ui.theme.ThemeMode,
    onToggleTheme: () -> Unit,
    videoQuality: Int,
    onQualityChange: (Int) -> Unit,
    biliSessdataBlank: Boolean,
    downloadProxy: String,
    onSaveProxy: (String) -> Unit,
    onOpenFullSettings: () -> Unit,
    onOpenLogs: () -> Unit
) {
    var proxyText by remember(downloadProxy) { mutableStateOf(downloadProxy) }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(shape = SectionCardShape, colors = CardDefaults.cardColors(containerColor = cardColor)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(icon = Icons.Default.Settings, title = "外观与日志")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onToggleTheme) { Text("主题：${themeMode.displayName}") }
                    OutlinedButton(onClick = onOpenLogs) {
                        Icon(Icons.Default.Article, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("日志")
                    }
                }
                OutlinedButton(onClick = onOpenFullSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("外观背景 / 图标 / SESSDATA / 解析源等完整设置")
                }
            }
        }

        Card(shape = SectionCardShape, colors = CardDefaults.cardColors(containerColor = cardColor)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(icon = Icons.Default.CloudDownload, title = "下载偏好")
                Text("B站视频画质（纯音频默认选最高码率音轨）", style = MaterialTheme.typography.bodySmall)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(16 to "360P", 32 to "480P", 64 to "720P", 80 to "1080P").forEach { (qn, label) ->
                        FilterChip(selected = videoQuality == qn, onClick = { onQualityChange(qn) }, label = { Text(label) })
                    }
                }
                if (biliSessdataBlank) {
                    Text("未配置 SESSDATA，720P 及以上会自动回退未登录画质", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = proxyText,
                    onValueChange = { proxyText = it },
                    label = { Text("下载代理（留空直连）") },
                    placeholder = { Text("如 192.168.1.5:7890") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { onSaveProxy(proxyText.trim()) }) { Text("保存代理") }
                }
            }
        }
    }
}
