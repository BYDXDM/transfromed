package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.transfer.DownloadService
import com.example.transfer.DownloadStatus
import com.example.transfer.TransferHub
import com.example.transfer.getBatchFileSizeText
import com.example.transfer.suggestFileName
import com.example.ui.*
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.ThemeMode
import com.example.viewmodel.BackgroundType
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TransferHub.init(applicationContext)
        handleSendIntent(intent)
        enableEdgeToEdge()
        setContent {
            val viewModel: MainViewModel = viewModel()
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = themeMode) {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    ConverterApp(modifier = Modifier.padding(innerPadding), viewModel = viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSendIntent(intent)
    }

    private fun handleSendIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) TransferHub.postSharedLink(text)
        }
    }
}

private data class PendingDownload(
    val url: String,
    val isAudio: Boolean,
    val cid: Long?,
    val fileName: String
)

private val IMAGE_SOURCE_EXTS = setOf(".webp", ".png", ".jpg", ".jpeg", ".gif", ".bmp", ".tiff", ".tif")

internal fun formatFolderDisplay(treeDocumentId: String?, fallbackName: String?): String {
    val fallback = fallbackName?.takeIf { it.isNotBlank() } ?: "已选择文件夹"
    if (treeDocumentId.isNullOrBlank()) return fallback
    val colon = treeDocumentId.indexOf(':')
    if (colon < 0) return fallback
    val volume = treeDocumentId.substring(0, colon)
    if (volume != "primary") return fallback
    val parts = treeDocumentId.substring(colon + 1).split('/').filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "内部存储根目录"
        parts.size >= 2 -> parts.takeLast(2).joinToString("/")
        else -> "内部存储/${parts.first()}"
    }
}

