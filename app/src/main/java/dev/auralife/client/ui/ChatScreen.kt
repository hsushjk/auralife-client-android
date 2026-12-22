@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package dev.auralife.client.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.auralife.client.data.Prefs
import dev.auralife.client.net.AuraApi
import dev.auralife.client.net.FileSend
import dev.auralife.client.net.ImageCache
import dev.auralife.client.net.Live
import dev.auralife.client.net.Message
import dev.auralife.client.net.Quote
import dev.auralife.client.net.QuoteRules
import dev.auralife.client.net.Recorder
import dev.auralife.client.net.Reconnect
import dev.auralife.client.net.Sticker
import dev.auralife.client.net.VoicePlayer
import dev.auralife.client.net.decodeBytes
import dev.auralife.client.net.prepareImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ---------- 动画与等待参数（原散落的魔法数字） ----------

// 首次落底补偿滚动：5 次、间隔 160ms（列表布局稳定前的兜底）
private const val INIT_SCROLL_REPEATS = 5
private const val INIT_SCROLL_INTERVAL_MS = 160L

// 键盘弹起视口缩矮后的钉底滚动：3 次、间隔 110ms
private const val PIN_SCROLL_REPEATS = 3
private const val PIN_SCROLL_INTERVAL_MS = 110L

// 引用跳转的高亮时长
private const val QUOTE_FLASH_MS = 1400L

// 翻页等待：20ms 一格，最多 300 格（6 秒）
private const val PAGE_WAIT_TICK_MS = 20L
private const val PAGE_WAIT_MAX_TICKS = 300

// 引用跳转最多回翻页数
private const val MAX_QUOTE_PAGES = 200

// 顶部提示自动消退（会话轮换提示）
private const val NOTE_AUTOHIDE_MS = 4000L

// 已发送占位在无认领时的兜底清除时限（文件类无回显，直接清；其余仅在认领异常时兜底）
internal const val SENT_SWEEP_MS = 10 * 60_000L

