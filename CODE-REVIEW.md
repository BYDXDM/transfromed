# transformed Android 端 深度代码审查报告

- 审查对象:`D:\ai\工作\transfromed-android-fixed`(v1.4.1,versionCode 6)
- 技术栈:Kotlin 2.2.10 + Jetpack Compose(BOM 2024.09)+ Room 2.7(KSP)+ OkHttp 4.10 + AGP 9.1.1
- 审查范围:`app/src/main` 全部 Kotlin(约 6,300 行)、Room schema/DAO、AndroidManifest、gradle 配置、CI workflow、全部单测/插桩测试、res/xml;跳过 build/.gradle/.git/二进制。只读审查,除本文件外未做任何改动。
- 审查日期:2026-11-07

---

## 执行摘要

### 健康度评分:6 / 10

功能闭环完整、测试意识难得、安全防护"有意识但有洞"。核心风险集中在**发布签名信任链**与 **SSRF 门禁的重定向绕过**两处,均可在小改动内封堵。

### 三优

1. **安全与正确性有回归测试护栏**:`isPublicHttpUrl` SSRF 门禁覆盖用户输入与解析出的媒体直链,并有 `NetworkDownloaderUrlGuardTest`、`NetworkDownloaderDownloadGuardTest`(以 `verifyNoInteractions` 证明"先门禁后网络")、`BilibiliMp4GuardTest`(拒绝音频流冒充 MP4)等高质量针对性单测——个人项目中罕见。
2. **下载任务全生命周期工程化完整**:前台服务 + 队列 JSON 持久化(进程被杀 RUNNING→WAITING 恢复)+ URL 去重 + 3 次重试 + 分P(cid)+ 多源兜底解析 + 失败清理 0 字节占位文件 + 目录授权失效的可行动提示,断点续命设计细致(`TransferHub.kt`、`DownloadService.kt`)。
3. **v1.4.1 修复针对性强且可验证**:动态 WebP 走 ImageDecoder 首帧、alpha 铺白底、B站 412 风控(buvid3)、cid 分P,均有插桩/单测覆盖(`ConvertersInstrumentedTest`、`DownloadInstrumentedTest`、`FeatureLogicTest`)。

### 三短

1. **发布签名信任链受损**:release 包用已提交进 git 的 debug.keystore 签名(密码 "android" 硬编码),任何拿到仓库的人可签出同签名 APK 覆盖安装;CI 只出 debug 包,与 README"直接用 Actions 产物"的说法互相矛盾。
2. **SSRF 门禁存在重定向/DNS-rebinding 绕过**,外加 `contains("av")` 路由误判、明文 SESSDATA 随云备份外泄等边界安全/正确性漏洞。
3. **Compose 架构欠账 + 脚手架残留**:单 Activity 巨型 Composable 全量重组、组合期主线程 IO;版本目录约 20 个未用依赖、README 技术栈失真(声称 Retrofit/Moshi 实际未用)、多处死代码。

---

## P0(须立即处理)

### P0-1 发布签名信任链:release 用入库的 debug.keystore 签名
- **位置**:`app/build.gradle.kts:44`(release → debugConfig)、`:29-34`(密码硬编码);仓库根 `debug.keystore` 已被 git 跟踪(`git ls-files` 可见,`.gitignore` 虽列有该文件但早已入库);`.github/workflows/build.yml:19-26` 在 CI 生成同名同密码 keystore。
- **问题**:签名即应用身份。私钥 + 密码("android")公开在仓库里,任何能读到仓库的人都能签出与 v1.4/v1.4.1 正式包**同签名**的 APK,对已装机用户实现静默覆盖升级。README 虽写明这是为兼容历史发布的主动决策,但等于承认"官方发布私钥已泄露"。
- **影响**:供应链/分发信任面完全敞开;若仓库被公开或协作者扩大,风险即刻兑现。
- **建议**:① 生成新的正式上传密钥(CI 用 GitHub Secrets 注入),发布 v2.0 换签名,历史版本用旧 key 签最后一次过渡包;② 至少立即从 git 历史中移除 keystore 是不可能消除泄露的,应在 README 中把"私钥已公开"升级为醒目安全公告;③ 删除 `signingConfigs.release` 死配置(`:21-28`,引用不存在的 `my-upload-key.jks`),避免误导。