private fun fileNameTitle(
    customTitle: String,
    fetchedTitle: String?,
    selectedPage: NetworkDownloader.BiliPage?,
    pages: List<NetworkDownloader.BiliPage>
): String? {
    val base = customTitle.ifBlank { fetchedTitle } ?: return null
    return if (selectedPage != null && pages.size > 1) "$base P${selectedPage.page}" else base
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConverterApp(modifier: Modifier = Modifier, viewModel: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // 底部三 Tab：0 下载，1 转换，2 历史；设置走右上角独立页面
    var selectedTab by remember { mutableIntStateOf(0) }
    var showSettingsPage by remember { mutableStateOf(false) }

    // 批量转换文件列表
    var epubUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var mp4Uris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var webpUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var convertMode by remember { mutableIntStateOf(0) } // 0 MP4, 1 EPUB, 2 WebP

    // 统一输入框：自动识别「链接」还是「搜歌」
    var queryText by remember { mutableStateOf("") }
    // 链接解析状态
    var videoUrl by remember { mutableStateOf("") }
    var fetchedVideoTitle by remember { mutableStateOf<String?>(null) }
    var isFetchingVideoTitle by remember { mutableStateOf(false) }
    var customVideoTitle by remember { mutableStateOf("") }
    var titleFetchedForUrl by remember { mutableStateOf("") }
    var biliPages by remember { mutableStateOf<List<NetworkDownloader.BiliPage>>(emptyList()) }
    var selectedPage by remember { mutableStateOf<NetworkDownloader.BiliPage?>(null) }

    var clipboardSuggestion by remember { mutableStateOf<String?>(null) }
    var notifPermissionAsked by remember { mutableStateOf(false) }

    // 文件夹未选定时可挂起多个下载（支持多选歌单一次性选完目录后批量入队）
    var pendingDownloads by remember { mutableStateOf<List<PendingDownload>>(emptyList()) }

    // 搜歌状态（结果直接内嵌在下载 Tab，不再弹窗）
    var songResults by remember { mutableStateOf<List<NetworkDownloader.SongResult>>(emptyList()) }
    var isSongSearching by remember { mutableStateOf(false) }
    var songToast by remember { mutableStateOf("") }
    var selectedSongIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    BackHandler(enabled = showSettingsPage) { showSettingsPage = false }
    BackHandler(enabled = !showSettingsPage && selectedTab == 0 && songResults.isNotEmpty()) {
        songResults = emptyList()
        songToast = ""
        selectedSongIds = emptySet()
    }

    fun looksLikeLink(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty()) return false
        val lower = t.lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://") ||
            lower.contains("bilibili.com") || lower.contains("b23.tv") ||
            lower.contains("youtube.com") || lower.contains("youtu.be") ||
            lower.contains("twitter.com") || lower.contains("x.com") ||
            Regex("BV[a-zA-Z0-9]{10}").containsMatchIn(t)
    }
    val isLinkInput = looksLikeLink(queryText)

    fun setQuery(raw: String) {
        queryText = raw
        videoUrl = if (looksLikeLink(raw)) NetworkDownloader.sanitizeUrlInput(raw) else ""
    }

    LaunchedEffect(videoUrl) {
        if (videoUrl.isBlank()) {
            fetchedVideoTitle = null
            customVideoTitle = ""
            isFetchingVideoTitle = false
            biliPages = emptyList()
            selectedPage = null
            return@LaunchedEffect
        }
        delay(700)
        if (videoUrl.isBlank()) return@LaunchedEffect
        if (videoUrl != titleFetchedForUrl || fetchedVideoTitle == null) {
            isFetchingVideoTitle = true
            val title = NetworkDownloader.fetchVideoTitle(context, videoUrl)
            if (title != null) {
                fetchedVideoTitle = title
                customVideoTitle = title
                titleFetchedForUrl = videoUrl
            }
            isFetchingVideoTitle = false
        }
        val isBili = videoUrl.contains("bilibili.com") || videoUrl.contains("b23.tv") || videoUrl.contains("BV")
        if (isBili) {
            val pages = NetworkDownloader.fetchBilibiliPages(context, videoUrl)
            biliPages = pages
            selectedPage = pages.firstOrNull()
            if (pages.size > 1) {
                Toast.makeText(context, "检测到 ${pages.size} 个分P，当前选 P1", Toast.LENGTH_SHORT).show()
            }
        } else {
            biliPages = emptyList()
            selectedPage = null
        }
    }

    LifecycleResumeEffect(Unit) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
            if (!text.isNullOrBlank()) {
                val clean = NetworkDownloader.sanitizeUrlInput(text)
                if (clean.startsWith("http") && clean != videoUrl && clean != clipboardSuggestion) {
                    clipboardSuggestion = clean
                }
            }
        } catch (_: Exception) { }
        onPauseOrDispose { }
    }

    val sharedLink by TransferHub.sharedLink.collectAsStateWithLifecycle()
    LaunchedEffect(sharedLink) {
        sharedLink?.let { raw ->
            val clean = NetworkDownloader.sanitizeUrlInput(raw)
            if (clean.startsWith("http") && clean.isNotBlank()) {
                queryText = clean
                videoUrl = clean
                showSettingsPage = false
                selectedTab = 0
                Toast.makeText(context, "已从分享导入链接", Toast.LENGTH_SHORT).show()
            }
            TransferHub.consumeSharedLink()
        }
    }

    val bgSettings by viewModel.bgSettings.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val parseEndpoints by viewModel.parseEndpoints.collectAsStateWithLifecycle()
    val videoQuality by viewModel.videoQuality.collectAsStateWithLifecycle()
    val biliSessdata by viewModel.biliSessdata.collectAsStateWithLifecycle()
    val downloadProxy by viewModel.downloadProxy.collectAsStateWithLifecycle()
    val historyList by viewModel.historyState.collectAsStateWithLifecycle()

    var selectedHistoryIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showBgSettingsSheet by remember { mutableStateOf(false) }
    var showLogDialog by remember { mutableStateOf(false) }
    var selectedFilterTag by remember { mutableStateOf("全部") }
    var searchQuery by remember { mutableStateOf("") }

    val downloadTasks by TransferHub.tasks.collectAsStateWithLifecycle()
    val activeTask by TransferHub.activeTask.collectAsStateWithLifecycle()
    val isConverting = activeTask != null

    LaunchedEffect(parseEndpoints) { NetworkDownloader.updateParseEndpoints(parseEndpoints) }
    LaunchedEffect(videoQuality, biliSessdata) { NetworkDownloader.updateVideoPreferences(videoQuality, biliSessdata) }
    LaunchedEffect(downloadProxy) { NetworkDownloader.updateProxy(downloadProxy) }
    LaunchedEffect(Unit) { viewModel.syncRetention(context) }
    LaunchedEffect(Unit) {
        // 冷启动恢复的持久化队列默认停在 WAITING，需主动拉起前台服务继续执行
        if (TransferHub.hasPendingWork()) DownloadService.start(context)
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notifPermissionAsked = true
        if (!granted) {
            Toast.makeText(context, "未授予通知权限：后台下载仍会进行，但看不到完成通知", Toast.LENGTH_LONG).show()
        }
    }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !notifPermissionAsked) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun takePersistable(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) { }
    }

    fun folderUsable(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return try {
            val doc = DocumentFile.fromTreeUri(context, Uri.parse(uriString))
            doc != null && doc.canWrite()
        } catch (_: Exception) { false }
    }

    fun usableSavedDir(type: String): Uri? {
        val last = viewModel.getOutputDir(type)
        if (folderUsable(last)) return Uri.parse(last)
        if (last != null) viewModel.clearOutputDir(type)
        return null
    }

    fun preferredConvertDir(type: String): Uri? =
        usableSavedDir("fixed_convert") ?: usableSavedDir(type)

    // ===== 批量转换 =====
    fun startConvertJob(type: String, label: String, uris: List<Uri>, treeUri: String): Boolean {
        return if (TransferHub.enqueueConversion(type, label, uris, treeUri)) {
            viewModel.saveOutputDir(type, treeUri)
            DownloadService.start(context)
            ensureNotificationPermission()
            Toast.makeText(context, "已加入转换队列，可在当前页查看进度", Toast.LENGTH_SHORT).show()
            true
        } else false
    }

    fun currentConvertBundle(): Triple<String, List<Uri>, String> = when (convertMode) {
        0 -> Triple("mp4", mp4Uris, "MP4转MP3")
        1 -> Triple("epub", epubUris, "EPUB转TXT")
        else -> Triple("webp", webpUris, "WebP转JPG")
    }

    fun clearCurrentConvertUris() {
        when (convertMode) {
            0 -> mp4Uris = emptyList()
            1 -> epubUris = emptyList()
            else -> webpUris = emptyList()
        }
    }

    val mp4Saver = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let {
            takePersistable(it)
            if (mp4Uris.isNotEmpty() && startConvertJob("mp4", "MP4转MP3", mp4Uris, it.toString())) mp4Uris = emptyList()
        }
    }
    val epubSaver = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let {
            takePersistable(it)
            if (epubUris.isNotEmpty() && startConvertJob("epub", "EPUB转TXT", epubUris, it.toString())) epubUris = emptyList()
        }
    }
    val webpSaver = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let {
            takePersistable(it)
            if (webpUris.isNotEmpty() && startConvertJob("webp", "WebP转JPG", webpUris, it.toString())) webpUris = emptyList()
        }
    }

    fun startConvertWithMemory() {
        val (type, uris, label) = currentConvertBundle()
        if (uris.isEmpty()) return
        val dir = preferredConvertDir(type)
        if (dir == null) {
            when (type) {
                "mp4" -> mp4Saver.launch(null)
                "epub" -> epubSaver.launch(null)
                else -> webpSaver.launch(null)
            }
        } else if (startConvertJob(type, label, uris, dir.toString())) {
            clearCurrentConvertUris()
        }
    }

    val epubPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) epubUris = uris
    }
    val mp4Picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) mp4Uris = uris
    }
    val webpPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val images = uris.filter { uri ->
                val name = com.example.transfer.getFileName(context, uri).lowercase()
                IMAGE_SOURCE_EXTS.any { name.endsWith(it) }
            }
            if (images.isEmpty()) {
                Toast.makeText(context, "未选择图片文件（支持 webp/png/jpg/gif/bmp/tiff）", Toast.LENGTH_LONG).show()
            }
            webpUris = images
        }
    }

    // ===== 下载目录与固定转换目录选择器 =====
    var queueFolderUri by remember { mutableStateOf<Uri?>(null) }
    var queueFolderName by remember { mutableStateOf("") }
    var fixedConvertDirUri by remember { mutableStateOf<String?>(null) }
    var fixedConvertDirName by remember { mutableStateOf("") }

    fun enqueueDirect(p: PendingDownload, folderStr: String): Boolean {
        val ok = TransferHub.enqueueDownload(p.url, p.isAudio, p.fileName, folderStr, p.cid)
        if (ok) {
            DownloadService.start(context)
            ensureNotificationPermission()
        }
        return ok
    }

    fun folderDisplayName(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        val fallback = runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()
        return formatFolderDisplay(docId, fallback)
    }

    val queueFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let {
            takePersistable(it)
            queueFolderUri = it
            queueFolderName = folderDisplayName(it)
            viewModel.saveOutputDir("dlqueue", it.toString())
            if (pendingDownloads.isNotEmpty()) {
                var added = 0
                pendingDownloads.forEach { p -> if (enqueueDirect(p, it.toString())) added++ }
                pendingDownloads = emptyList()
                Toast.makeText(context, if (added > 0) "✅ 已加入队列 $added 项" else "所选任务均已在队列中", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val fixedConvertDirPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let {
            takePersistable(it)
            viewModel.saveOutputDir("fixed_convert", it.toString())
            fixedConvertDirUri = it.toString()
            fixedConvertDirName = folderDisplayName(it)
        }
    }

    LaunchedEffect(Unit) {
        val savedDir = viewModel.getOutputDir("dlqueue")
        if (savedDir != null) {
            if (folderUsable(savedDir)) {
                val uri = Uri.parse(savedDir)
                queueFolderUri = uri
                queueFolderName = folderDisplayName(uri)
            } else viewModel.clearOutputDir("dlqueue")
        }
        val savedFixed = viewModel.getOutputDir("fixed_convert")
        if (savedFixed != null) {
            if (folderUsable(savedFixed)) {
                fixedConvertDirUri = savedFixed
                fixedConvertDirName = folderDisplayName(Uri.parse(savedFixed))
            } else viewModel.clearOutputDir("fixed_convert")
        }
    }

    fun requestDownload(p: PendingDownload) {
        var folder = queueFolderUri
        if (folder != null && !folderUsable(folder.toString())) {
            viewModel.clearOutputDir("dlqueue")
            queueFolderUri = null
            queueFolderName = ""
            folder = null
        }
        if (folder != null) {
            if (enqueueDirect(p, folder.toString())) {
                Toast.makeText(context, "✅ 已加入队列: ${p.fileName}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "该链接已在队列中", Toast.LENGTH_SHORT).show()
            }
        } else {
            pendingDownloads = listOf(p)
            queueFolderPicker.launch(null)
            Toast.makeText(context, "首次下载请先选保存文件夹，选完自动开始", Toast.LENGTH_LONG).show()
        }
    }

    fun songToPending(r: NetworkDownloader.SongResult): PendingDownload {
        val url = if (r.source == "bilibili") "https://www.bilibili.com/video/${r.videoId}" else "https://www.youtube.com/watch?v=${r.videoId}"
        return PendingDownload(url, true, null, suggestFileName(url, "mp3", r.title))
    }

    fun startDownload(isAudio: Boolean) {
        val ext = if (isAudio) "mp3" else "mp4"
        val targetName = suggestFileName(videoUrl, ext, fileNameTitle(customVideoTitle, fetchedVideoTitle, selectedPage, biliPages))
        requestDownload(PendingDownload(videoUrl, isAudio, selectedPage?.cid, targetName))
    }

    fun doSongSearch() {
        if (isLinkInput) {
            Toast.makeText(context, "这是视频链接，点下方 MP4 / MP3 下载", Toast.LENGTH_SHORT).show()
            return
        }
        if (queryText.isBlank()) {
            Toast.makeText(context, "请输入歌名或歌手", Toast.LENGTH_SHORT).show()
            return
        }
        if (isSongSearching) return
        coroutineScope.launch {
            isSongSearching = true
            try {
                var r = NetworkDownloader.searchBilibiliMusic(context, queryText.trim(), 8)
                var usedSource = "B站"
                if (r.isEmpty()) {
                    r = NetworkDownloader.searchYouTubeMusic(context, queryText.trim(), 5)
                    usedSource = "YouTube"
                }
                songResults = r
                selectedSongIds = emptySet()
                songToast = if (r.isNotEmpty()) "共 ${r.size} 个结果（来源: $usedSource），点「MP3」直接下" else "B站/YouTube 都未搜到歌曲，换关键词试试"
            } catch (e: Exception) {
                songToast = "搜索失败: ${e.message}"
            } finally {
                isSongSearching = false
            }
        }
    }

    val cardContainerColor = if (bgSettings.type == BackgroundType.DEFAULT) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = bgSettings.cardAlpha)
    }

    if (showLogDialog) LogViewerDialog(onDismissRequest = { showLogDialog = false })
    if (showBgSettingsSheet) AppearanceSettingsSheet(viewModel = viewModel, onDismiss = { showBgSettingsSheet = false })

    Box(modifier = modifier.fillMaxSize()) {
        when (bgSettings.type) {
            BackgroundType.CUSTOM_IMAGE -> {
                if (!bgSettings.customUriString.isNullOrEmpty()) {
                    AsyncImage(
                        model = bgSettings.customUriString,
                        contentDescription = "自定义背景图片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            BackgroundType.PRESET_ABSTRACT_GLOW -> SafeImage(R.drawable.img_bg_abstract_glow_1785330326995, "炫彩极光背景", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            BackgroundType.PRESET_WARM_PASTEL -> SafeImage(R.drawable.img_bg_warm_pastel_1785330342798, "温暖柔和背景", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            BackgroundType.DEFAULT_CUSTOM -> SafeImage(R.drawable.bg_default_custom, "默认自定义背景", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            BackgroundType.DEFAULT -> {
                Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            }
        }
        if (bgSettings.type != BackgroundType.DEFAULT) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = bgSettings.dimAlpha)))
        }

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Surface(color = Color.Transparent) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (showSettingsPage) {
                            IconButton(onClick = { showSettingsPage = false }) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "返回", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (showSettingsPage) "设置" else "Transformed",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = when {
                                    showSettingsPage -> "下载偏好与外观"
                                    selectedTab == 0 -> "搜歌、下载一站搞定"
                                    selectedTab == 1 -> "本地文件格式转换"
                                    else -> "下载与转换记录"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!showSettingsPage) {
                            IconButton(
                                onClick = { showSettingsPage = true },
                                modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = "设置", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            },
            bottomBar = {
                if (!showSettingsPage) {
                    Column {
                        val runningDl = downloadTasks.count { it.status == DownloadStatus.RUNNING }
                        if (selectedTab != 0 && runningDl > 0) {
                            val avg = (downloadTasks.filter { it.status == DownloadStatus.RUNNING }.map { it.progress }.average() * 100).toInt()
                            Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth().clickable { selectedTab = 0 }) {
                                Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Downloading, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("$runningDl 项下载/转码进行中 · 平均 $avg%（点击查看）", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                    LinearProgressIndicator(progress = { avg / 100f }, modifier = Modifier.width(64.dp))
                                }
                            }
                        } else if (selectedTab != 1 && isConverting && runningDl == 0) {
                            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth().clickable { selectedTab = 1 }) {
                                Text("格式转换处理中 · 点击查看进度", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp
                        ) {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = {
                                    val r = downloadTasks.count { it.status == DownloadStatus.RUNNING }
                                    BadgedBox(badge = { if (r > 0) Badge { Text("$r") } }) {
                                        Icon(Icons.Default.CloudDownload, contentDescription = null)
                                    }
                                },
                                label = { Text("下载") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
                                label = { Text("转换") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Default.History, contentDescription = null) },
                                label = { Text("历史") }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(modifier = Modifier.padding(innerPadding)) {
                if (showSettingsPage) {
                    SettingsPageContent(
                        cardColor = cardContainerColor,
                        themeMode = themeMode,
                        onThemeModeChange = { mode -> viewModel.updateThemeMode(mode) },
                        videoQuality = videoQuality,
                        onQualityChange = { qn ->
                            viewModel.setVideoQuality(qn)
                            if (qn >= 64 && biliSessdata.isBlank()) {
                                Toast.makeText(context, "720P 及以上需在完整设置中配置 SESSDATA", Toast.LENGTH_LONG).show()
                            }
                        },
                        biliSessdataBlank = biliSessdata.isBlank(),
                        downloadProxy = downloadProxy,
                        onSaveProxy = { spec ->
                            if (spec.isBlank() || NetworkDownloader.parseProxySpec(spec) != null) {
                                viewModel.setDownloadProxy(spec)
                                Toast.makeText(context, "代理已保存", Toast.LENGTH_SHORT).show()
                            } else Toast.makeText(context, "代理格式应为 host:port", Toast.LENGTH_LONG).show()
                        },
                        onOpenFullSettings = { showBgSettingsSheet = true },
                        onOpenLogs = { showLogDialog = true }
                    )
                } else when (selectedTab) {
                    0 -> DownloadTabContent(
                        cardColor = cardContainerColor,
                        queryText = queryText,
                        onQueryChange = { raw -> setQuery(raw) },
                        onPaste = {
                            try {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                if (text.isNotEmpty()) {
                                    setQuery(text)
                                    Toast.makeText(context, if (looksLikeLink(text)) "已识别链接" else "已填入", Toast.LENGTH_SHORT).show()
                                }
                            } catch (_: Exception) {
                                Toast.makeText(context, "无法读取剪贴板", Toast.LENGTH_SHORT).show()
                            }
                        },
                        isLinkInput = isLinkInput,
                        isSongSearching = isSongSearching,
                        songToast = songToast,
                        onSearchSong = { doSongSearch() },
                        songResults = songResults,
                        selectedSongIds = selectedSongIds,
                        onToggleSongSelect = { id ->
                            selectedSongIds = if (selectedSongIds.contains(id)) selectedSongIds - id else selectedSongIds + id
                        },
                        onSelectAllSongs = { select ->
                            selectedSongIds = if (select) songResults.map { it.videoId }.toSet() else emptySet()
                        },
                        onDownloadOneSong = { r -> requestDownload(songToPending(r)) },
                        onDownloadSelectedSongs = {
                            val chosen = songResults.filter { selectedSongIds.contains(it.videoId) }
                            if (chosen.isNotEmpty()) {
                                val pendings = chosen.map { songToPending(it) }
                                var folder = queueFolderUri
                                if (folder != null && !folderUsable(folder.toString())) folder = null
                                if (folder != null) {
                                    var added = 0
                                    pendings.forEach { if (enqueueDirect(it, folder.toString())) added++ }
                                    selectedSongIds = emptySet()
                                    Toast.makeText(context, if (added > 0) "✅ 已加入队列 $added 首（并发下载中）" else "所选歌曲均已在队列中", Toast.LENGTH_SHORT).show()
                                } else {
                                    pendingDownloads = pendings
                                    queueFolderPicker.launch(null)
                                    Toast.makeText(context, "首次批量下载请先选保存文件夹", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        isFetchingVideoTitle = isFetchingVideoTitle,
                        fetchedVideoTitle = fetchedVideoTitle,
                        customVideoTitle = customVideoTitle,
                        onCustomTitleChange = { customVideoTitle = it },
                        biliPages = biliPages,
                        selectedPage = selectedPage,
                        onSelectPage = { selectedPage = it },
                        videoQuality = videoQuality,
                        onQualityChange = { qn ->
                            viewModel.setVideoQuality(qn)
                            if (qn >= 64 && biliSessdata.isBlank()) {
                                Toast.makeText(context, "720P 及以上需配置 SESSDATA，否则按未登录画质", Toast.LENGTH_LONG).show()
                            }
                        },
                        onDownloadLink = { startDownload(it) },
                        tasks = downloadTasks,
                        onRetryTask = { id -> TransferHub.retryTask(id); DownloadService.start(context) },
                        onRemoveTask = { id -> TransferHub.removeTask(id) },
                        onClearFinished = { TransferHub.clearFinishedQueue() },
                        onCancelAll = {
                            DownloadService.cancelAll(context)
                            Toast.makeText(context, "已取消全部任务", Toast.LENGTH_SHORT).show()
                        },
                        clipboardSuggestion = clipboardSuggestion,
                        onAcceptClipboard = {
                            setQuery(clipboardSuggestion ?: "")
                            clipboardSuggestion = null
                        },
                        onDismissClipboard = { clipboardSuggestion = null },
                        folderName = if (queueFolderUri != null) queueFolderName else null,
                        onPickFolder = { queueFolderPicker.launch(null) }
                    )
                    1 -> ConvertTabContent(
                        cardColor = cardContainerColor,
                        convertMode = convertMode,
                        onConvertModeChange = { convertMode = it },
                        fixedDirName = fixedConvertDirUri?.let { fixedConvertDirName },
                        onPickFixedDir = { fixedConvertDirPicker.launch(null) },
                        onClearFixedDir = {
                            viewModel.clearOutputDir("fixed_convert")
                            fixedConvertDirUri = null
                            fixedConvertDirName = ""
                        },
                        currentUris = when (convertMode) {
                            0 -> mp4Uris; 1 -> epubUris; else -> webpUris
                        },
                        fileSizeText = getBatchFileSizeText(context, when (convertMode) {
                            0 -> mp4Uris; 1 -> epubUris; else -> webpUris
                        }),
                        onImport = {
                            when (convertMode) {
                                0 -> mp4Picker.launch(arrayOf("video/mp4"))
                                1 -> epubPicker.launch(arrayOf("application/epub+zip", "application/epub"))
                                else -> webpPicker.launch(arrayOf("image/*", "application/octet-stream"))
                            }
                        },
                        onClearFiles = { clearCurrentConvertUris() },
                        onRemoveFile = { uri ->
                            when (convertMode) {
                                0 -> mp4Uris = mp4Uris - uri
                                1 -> epubUris = epubUris - uri
                                else -> webpUris = webpUris - uri
                            }
                        },
                        hasSavedDir = viewModel.getOutputDir(when (convertMode) { 0 -> "mp4"; 1 -> "epub"; else -> "webp" }) != null,
                        onStartConvert = { startConvertWithMemory() },
                        onPickDirAndConvert = {
                            when (convertMode) {
                                0 -> mp4Saver.launch(null)
                                1 -> epubSaver.launch(null)
                                else -> webpSaver.launch(null)
                            }
                        },
                        activeTaskName = activeTask?.name,
                        activeTaskProgress = activeTask?.progress ?: 0f,
                        activeTaskText = activeTask?.text,
                        onCancelAllTasks = {
                            DownloadService.cancelAll(context)
                            Toast.makeText(context, "已取消任务", Toast.LENGTH_SHORT).show()
                        }
                    )
                    2 -> HistoryTabContent(
                        cardAlpha = bgSettings.cardAlpha,
                        historyList = historyList,
                        selectedFilterTag = selectedFilterTag,
                        onFilterChange = { selectedFilterTag = it },
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        selectedIds = selectedHistoryIds,
                        onSelectToggle = { id ->
                            selectedHistoryIds = if (selectedHistoryIds.contains(id)) selectedHistoryIds - id else selectedHistoryIds + id
                        },
                        onSelectAllIn = { ids, select ->
                            selectedHistoryIds = if (select) selectedHistoryIds + ids else selectedHistoryIds - ids.toSet()
                        },
                        onDeleteSelected = {
                            viewModel.deleteHistories(selectedHistoryIds.toList())
                            selectedHistoryIds = emptySet()
                        },
                        onDeleteSingle = { id ->
                            viewModel.deleteHistory(id)
                            selectedHistoryIds = selectedHistoryIds - id
                        }
                    )
                }
            }
        }
    }
}