@Composable
fun ChatScreen(api: AuraApi, prefs: Prefs) {
    val list = Live.messages
    var input by remember { mutableStateOf(prefs.draft.ifBlank { "" }) }
    var title by remember { mutableStateOf(prefs.name) }
    val online = Live.online
    val typing = Live.typing
    var typingSent by remember { mutableStateOf(false) }
    var showStickers by remember { mutableStateOf(false) }
    var stickers by remember { mutableStateOf<List<Sticker>>(emptyList()) }
    var note by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var unread by remember { mutableStateOf(0) }
    var atBottom by remember { mutableStateOf(true) }
    // 视口缩矮前先记下 atBottom，缩完再滚
    var armedPin by remember { mutableStateOf(false) }
    var fileAsk by remember { mutableStateOf<List<FileSend>?>(null) }
    // v1.91.78 引用：正在引用的消息快照；跳转后短暂高亮的消息 id
    var pendingQuote by remember { mutableStateOf<Quote?>(null) }
    var flashId by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    val recorder = remember { Recorder(ctx) }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val downloads = remember { VoiceDownloads() }

    // 乐观发送登记：HTTP 确认即标记「已发送」保留，SSE 回显对账认领后才移除
    val registry = remember(api) {
        PendingRegistry(
            api = api,
            scope = scope,
            onNote = { note = it },
            onQuoteSent = { q -> if (pendingQuote?.id == q.id) pendingQuote = null },
        ).also { it.messageSource = { Live.messages.toList() } }
    }
    val pending = registry.pending

    // 行列表只在消息/搜索词/占位实际变化时重算（不再整表复制当 remember 键）
    val rows by remember(api) {
        derivedStateOf { buildRows(list, query, pending) }
    }

    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            scope.launch {
                // AudioRecord 初始化与 startRecording 放 IO 线程，避免卡主线程
                val ok = withContext(Dispatchers.IO) { recorder.start() }
                recording = ok
                note = if (ok) "" else "无法打开麦克风"
            }
        } else {
            note = "未授予麦克风权限，无法发送语音"
        }
    }

    DisposableEffect(api) {
        Live.visible = true
        val arrive: (Message) -> Unit = { m ->
            // 到达即对账：认领已回显的占位；文件无回显、认领异常的占位按超时兜底清除
            registry.reconcile(listOf(m))
            registry.pending.removeAll {
                it.sent && (it.kind == "file" || System.currentTimeMillis() - it.sentAt > SENT_SWEEP_MS)
            }
            if (m.who != "user" && !atBottom) unread += 1
        }
        Live.addArrival(arrive)
        onDispose {
            Live.visible = false
            Live.removeArrival(arrive)
            list.lastOrNull()?.let { prefs.lastRead = it.t }
            VoicePlayer.stop()
            playingVoiceId.value = ""
        }
    }

    LaunchedEffect(api) {
        Live.start(api)
        if (Live.botName.isNotBlank()) title = Live.botName
    }

    // 输入停止 0.5 秒后才写入草稿
    LaunchedEffect(input) {
        delay(500)
        prefs.draft = input
    }

    // rotate 只代表换了一段 session：消息原地保留，提示一句（Live 已自动重拉最新页）
    LaunchedEffect(Live.rotateSeq) {
        if (Live.rotateSeq > 0) {
            note = Reconnect.MSG_ROTATE_CHAT
            delay(NOTE_AUTOHIDE_MS)
            if (note == Reconnect.MSG_ROTATE_CHAT) note = ""
        }
    }

    // 断线重连补拉合并后补一轮对账（SSE 断线期间送达的消息在此认领占位）
    LaunchedEffect(api, list.size) { registry.reconcile(list) }

    var landed by remember { mutableStateOf(false) }
    val lastId = list.lastOrNull()?.id
    LaunchedEffect(lastId, rows.size) {
        if (rows.isEmpty() || searching) return@LaunchedEffect
        if (!landed) {
            delay(100)
            repeat(INIT_SCROLL_REPEATS) {
                state.scrollToItem(0)
                delay(INIT_SCROLL_INTERVAL_MS)
            }
            landed = true
            return@LaunchedEffect
        }
        if (atBottom) state.scrollToItem(0)
    }

    // 底部可见 = 最小 index 在视口（reverseLayout 里 0 在最底）
    LaunchedEffect(state) {
        snapshotFlow {
            val first = state.layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: 0
            first <= 1
        }.collect { bottom ->
            atBottom = bottom
            if (bottom) unread = 0
        }
    }

    LaunchedEffect(state) {
        var prev = 0
        snapshotFlow { state.layoutInfo.viewportSize.height }.collect { h ->
            if (h > 0 && prev > 0 && h < prev - 4 && armedPin) {
                armedPin = false
                repeat(PIN_SCROLL_REPEATS) {
                    state.scrollToItem(0)
                    delay(PIN_SCROLL_INTERVAL_MS)
                }
            }
            if (h > 0) prev = h
        }
    }

    LaunchedEffect(showStickers) {
        if (!showStickers) return@LaunchedEffect
        val fresh = withContext(Dispatchers.IO) { runCatching { api.stickers() }.getOrNull() }
        if (fresh != null) stickers = fresh
    }

    /** 长按菜单「引用这条」：把消息变成快照放进输入区预览条。 */
    fun onQuoteMessage(m: Message) {
        val q = QuoteRules.snapshot(m) ?: return
        pendingQuote = q
        note = ""
        showStickers = false
    }

    /**
     * 点击引用块跳到被引用的消息（web focusQuoted 同流程）：
     * ①本地按 id 直查（不构建行）→ 滚动 + 高亮；
     * ②找不到 → GET api/messages/locate?id= 反查 → 从当前最老往前翻页；
     * 翻页无新增即失败，立刻停止（避免连发请求）；上限 MAX_QUOTE_PAGES 页；
     * ③仍找不到 → 提示「那条消息不在当前加载的记录里」。
     */
    fun jumpToQuote(q: Quote) {
        scope.launch {
            if (Live.messages.none { it.id == q.id }) {
                val loc = withContext(Dispatchers.IO) { runCatching { api.locate(q.id) }.getOrNull() }
                if (loc?.optBoolean("ok") != true) {
                    note = QuoteRules.locateFailure(loc?.optString("reason").orEmpty())
                    return@launch
                }
                val locT = loc.optJSONObject("message")?.optLong("t", 0L) ?: 0L
                val oldest = Live.messages.firstOrNull()?.t ?: 0L
                // 目标 t 比当前最老还新却搜不到：多半已被过期清理，不再翻页
                val mayPage = !(locT > 0 && oldest > 0 && locT >= oldest)
                var pages = 0
                while (mayPage && Live.messages.none { it.id == q.id } && Live.hasMore && pages < MAX_QUOTE_PAGES) {
                    val before = Live.messages.size
                    Live.loadOlder()
                    var waited = 0
                    while (Live.loadingOlder && waited < PAGE_WAIT_MAX_TICKS) {
                        delay(PAGE_WAIT_TICK_MS)
                        waited++
                    }
                    // 已结束加载却无新增：这页拉取失败，停止重试
                    if (!Live.loadingOlder && Live.messages.size == before) {
                        note = "翻页失败，请稍后重试"
                        return@launch
                    }
                    pages++
                }
                if (Live.messages.none { it.id == q.id }) {
                    note = QuoteRules.MSG_NOT_LOADED
                    return@launch
                }
            }
            // 行号换算用现成的 rows（含分隔符/占位），一次 O(n) 查找
            val rs = rows
            val target = rs.indexOfFirst { it is Row.Item && it.m.id == q.id }
            if (target < 0) {
                note = QuoteRules.MSG_NOT_LOADED
                return@launch
            }
            // reverseLayout：index 0 在最底
            state.animateScrollToItem(rs.size - 1 - target)
            flashId = q.id
            delay(QUOTE_FLASH_MS)
            if (flashId == q.id) flashId = ""
        }
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        note = "正在发文件…"
        scope.launch {
            val out = ArrayList<FileSend>()
            var tooBig = 0
            var empty = 0
            for (u in uris) {
                val f = withContext(Dispatchers.IO) { readFileSend(ctx, u) } ?: continue
                if (f.dataUri.isEmpty()) { empty++; continue }
                if (f.dataUri.length > MAX_FILE_DATA_URI) { tooBig++; continue }
                out.add(f)
            }
            note = ""
            when {
                tooBig > 0 -> note = "超过传输上限（约 24MB），发不了。拆开发或换小的。"
                empty > 0 && out.isEmpty() -> note = "这是空文件"
                out.isEmpty() -> note = "文件读不出来"
                else -> {
                    if (empty > 0) note = "这是空文件"
                    fileAsk = out
                }
            }
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        note = "正在发图…"
        scope.launch {
            // 图片本地限制 10MB（spec §1.5）
            val size = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
                }.getOrDefault(0L)
            }
            if (size > MAX_IMAGE_BYTES) {
                note = "图片太大了（最多 10MB）"
                return@launch
            }
            val ready = withContext(Dispatchers.IO) { runCatching { prepareImage(ctx, uri) }.getOrNull() }
            if (ready == null) {
                note = "这张图读不出来"
                return@launch
            }
            note = ""
            val q = pendingQuote
            registry.track("image", "[图片]", quote = q) { api.sendImage(ready.first, ready.second, quote = q) }
        }
    }

    // 发文件前确认（web：把这些文件发给 Ta？）
    fileAsk?.let { files ->
        AlertDialog(
            onDismissRequest = { fileAsk = null },
            title = { Text("把这些文件发给 Ta？") },
            text = { Text(files.joinToString("\n") { it.name }) },
            confirmButton = {
                TextButton(onClick = {
                    fileAsk = null
                    val names = files.joinToString("、") { it.name }.take(80)
                    val q = pendingQuote
                    registry.track("file", "[文件] $names", name = names, quote = q) { api.sendFiles(files, q) }
                }) { Text("发送") }
            },
            dismissButton = { TextButton(onClick = { fileAsk = null }) { Text("算了") } },
        )
    }

    // 回调与派生值提升出 items，减少整列表的无效重组
    val botName = Live.botName.ifBlank { title.ifBlank { "Ta" } }
    val canQuote = Reconnect.supportsQuote(api.serverVersion)
    val onQuoteCb = remember(api) { { m: Message -> onQuoteMessage(m) } }
    val onJumpCb = remember(api) { { q: Quote -> jumpToQuote(q) } }
    val showJump by remember {
        derivedStateOf { (!atBottom && rows.isNotEmpty()) || unread > 0 }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (searching) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("搜文字 / 表情 / 图片说明") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { searching = false; query = "" }) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭搜索")
                    }
                }
                Text(
                    "只搜索已加载的消息，要看更早的记录先点「查看更早的记录」",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray,
                    modifier = Modifier.padding(start = 14.dp, bottom = 2.dp),
                )
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 连点 6 次头像打开调试面板
                val avatar = remember { mutableStateOf<Bitmap?>(null) }
                var avatarTaps by remember { mutableStateOf(0) }
                var showDebug by remember { mutableStateOf(false) }
                LaunchedEffect(api) {
                    val b = withContext(Dispatchers.IO) {
                        runCatching { api.fetchBytes("api/avatar") }.getOrNull()?.let { decodeBytes(it, 96) }
                    }
                    avatar.value = b
                }
                Box {
                    if (avatar.value != null) {
                        Image(
                            bitmap = avatar.value!!.asImageBitmap(),
                            contentDescription = "Ta 的头像",
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable {
                                    avatarTaps++
                                    if (avatarTaps == 5) note = "再点一下打开调试面板"
                                    else if (avatarTaps >= 6) {
                                        avatarTaps = 0
                                        showDebug = true
                                    }
                                },
                        )
                    } else {
                        Surface(
                            modifier = Modifier.size(36.dp).clip(CircleShape).clickable {
                                avatarTaps++
                                if (avatarTaps == 5) note = "再点一下打开调试面板"
                                else if (avatarTaps >= 6) {
                                    avatarTaps = 0
                                    showDebug = true
                                }
                            },
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Ta", color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                    }
                }
                if (showDebug) {
                    DebugDialog(
                        api,
                        onClose = {
                            showDebug = false
                            avatarTaps = 0
                            if (note == "再点一下打开调试面板") note = ""
                        },
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            Live.botName.ifBlank { title.ifBlank { "AuraLife" } },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (unread > 0) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (unread > 99) "99+" else unread.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onError,
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.error, CircleShape)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                recording -> "正在录音…再按一下发出去"
                                typing -> "$botName 正在输入…"
                                Live.connectFailed -> Reconnect.MSG_CONNECT_FAILED
                                Live.ticketFailed -> "实时连接凭证获取失败，正在重试…"
                                online -> "已连接"
                                else -> "连接断了，正在自动重连…"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (recording) MaterialTheme.colorScheme.error else Color.Unspecified,
                        )
                        // 断线/「连接失败」时给一个可见的手动重试入口
                        if (!online) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "重试",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clickable { Live.retryNow() }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (note.isNotEmpty()) {
                    Text(note, style = MaterialTheme.typography.bodySmall, color = Color.Gray, modifier = Modifier.padding(end = 4.dp))
                }
                IconButton(onClick = { searching = true }) {
                    Icon(Icons.Outlined.Search, contentDescription = "搜索")
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = state,
                // reverseLayout：0 在最底，旧消息往顶部追加
                reverseLayout = true,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                // rows 时间正序，倒序喂入：index 0=最新在最底
                items(rows.asReversed(), key = { it.key }) { row ->
                    when (row) {
                        is Row.Sep -> DayDivider(row.label)
                        is Row.Item -> Bubble(
                            api = api,
                            m = row.m,
                            downloads = downloads,
                            botName = botName,
                            flash = flashId == row.m.id,
                            canQuote = canQuote,
                            onQuote = onQuoteCb,
                            onJumpQuote = onJumpCb,
                        )
                        is Row.Fail -> FailBubble(
                            row.p,
                            onRetry = { registry.retry(row.p) },
                            onDrop = { registry.drop(row.p.key) },
                        )
                    }
                }
                // 搜索态也保留翻页入口：先加载更早的记录，再继续搜
                item(key = "older") {
                    OlderHeader(hasMore = Live.hasMore, loading = Live.loadingOlder) {
                        Live.loadOlder()
                    }
                }
            }
            if (searching && rows.isEmpty()) {
                Text(
                    if (query.isBlank()) "输入关键词开始搜" else "没搜到",
                    Modifier.align(Alignment.TopCenter).padding(top = 24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.Gray,
                )
            }
            if (showJump) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .clickable {
                            unread = 0
                            atBottom = true
                            scope.launch { state.animateScrollToItem(0) }
                        },
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.ArrowDownward, contentDescription = "回到底部", modifier = Modifier.size(16.dp))
                        if (unread > 0) {
                            Spacer(Modifier.width(6.dp))
                            Text(if (unread > 99) "99+" else unread.toString(), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // 输入区上方的引用预览条（v1.91.78）
        pendingQuote?.let { q ->
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(28.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    QuoteRules.quoteLine(q, botName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { pendingQuote = null }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = "取消引用", modifier = Modifier.size(16.dp))
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                if (showStickers) {
                    showStickers = false
                } else {
                    keyboard?.hide()
                    focus.clearFocus()
                    armedPin = atBottom
                    showStickers = true
                }
            }) {
                Icon(
                    imageVector = if (showStickers) Icons.Outlined.Keyboard else Icons.Outlined.EmojiEmotions,
                    contentDescription = "表情",
                )
            }
            IconButton(onClick = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = "发图")
            }
            IconButton(onClick = { pickFiles.launch(arrayOf("*/*")) }) {
                Icon(Icons.Outlined.AttachFile, contentDescription = "发文件")
            }
            OutlinedTextField(
                value = input,
                onValueChange = { v ->
                    input = v
                    val on = v.isNotBlank()
                    if (on != typingSent) {
                        typingSent = on
                        scope.launch { withContext(Dispatchers.IO) { runCatching { api.typing(on) } } }
                    }
                },
                placeholder = { Text("说点什么…") },
                modifier = Modifier.weight(1f).onFocusChanged {
                    if (it.isFocused) {
                        showStickers = false
                        armedPin = atBottom
                    }
                },
                maxLines = 4,
            )
            IconButton(onClick = {
                if (recording) {
                    // 停止录音：join + WAV 封装 + Base64 全在 IO 线程
                    scope.launch {
                        val got = withContext(Dispatchers.IO) { recorder.stopAndRead() }
                        recording = false
                        if (got == null) {
                            note = "录音时间太短，未发送"
                        } else {
                            note = ""
                            val q = pendingQuote
                            registry.track("voice", "[语音 ${got.second}″]", got.second, quote = q) { api.sendVoice(got.first, "audio/wav", got.second, q) }
                        }
                    }
                } else if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    askMic.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { recorder.start() }
                        if (ok) {
                            recording = true
                            note = ""
                        } else {
                            note = "无法打开麦克风"
                        }
                    }
                }
            }) {
                Icon(if (recording) Icons.Outlined.Stop else Icons.Outlined.Mic, contentDescription = "语音")
            }
            IconButton(
                enabled = input.isNotBlank(),
                onClick = {
                    val t = input.trim()
                    input = ""
                    prefs.draft = ""
                    val q = pendingQuote
                    registry.track("text", t, quote = q) { api.send(t, q) }
                },
            ) { Text("发送") }
        }

        StickerPanel(
            visible = showStickers,
            api = api,
            stickers = stickers,
            onPick = { s ->
                val q = pendingQuote
                registry.track("sticker", "[表情] ${s.name}".trim(), stickerMd5 = s.md5, quote = q) { api.sendSticker(s.md5, q) }
            },
        )
    }
}