### P0-2 SSRF 门禁可被 HTTP 重定向与 DNS rebinding 绕过
- **位置**:`NetworkDownloader.kt:47-48`(`followRedirects(true)`/`followSslRedirects(true)`)、`:771-787`(`resolveFinalUrl` 跟随重定向后不再校验)、`:1549-1554`(`downloadStreamAndSave` 仅校验初始 mediaUrl)、`:187-235`(`isPublicHttpUrl` 校验与实际请求是两次独立 DNS 解析)。
- **问题**:门禁只校验"第一个 URL"。攻击链:诱导用户粘贴 `https://evil.example/jump`(分享导入/剪贴板功能让这非常容易)→ evil 返回 302 → `Location: http://192.168.1.1/admin` 或 `http://127.0.0.1:8080/` → OkHttp 自动跟随,**重定向目标从未经过 `isPublicHttpUrl`**。DNS rebinding 同理:校验时域名解析到公网 IP,OkHttp 请求时再次解析,攻击者此时返回内网 IP。
- **影响**:应用被当作"从用户网络内部发起 GET 并把响应写入用户可见文件(可打开/分享)"的内网探测代理,泄露内网拓扑与服务的存在性/大小/类型;同时击穿"仅公网"的产品承诺。
- **建议**:① `followRedirects(false)`,手动循环跟随,每一跳都过 `isPublicHttpUrl`(约 30 行);② 或在响应后校验 `response.request.url`(最终 URL)不合规即失败——但响应已发出,推荐 ①;③ 高级:每次请求前用 `InetAddress` 解析并固定 IP(自定义 `Dns` 实现),校验与连接用同一份解析结果,同时封死 rebinding。

---

## P1(重要)

### P1-1 "av" 子串误判:任意 URL 含 "av" 即被路由进 B站解析链路
- **位置**:`NetworkDownloader.kt:730`(`downloadVideo`)、`:412`(`fetchVideoTitle`):`inputUrl.contains("bilibili.com") || contains("b23.tv") || contains("BV") || contains("av")`。
- **问题**:`"av"` 是子串匹配,`https://host/have/x.mp4`、`.avi` 路径、`caravan`、`behavior` 等任意含 "av" 的直链都会被送进 `downloadBilibiliMultiSource`,直链下载(`downloadDirectMediaUrl`)与标题抓取失效。
- **影响**:核心功能"直链下载"对相当一部分 URL 静默失效,且报错信息("未能识别视频BVID")误导用户。
- **建议**:复用 `sanitizeUrlInput` 已有的词边界正则 `(?<![a-zA-Z0-9])av(\d+)`(仅匹配独立的 av 号),或按域名 + BV/av 号提取双条件路由。补一条路由单测。

### P1-2 SESSDATA 明文存储且随云备份外泄
- **位置**:`MainViewModel.kt:54`(SharedPreferences `app_bg_prefs`)、`:73`、`:97-101`(SESSDATA 明文 putString);`AndroidManifest.xml:13`(`allowBackup="true"`);`app/src/main/res/xml/backup_rules.xml` 与 `data_extraction_rules.xml` 均为模板空规则(未排除任何内容)。
- **问题**:SESSDATA 是 B站登录凭证(等同账号会话)。明文落 SharedPreferences 且自动备份/设备迁移会把 `app_bg_prefs.xml`(含 SESSDATA、解析接口白名单、目录授权)整体带上云。
- **影响**:凭证泄露风险面扩大到云备份与设备转移;同备份的输出目录 tree URI 被还原后,同签名(见 P0-1)应用可在新设备直接写用户目录。
- **建议**:① `data_extraction_rules.xml` 中 `<cloud-backup><exclude domain="sharedpref" path="app_bg_prefs.xml"/></cloud-backup>`(4 行即可);② 中期:SESSDATA 迁 EncryptedSharedPreferences / DataStore + Android Keystore 加密。

### P1-3 TransferHub 任务状态读改写竞态,可能丢任务/进度回跳
- **位置**:`TransferHub.kt:122`(`_tasks.value = _tasks.value + task`)、`:165-171`(`updateTask*`:`_tasks.value = _tasks.value.map {...}`)、`:196-203`(`failRunningTasks`)。
- **问题**:`MutableStateFlow.value` 赋值原子,但"读-改-写"序列不原子。`enqueueDownload`/`removeTask` 在主线程(UI)执行,`updateTaskProgress`/`updateTaskOutput`/`failRunningTasks` 在服务侧 `Dispatchers.Default` 执行,并发交错时一方更新被覆盖丢失。
- **影响**:入队瞬间恰逢进度更新可丢任务(且 `persistTasks()` 会把不一致状态写盘);进度回跳、DONE 被改回 RUNNING 等显示错乱。
- **建议**:全部改为 `MutableStateFlow.update {}`(CAS 原子循环),5 处小改动。

