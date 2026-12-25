package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.LocalContext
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

// ===================== 共用小组件 =====================

@Composable
private fun SoftCard(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = color,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(content = content)
    }
}

@Composable
private fun SectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        trailing?.invoke()
    }
}

@Composable
private fun EmptyHint(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier.size(52.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

// ===================== 下载 Tab =====================

@Composable
fun DownloadTabContent(
    cardColor: Color,
    queryText: String,
    onQueryChange: (String) -> Unit,
    onPaste: () -> Unit,
    onSearchSong: () -> Unit,
    isSongSearching: Boolean,
    isLinkInput: Boolean,
    songToast: String,
    songResults: List<NetworkDownloader.SongResult>,
    selectedSongIds: Set<String>,
    onToggleSongSelect: (String) -> Unit,
    onSelectAllSongs: (Boolean) -> Unit,
    onDownloadOneSong: (NetworkDownloader.SongResult) -> Unit,
    onDownloadSelectedSongs: () -> Unit,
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
    folderName: String?,
    onPickFolder: () -> Unit,
    clipboardSuggestion: String?,
    onAcceptClipboard: () -> Unit,
    onDismissClipboard: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 保存目录胶囊（点击可换）
        item(key = "folder_chip") {
            Surface(
                onClick = onPickFolder,
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (folderName != null) "保存到 $folderName" else "选择保存文件夹",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (folderName != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }

        if (clipboardSuggestion != null) {
            item(key = "clipboard_tip") {
                SoftCard(color = MaterialTheme.colorScheme.primaryContainer) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("剪贴板有可用链接", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = onAcceptClipboard) { Text("填入") }
                        IconButton(onClick = onDismissClipboard, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.Clear, contentDescription = "忽略", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // 统一输入卡：自动识别「链接」还是「搜歌」
        item(key = "input_card") {
            SoftCard(color = cardColor) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = queryText,
                        onValueChange = onQueryChange,
                        placeholder = {
                            Text(
                                "搜歌名 / 歌手，或粘贴视频链接",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        leadingIcon = {
                            Icon(
                                if (isLinkInput) Icons.Default.Link else Icons.Default.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            Row {
                                if (queryText.isNotEmpty()) {
                                    IconButton(onClick = { onQueryChange("") }) {
                                        Icon(Icons.Default.Clear, contentDescription = "清空", modifier = Modifier.size(20.dp))
                                    }
                                }
                                IconButton(onClick = onPaste) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = "粘贴", modifier = Modifier.size(20.dp))
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { if (!isLinkInput) onSearchSong() })
                    )

                    if (isLinkInput) {
                        // 链接解析选项
                        if (isFetchingVideoTitle) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Text("正在解析标题与分P...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        } else if (fetchedVideoTitle != null) {
                            OutlinedTextField(
                                value = customVideoTitle,
                                onValueChange = onCustomTitleChange,
                                label = { Text("文件名标题") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                leadingIcon = { Icon(Icons.Default.Title, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                trailingIcon = {
                                    IconButton(onClick = { onCustomTitleChange(fetchedVideoTitle) }) {
                                        Icon(Icons.Default.Refresh, contentDescription = "重置标题", modifier = Modifier.size(18.dp))
                                    }
                                }
                            )
                        }
                        if (biliPages.size > 1) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("分P", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                biliPages.take(30).forEach { page ->
                                    FilterChip(
                                        selected = selectedPage?.cid == page.cid,
                                        onClick = { onSelectPage(page) },
                                        label = { Text("P${page.page}") }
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
                                enabled = queryText.isNotBlank(),
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("视频 MP4", maxLines = 1)
                            }
                            Button(
                                onClick = { onDownloadLink(true) },
                                enabled = queryText.isNotBlank(),
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("音频 MP3", maxLines = 1)
                            }
                        }
                    } else {
                        // 搜歌模式：全宽大按钮 + 独立提示行，避免文案在窄列里断词
                        Button(
                            onClick = onSearchSong,
                            enabled = queryText.isNotBlank() && !isSongSearching,
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (isSongSearching) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                Spacer(Modifier.width(8.dp))
                                Text("搜索中...")
                            } else {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("搜索歌曲")
                            }
                        }
                        Text(
                            text = if (songToast.isNotEmpty()) songToast else "B站优先 · 点结果右侧 MP3 即可直接下载",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 下载队列（仅在有任务时显示，紧贴输入区）
        if (tasks.isNotEmpty()) {
            item(key = "queue_header") {
                val runningCount = tasks.count { it.status == DownloadStatus.RUNNING }
                SectionTitle(
                    title = if (runningCount > 0) "正在下载 ($runningCount/${tasks.size})" else "下载队列 (${tasks.size})",
                    modifier = Modifier.padding(top = 4.dp),
                    trailing = {
                        if (tasks.any { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.WAITING }) {
                            TextButton(onClick = onCancelAll, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("取消全部", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                            }
                        } else {
                            TextButton(onClick = onClearFinished, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("清空", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                )
            }
            items(tasks, key = { it.id }) { task ->
                DownloadTaskRow(task, cardColor, onRetryTask, onRemoveTask)
            }
        }

        // 搜歌结果
        if (!isLinkInput && songResults.isNotEmpty()) {
            item(key = "results_header") {
                val allSelected = songResults.all { selectedSongIds.contains(it.videoId) }
                SectionTitle(
                    title = "搜索结果 (${songResults.size})",
                    modifier = Modifier.padding(top = 4.dp),
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onSelectAllSongs(!allSelected) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text(if (allSelected) "取消全选" else "全选", style = MaterialTheme.typography.labelMedium)
                            }
                            if (selectedSongIds.isNotEmpty()) {
                                Button(
                                    onClick = onDownloadSelectedSongs,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("下载选中 (${selectedSongIds.size})", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                )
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

        // 无任务无结果时的引导
        if (tasks.isEmpty() && (isLinkInput || songResults.isEmpty())) {
            item(key = "empty_hint") {
                EmptyHint(
                    icon = Icons.Default.CloudDownload,
                    title = "还没有下载任务",
                    subtitle = "在上方输入歌名或歌手搜索，或粘贴 B站 / YouTube / X 链接\n点一下 MP3 就能直接开始"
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
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { onToggle() },
        shape = RoundedCornerShape(16.dp),
        color = if (checked) MaterialTheme.colorScheme.primaryContainer else cardColor,
        border = BorderStroke(1.dp, if (checked) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() }, modifier = Modifier.size(36.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(song.title, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    "${if (song.source == "bilibili") "B站" else "YouTube"} · ${song.channel} · ${song.duration}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(
                onClick = onDownload,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("MP3", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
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
    val context = LocalContext.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = when (task.status) {
            DownloadStatus.FAILED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
            else -> cardColor
        },
        border = BorderStroke(1.dp, if (task.status == DownloadStatus.RUNNING) accent.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(34.dp).background(accent.copy(alpha = 0.12f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = when (task.status) {
                            DownloadStatus.WAITING -> Icons.Default.Schedule
                            DownloadStatus.RUNNING -> if (isTranscoding) Icons.Default.SwapHoriz else Icons.Default.Downloading
                            DownloadStatus.DONE -> Icons.Default.CheckCircle
                            DownloadStatus.FAILED -> Icons.Default.ErrorOutline
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(19.dp)
                    )
                }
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
                        openFile(context, task.outputUri, if (task.isAudio) "下载音频(MP3)" else "下载视频(MP4)")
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
                        Icon(Icons.Default.DeleteOutline, contentDescription = "移除", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (task.status == DownloadStatus.RUNNING || task.status == DownloadStatus.DONE) {
                LinearProgressIndicator(
                    progress = { if (task.status == DownloadStatus.DONE) 1f else task.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                    color = accent,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
}

// ===================== 转换 Tab =====================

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
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 输出目录
        SoftCard(color = cardColor) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(34.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("输出目录", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = fixedDirName ?: "未设置固定目录",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (fixedDirName != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onPickFixedDir, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(if (fixedDirName != null) "更换" else "设置")
                }
                if (fixedDirName != null) {
                    TextButton(onClick = onClearFixedDir, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("清除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        // 分段胶囊
        Row(
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f), RoundedCornerShape(16.dp)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("MP4→MP3", "EPUB→TXT", "WebP→JPG").forEachIndexed { idx, label ->
                val selected = convertMode == idx
                Surface(
                    onClick = { onConvertModeChange(idx) },
                    modifier = Modifier.weight(1f).height(38.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                    shadowElevation = if (selected) 1.dp else 0.dp
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 导入区（整块可点）
        val (importTitle, importHint, importIcon) = when (convertMode) {
            0 -> Triple("导入 MP4 视频", "支持一次多选 · 转成真 MP3", Icons.Default.Movie)
            1 -> Triple("导入 EPUB 电子书", "支持一次多选 · 转成 TXT", Icons.Default.MenuBook)
            else -> Triple("导入 WebP / 图片", "支持一次多选 · 转成 JPG", Icons.Default.Image)
        }
        Surface(
            onClick = onImport,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier.size(46.dp).background(MaterialTheme.colorScheme.surface, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(importIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.height(2.dp))
                Text(importTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (currentUris.isEmpty()) importHint else "已选 ${currentUris.size} 个文件 · $fileSizeText · 点击重新选择",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 已选文件列表
        if (currentUris.isNotEmpty()) {
            SoftCard(color = cardColor) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("待转换文件 (${currentUris.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClearFiles, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("清空", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    currentUris.take(10).forEach { uri ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.InsertDriveFile, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(getFileName(context, uri), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            IconButton(onClick = { onRemoveFile(uri) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "移除", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                    if (currentUris.size > 10) {
                        Text("… 其余 ${currentUris.size - 10} 个文件已一并加入", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
                    }
                }
            }
        }

        // 进度卡
        if (activeTaskName != null) {
            SoftCard(color = cardColor) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("正在处理", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("${(activeTaskProgress * 100).toInt().coerceIn(0, 100)}%", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    LinearProgressIndicator(
                        progress = { activeTaskProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = MaterialTheme.colorScheme.tertiary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                    Text(activeTaskText ?: activeTaskName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = onCancelAllTasks, modifier = Modifier.align(Alignment.End), contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("取消任务", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        Button(
            onClick = onStartConvert,
            enabled = currentUris.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text(
                when {
                    currentUris.isEmpty() -> "请先导入要转换的文件"
                    fixedDirName != null -> "开始转换 ${currentUris.size} 个文件到固定目录"
                    hasSavedDir -> "开始转换 ${currentUris.size} 个文件到上次目录"
                    else -> "选择输出目录并转换 ${currentUris.size} 个文件"
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (currentUris.isNotEmpty()) {
            TextButton(onClick = onPickDirAndConvert, modifier = Modifier.fillMaxWidth()) {
                Text("本次换目录并转换", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            placeholder = { Text("搜索文件名...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) { Icon(Icons.Default.Clear, contentDescription = "清除") }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp)
        )
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("全部", "EPUB", "MP4", "WebP", "网络", "B站", "YouTube", "X").forEach { tag ->
                FilterChip(selected = selectedFilterTag == tag, onClick = { onFilterChange(tag) }, label = { Text(tag) })
            }
        }
        if (filtered.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("共 ${filtered.size} 条记录", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row {
                    val allSelected = filtered.all { selectedIds.contains(it.id) }
                    TextButton(onClick = { onSelectAllIn(filtered.map { it.id }, !allSelected) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text(if (allSelected) "取消全选" else "全选", style = MaterialTheme.typography.labelMedium)
                    }
                    if (selectedIds.isNotEmpty()) {
                        TextButton(onClick = onDeleteSelected, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("删除 (${selectedIds.size})", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            EmptyHint(
                icon = Icons.Default.History,
                title = "还没有记录",
                subtitle = if (searchQuery.isNotBlank() || selectedFilterTag != "全部") "换个关键词或筛选条件试试" else "下载和转换过的文件会出现在这里"
            )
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
    onThemeModeChange: (com.example.ui.theme.ThemeMode) -> Unit,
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
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SoftCard(color = cardColor) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle(title = "外观")
                Row(
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f), RoundedCornerShape(14.dp)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        com.example.ui.theme.ThemeMode.SYSTEM to "跟随系统",
                        com.example.ui.theme.ThemeMode.LIGHT to "浅色模式",
                        com.example.ui.theme.ThemeMode.DARK to "深色模式"
                    ).forEach { (mode, label) ->
                        val selected = themeMode == mode
                        Surface(
                            onClick = { onThemeModeChange(mode) },
                            modifier = Modifier.weight(1f).height(36.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                            shadowElevation = if (selected) 1.dp else 0.dp
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Surface(
                    onClick = onOpenFullSettings,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("个性化与高级设置", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("背景、图标、SESSDATA 与解析源", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                }
                OutlinedButton(onClick = onOpenLogs, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Default.Article, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("查看运行日志")
                }
            }
        }

        SoftCard(color = cardColor) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionTitle(title = "下载偏好")
                Text("B站视频画质（纯音频默认选最高码率音轨）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f), RoundedCornerShape(14.dp)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(16 to "360P", 32 to "480P", 64 to "720P", 80 to "1080P").forEach { (qn, label) ->
                        val selected = videoQuality == qn
                        Surface(
                            onClick = { onQualityChange(qn) },
                            modifier = Modifier.weight(1f).height(36.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                            shadowElevation = if (selected) 1.dp else 0.dp
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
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
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { onSaveProxy(proxyText.trim()) }) { Text("保存代理") }
                }
            }
        }
    }
}