@Composable
private fun StickerPanel(
    visible: Boolean,
    api: AuraApi,
    stickers: List<Sticker>,
    onPick: (Sticker) -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(expandFrom = Alignment.Bottom),
        exit = shrinkVertically(shrinkTowards = Alignment.Bottom),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(300.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            if (stickers.isEmpty()) {
                Text(
                    "表情库还是空的，去设置里传几张",
                    Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.Gray,
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    gridItems(stickers, key = { it.md5 }) { s ->
                        StickerCell(api, s, Modifier.aspectRatio(1f)) { onPick(s) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StickerCell(api: AuraApi, s: Sticker, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val key = "sticker:" + s.md5
    var bmp by remember(key) { mutableStateOf(ImageCache.get(key)) }
    LaunchedEffect(key) {
        if (bmp != null) return@LaunchedEffect
        val b = withContext(Dispatchers.IO) { api.fetchBytes(api.stickerUrl(s.md5))?.let { decodeBytes(it, 360) } }
        if (b != null) {
            ImageCache.put(key, b)
            bmp = b
        }
    }
    Box(modifier.clip(RoundedCornerShape(8.dp)).clickable { onClick() }, contentAlignment = Alignment.Center) {
        bmp?.let { Image(it.asImageBitmap(), contentDescription = s.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(2.dp)) }
    }
}

@Composable
private fun OlderHeader(hasMore: Boolean, loading: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        when {
            loading -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            hasMore -> TextButton(onClick = onClick) {
                Text("查看更早的记录", style = MaterialTheme.typography.bodySmall)
            }
            else -> Text("没有更早的记录", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
    }
}