### P1-4 selectBilibiliMedia 接受 http:// 直链,但 targetSdk 36 默认禁明文流量
- **位置**:`NetworkDownloader.kt:842`、`:856`、`:866`(`url.startsWith("http://", ignoreCase = true)` 放行);Manifest 无 `networkSecurityConfig`/`usesCleartextTraffic`。
- **问题**:B站 durl/DASH 的 CDN 域名及第三方兜底接口(api.injahow 等)历史上返回过 http:// 直链;targetSdk 28+ 默认 `cleartextTrafficPermitted=false`,OkHttp 对此类请求直接抛 "Cleartext HTTP traffic not permitted"。
- **影响**:命中 http 直链时下载必失败,且被 `catch (IOException)` 归入"无法连接媒体服务器(网络受限…可配置代理)"的误导提示。
- **建议**:选流时把 `http://` 统一改写为 `https://`(B站 CDN 均支持),或添加 networkSecurityConfig 白名单;错误提示中区分明文拦截。

---

## P2(中等)

### P2-1 主界面全量重组:进度每 tick 重绘整屏(含全部历史行)
- **位置**:`MainActivity.kt:581-585`(整页 `Column + verticalScroll`,非 Lazy)、`:1265`(队列 `downloadTasks.forEach`)、`:1509-1537`(历史 `forEach` + `HistoryItemRow`)、`:250`(`TransferHub.tasks` 收集)。
- **问题**:下载进度约每 100–700ms 更新一次 StateFlow,`ConverterApp` 内读取 `downloadTasks`/`activeTask` 的大 Composable 整体重组;历史列表用 Column 渲染**全部**记录,且 `HistoryItemRow` 的 lambda 每次重组重建、无法跳过。日期分组用"组合期遍历时记住 lastDateKey"实现,也无法增量复用。
- **影响**:历史/队列条目多时明显掉帧、耗电;长下载全程持续负载。
- **建议**:历史改 `LazyColumn(items = …, key = { it.id })`;把"进度卡/队列卡/历史卡"拆为只各自读取所需状态的小 Composable(状态下放);lambda 用 `remember` 稳定。

### P2-2 组合期在主线程做 ContentResolver 查询
- **位置**:`MainActivity.kt:721`、`:765`、`:809`(`remember(epubUris) { getBatchFileSizeText(...) }` → 循环 `contentResolver.query`)、`:730` 等处组合中直读 `viewModel.getOutputDir()`(SharedPreferences)。
- **问题**:多文件选择/慢 DocumentsProvider 时主线程阻塞,极端 ANR。
- **建议**:`produceState`/`LaunchedEffect` 异步查询后回填。

### P2-3 CI 只构建 debug APK,且从不运行任何测试;产物语义与 README 矛盾
- **位置**:`.github/workflows/build.yml:27-32`(仅 `assembleDebug` + 上传 artifact);`app/build.gradle.kts:49`(debug 包 applicationId 追加 `.debug`);README"不想本地搭环境时,直接用 GitHub Actions 产物即可"。
- **问题**:① 全部单测与插桩测试在 CI 上从未执行;② CI 产物是 `.debug` 包名,无法覆盖正式版,用户按 README 使用会装出"第二个应用";③ 正式包只能在本地出,流程不可复现。
- **建议**:CI 增加 `./gradlew testDebugUnitTest`(1 行,立刻见效)与 `assembleRelease`(密钥走 secrets,见 P0-1);artifact 命名区分 debug/release。

### P2-4 YouTube 方案1 的 signatureCipher "解密"是必然失败死路
- **位置**:`NetworkDownloader.kt:1381-1413`("简化的 signature 处理"只解码 `url=` 参数,不还原 `s=` 签名)、`:1383`(`expires` 变量读取后未用)。
- **影响**:对 cipher 加密流的分支永远 403,浪费一次网络请求并误导维护者以为有兜底。
- **建议**:删除该分支或接入真实 decipher(现成轻量方案:NewPipe Extractor 单类移植)。

### P2-5 网页抓取无响应体大小上限
- **位置**:`NetworkDownloader.kt:467`(`fetchVideoTitle` HTML fallback `body?.string()`)、`:914`(B站页面 playinfo 抓取 `body?.string()`)。
- **问题**:OkHttp `string()` 读取整个响应体,恶意/异常服务器可返回超大 body 导致 OOM。
- **建议**:先 `peekBody(2 shl 20)` 或手写限量读取循环(复用 32KB buffer,读满 2MB 即止)。

### P2-6 第三方解析接口响应盲信为直链
- **位置**:`NetworkDownloader.kt:1069-1086`(`respStr.startsWith("http")` 直接当 mediaUrl,含 http 明文)。
- **问题**:有 `downloadStreamAndSave` 的公网校验兜底(防内网),但不校验内容类型/是否真实媒体;配合 P1-4 的 http 明文问题,http 直链会在下载阶段才失败。
- **建议**:响应 URL 强制 https 化;下载前可 `head`/range 探测 content-type。

---

## P3(低)

1. **死代码**:`MainActivity.kt:304` `customBgPicker` 定义未使用(与 `SettingsSheet.kt:87` 重复);`MainViewModel.kt:344` `addHistory()` 无调用方;`ui/theme/Color.kt:5-15` `Purple80/Purple40/AppSurfaceDark/AppSurfaceDarkOverlay` 等模板色未引用;`app/build.gradle.kts:21-28` `signingConfigs.release` 死配置(见 P0-1)。
2. **脚手架/文档残留**:`gradle/libs.versions.toml` 中 retrofit、moshi、firebase-*(4 项)、camera-*(4 项)、accompanist、play-services-location、datastore、roborazzi(3 项)、credentials、googleid、navigation、logging-interceptor、secrets、google-services 等约 20 项未被 `app/build.gradle.kts` 引用;README 技术栈声称"Retrofit/Moshi/OkHttp"实际仅 OkHttp;`metadata.json`(AI Studio Remix)、`.env.example`、`assets/.aistudio/`、`gradle.properties:30` `googleServices.missing.passthrough` 均为脚手架痕迹(README 已声明留作溯源,建议至少修正 README 技术栈描述);根目录 `NVIDIA Corporation/`、`res.json`、`get_latest.py` 杂物。
3. **AppLogger 无结构化并发 + SimpleDateFormat 共享**:`AppLogger.kt:97` 每条日志 `CoroutineScope(Dispatchers.IO).launch`(泄漏面、无生命周期);`AppLogger.kt:41` 的 `timeFormat` 在 `log()`(@Synchronized)与 `parseLogLine`(IO 协程,`:157`)间无同步共享,SimpleDateFormat 非线程安全,偶发错乱。建议:单例 SupervisorScope + Channel 消费;格式器局部化。
4. **Room schema 不导出 + 破坏性迁移**:`data/AppDatabase.kt:8`(`exportSchema = false`)、`:22`(`fallbackToDestructiveMigration()`)。已到 version 2,继续下去升级即清空历史且无 schema 演进记录。建议 `exportSchema=true` 提交 schema JSON,写正式 `Migration`。
5. **生命周期细节**:`MainActivity.kt:154` `notifPermissionAsked` 用 `remember` 而非 `rememberSaveable`,旋转后可能重复弹权限;`:105-106/119-122` 旋转重建时 `onCreate` 重复执行 `handleSendIntent` 导致分享链接重复导入(幂等,危害小)。
6. **剪贴板每次 resume 自动读取**:`MainActivity.kt:207-221`;Android 12+ 每次回前台的系统"已粘贴"提示影响体验,建议加开关或仅在应用被分享/粘贴意图唤起后首个 resume 读取。
7. **setAppIcon 全禁后启窗口期**:`MainViewModel.kt:182-196` 先禁用现有 alias(含正在使用的 launcher)再启用目标,中途进程被杀理论上无启动图标;建议先启用目标再禁用其余。
8. **isPublicHttpUrl 字面量变体覆盖不全**:`NetworkDownloader.kt:209-229` 未显式处理 IPv4-mapped IPv6(`::ffff:10.0.0.1`)与部分 IP 字面量变体;配合 P0-2 修复时一并收紧(拒绝非点分十进制/标准 IPv6 主机)。
9. **EPUB 转换内存放大**:`Converters.kt:185`(整章 `readBytes()`)+ `:225-238`(6 轮全文正则替换);大书峰值内存高,可合并正则、流式处理。
10. **测试污染单例状态**:`FeatureLogicTest.kt:89` `updateVideoPreferences` 后无 @After 复位;`NetworkDownloaderDownloadGuardTest` 依赖 `AppLogger.disableLogging()` 全局副作用。JUnit 同 JVM 乱序执行时可能串味,建议统一 @After 复位。
11. **dataSync 前台服务系统配额**:`DownloadService.kt:300`(Android 14+ 对 `dataSync` 类型有约 6h/24h 配额);超长批量任务可能被 `onTimeout` 强停,建议实现 `onTimeout()` 并提示用户(现有持久化可自动恢复)。
12. **代码卫生**:`NetworkDownloader.kt:1292` 函数签名前异常缩进;`:1080` 等处 `mediaUrl!!`;`Converters.kt:392` `String(header, 12, header.size - 12)` 在 header 恰为 12–15 字节时抛异常已被上层 catch(逻辑可达性差)。
13. **Compose BOM 偏旧**:`libs.versions.toml:12` `composeBom = "2024.09.00"`(Compose 1.7.1)与 Kotlin 2.2.10/AGP 9.1.1 代差明显,建议升级 BOM 并验证 material3 API 变化。

---

## 架构建议(5 条)

1. **状态收敛**:把 `MainActivity.ConverterApp` 中 30+ 个 `remember` 状态与 4 个 `LaunchedEffect` 配置同步副作用(解析接口/画质/SESSDATA/代理 → `NetworkDownloader`)收进 `MainViewModel` 或新建 `DownloadSettingsController`。当前"UI 驱动全局单例配置"的模式既易漏(服务进程启动时依赖上次推送)又难测。
2. **执行层交给系统组件**:用 WorkManager 承载下载/转换队列,替代"自管前台服务 + 手写 worker loop + SharedPreferences JSON 持久化"。现有实现对进程被杀/服务超时/重试的处理已接近手工上限;WorkManager 的约束、重试、超时语义免费获得,前台服务仅作进度展示。
3. **消除可变单例**:`NetworkDownloader` 持有 6 组可变全局状态(proxy/client/parseEndpoints/quality/sessdata/buvid3 缓存),建议改为不可变 `DownloadEngineConfig` + 单一持有者注入;`updateParseEndpoints` 等方法与对应单测(现靠 @After 手工复位)都会简化。
4. **数据层正规化**:Room `exportSchema=true` + 版本化 Migration;敏感配置(SESSDATA)独立加密存储;队列持久化从手写 `org.json` 换 `kotlinx.serialization`(顺带去掉 `deserializeTasks` 的 mapNotNull 手工容错)。
5. **UI 拆分**:单 Activity 巨型 `ConverterApp`(1615 行)按"转换 / 下载 / 历史"拆成三个路由级 Composable(暂不必上 Navigation,`saveableStateHolder` 或简单状态切换即可),历史区 LazyColumn 化,这是 P2-1 的根治路径。

---

## 快速见效清单(按杠杆/成本排序)

| # | 动作 | 位置 | 成本 | 封堵 |
|---|------|------|------|------|
| 1 | OkHttp `followRedirects(false)` + 手动逐跳重定向并每跳过 `isPublicHttpUrl` | `NetworkDownloader.kt:47-48` | ~30 行 | P0-2 |
| 2 | `TransferHub._tasks` 全部写点改 `_tasks.update {}` | `TransferHub.kt:122,166-171,196-203` | 5 行 | P1-3 |
| 3 | `contains("av")` 换词边界正则 `(?<![a-zA-Z0-9])av\d+` | `NetworkDownloader.kt:730,412` | 2 行 | P1-1 |
| 4 | `data_extraction_rules.xml` 排除 `app_bg_prefs.xml` 的云备份与设备迁移 | `res/xml/data_extraction_rules.xml` | 4 行 | P1-2 |
| 5 | `selectBilibiliMedia` 等处 http 直链强制升级 https | `NetworkDownloader.kt:842,856,866,1071` | 2 行 | P1-4/P2-6 |
| 6 | CI 增加 `./gradlew testDebugUnitTest` | `.github/workflows/build.yml` | 1 行 | P2-3 |
| 7 | 删除死代码:`customBgPicker`、`addHistory`、`signingConfigs.release`、未用色值 | 多处 | 零风险 | P3-1 |
| 8 | `fetchVideoTitle`/页面抓取限读 2MB | `NetworkDownloader.kt:467,914` | ~10 行 | P2-5 |
| 9 | 删除 YouTube signatureCipher 死分支与未用 `expires` | `NetworkDownloader.kt:1381-1413` | 删码 | P2-4 |
| 10 | README 技术栈描述修正(Retrofit/Moshi 未使用)+ 版本目录清理 | `README.md`、`libs.versions.toml` | 文档 | P3-2 |

> P0-1(debug.keystore 发布签名)无法用小改动"修复",需要一次有计划的签名切换发布(v2.0 新密钥 + 过渡包);在完成前建议在 README/发布渠道公示"官方签名密钥已公开"的事实。
