@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package dev.auralife.client.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.auralife.client.net.AuraApi
import dev.auralife.client.net.ImageCache
import dev.auralife.client.net.Media
import dev.auralife.client.net.Message
import dev.auralife.client.net.Quote
import dev.auralife.client.net.QuoteRules
import dev.auralife.client.net.SettingsApi
import dev.auralife.client.net.VoicePlayer
import dev.auralife.client.net.decodeBytes
import dev.auralife.client.net.decodeInline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.util.Base64
import java.io.File
import java.util.Date

// 跨气泡共享的当前播放 id，切换时自动复位
internal val playingVoiceId = mutableStateOf("")

private val VOICE_BAR_HEIGHTS = listOf(6, 12, 18, 10, 15, 8)

/** 已下载文件表（mediaId → 本地文件）：@Stable 包装让气泡可跳过重组 */
@Stable
internal class VoiceDownloads {
    val map = mutableStateMapOf<String, File>()
    operator fun get(id: String): File? = map[id]
    operator fun set(id: String, f: File) { map[id] = f }
}

@Composable
internal fun Bubble(
    api: AuraApi,
    m: Message,
    downloads: VoiceDownloads,
    botName: String = "Ta",
    flash: Boolean = false,
    canQuote: Boolean = false,
    onQuote: (Message) -> Unit = {},
    onJumpQuote: (Quote) -> Unit = {},
) {
    val mine = m.who == "user"
    val rowMod = Modifier.fillMaxWidth()
    val arrangement = if (mine) Arrangement.End else Arrangement.Start
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember(m.id) { mutableStateOf(false) }
    var tip by remember(m.id) { mutableStateOf("") }

    fun copyText() {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("AuraLife", m.text.ifBlank { m.caption }))
        tip = "已复制"
    }

    if (m.kind == "sticker" && m.sticker.isNotEmpty()) {
        // 表情先落盘缓存，GIF 走动画解码，静态图回退位图
        val file = remember(m.sticker) { File(ctx.cacheDir, "stk-" + m.sticker.take(32)) }
        var ready by remember(m.sticker) { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(m.sticker) {
            if (ready != null) return@LaunchedEffect
            ready = withContext(Dispatchers.IO) { file.exists() && file.length() > 0 }
            if (ready != true) {
                val ok = withContext(Dispatchers.IO) {
                    if (file.exists() && file.length() > 0) return@withContext true
                    val bytes = api.fetchBytes(api.stickerUrl(m.sticker)) ?: return@withContext false
                    runCatching { file.writeBytes(bytes) }.isSuccess
                }
                if (ok) ready = true
            }
        }
        if (ready == true) {
            var gif by remember(m.sticker) { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(m.sticker) {
                if (gif != null) return@LaunchedEffect
                gif = withContext(Dispatchers.IO) { isGif(file) }
            }
            val flashMod = if (flash) {
                Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
            } else {
                Modifier
            }
            Box {
                Row(rowMod, horizontalArrangement = arrangement) {
                    Column(Modifier.widthIn(max = 240.dp)) {
                        m.quote?.let { QuoteBlock(it, botName) { onJumpQuote(it) } }
                        if (gif == true) {
                            AnimatedImage(
                                file,
                                Modifier
                                    .size(120.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .then(flashMod)
                                    .combinedClickable(onClick = {}, onLongClick = { menu = true }),
                            )
                        } else if (gif == false) {
                            LoadedBitmap(
                                key = "sticker:" + m.sticker,
                                load = { decodeBytes(file.readBytes(), 360) },
                                modifier = Modifier
                                    .size(120.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .then(flashMod)
                                    .combinedClickable(onClick = {}, onLongClick = { menu = true }),
                            )
                        }
                    }
                }
                BubbleMenu(
                    expanded = menu,
                    onDismiss = { menu = false },
                    onCopy = { menu = false; copyText() },
                    onQuote = if (canQuote) { { menu = false; onQuote(m) } } else null,
                )
            }
        }
        return
    }

    if (m.kind == "image" && (m.mediaId.isNotEmpty() || m.image.isNotEmpty() || m.mediaExpired)) {
        var open by remember(m.id) { mutableStateOf(false) }
        // 列表只解缩略图并缓存，避免滚动时按全尺寸重解
        var thumb by remember(m.id) { mutableStateOf<Bitmap?>(null) }
        var big by remember(m.id) { mutableStateOf<Bitmap?>(null) }
        var gone by remember(m.id) { mutableStateOf(m.mediaExpired) }
        LaunchedEffect(m.id) {
            if (m.mediaExpired) return@LaunchedEffect
            val key = "img:" + m.id
            ImageCache.get(key)?.let { thumb = it; return@LaunchedEffect }
            val b = withContext(Dispatchers.IO) {
                if (m.mediaId.isNotEmpty()) Media.bitmap(ctx, api, m.mediaId, THUMB_SIDE)
                else decodeInline(m.image, THUMB_SIDE)
            }
            if (b != null) ImageCache.put(key, b)
            thumb = b
            if (b == null) gone = true
        }
        // 点开大图时才解全尺寸
        LaunchedEffect(open) {
            if (!open || big != null || m.mediaExpired) return@LaunchedEffect
            big = withContext(Dispatchers.IO) {
                if (m.mediaId.isNotEmpty()) Media.bitmap(ctx, api, m.mediaId, BIG_SIDE)
                else decodeInline(m.image, BIG_SIDE)
            }
        }
        val gifFile = rememberGifFile(ctx, m.mediaId, thumb != null)
        val flashMod = if (flash) {
            Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
        } else {
            Modifier
        }
        Box {
            Row(rowMod, horizontalArrangement = arrangement) {
                Column(Modifier.widthIn(max = 260.dp)) {
                    m.quote?.let { QuoteBlock(it, botName) { onJumpQuote(it) } }
                    when {
                        thumb != null -> {
                            if (gifFile != null) {
                                AnimatedImage(
                                    gifFile,
                                    Modifier
                                        .widthIn(min = 120.dp, max = 240.dp)
                                        .heightIn(max = 240.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .then(flashMod)
                                        .combinedClickable(onClick = { open = true }, onLongClick = { menu = true }),
                                )
                            } else {
                                Image(
                                    bitmap = thumb!!.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .widthIn(min = 120.dp, max = 240.dp)
                                        .heightIn(max = 240.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .then(flashMod)
                                        .combinedClickable(onClick = { open = true }, onLongClick = { menu = true }),
                                )
                            }
                        }
                        // 服务端按 keepDays 清理后媒体失效
                        gone -> GoneBubble(mine)
                    }
                }
            }
            BubbleMenu(
                expanded = menu,
                onDismiss = { menu = false },
                onCopy = null,
                onQuote = if (canQuote) { { menu = false; onQuote(m) } } else null,
                onSaveImage = thumb?.let { fallback ->
                    {
                        menu = false
                        scope.launch {
                            val src = withContext(Dispatchers.IO) {
                                // 另存用全尺寸图，不用缩略图
                                if (m.mediaId.isNotEmpty()) Media.bitmap(ctx, api, m.mediaId, BIG_SIDE)
                                else decodeInline(m.image, BIG_SIDE)
                            }
                            val ok = withContext(Dispatchers.IO) { saveImage(ctx, src ?: fallback, "auralife-" + m.shortId) }
                            tip = resultTip(ok)
                        }
                    }
                },
            )
            if (tip.isNotEmpty()) {
                Text(tip, style = MaterialTheme.typography.labelSmall, color = Color.Gray, modifier = Modifier.padding(4.dp))
            }
        }
        if (open && thumb != null) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { open = false },
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xF20B0D10))
                        .clickable { open = false },
                    contentAlignment = Alignment.Center,
                ) {
                    if (gifFile != null) {
                        AnimatedImage(gifFile)
                    } else {
                        Image(
                            bitmap = (big ?: thumb)!!.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize().padding(16.dp),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        )
                    }
                }
            }
        }
        return
    }

    Row(rowMod, horizontalArrangement = arrangement) {
        val isPlaying = playingVoiceId.value == m.id
        var gone by remember(m.id) { mutableStateOf(m.mediaExpired) }
        var downloading by remember(m.id) { mutableStateOf(false) }
        var progress by remember(m.id) { mutableStateOf(0f) }
        var posSec by remember(m.id) { mutableStateOf(0) }
        // 仅当前播放消息才复位，避免清掉下一条状态
        val reset = {
            if (playingVoiceId.value == m.id) playingVoiceId.value = ""
            progress = 0f
            posSec = 0
            downloading = false
        }
        val onProgress = { cur: Int, total: Int ->
            progress = if (total > 0) (cur.toFloat() / total).coerceIn(0f, 1f) else 0f
            posSec = cur / 1000
        }
        // 语音需先下载到本地
        val onPlay = {
            when {
                isPlaying -> {
                    VoicePlayer.stop()
                    reset()
                }
                m.mediaId.isNotEmpty() -> {
                    playingVoiceId.value = m.id
                    progress = 0f
                    posSec = 0
                    scope.launch {
                        downloading = withContext(Dispatchers.IO) { Media.cached(ctx, m.mediaId) == null }
                        val f = withContext(Dispatchers.IO) { Media.fetch(ctx, api, m.mediaId) }
                        if (f == null) {
                            gone = true
                            reset()
                        } else {
                            downloading = false
                            val played = withContext(Dispatchers.IO) { VoicePlayer.playFile(f, onDone = reset, onProgress = onProgress) }
                            if (!played) reset()
                        }
                    }
                }
                m.voice.isNotEmpty() -> {
                    playingVoiceId.value = m.id
                    progress = 0f
                    posSec = 0
                    // 解码 + 落盘 + prepare 放 IO 线程，避免长语音阻塞主线程
                    scope.launch {
                        val played = withContext(Dispatchers.IO) { VoicePlayer.play(ctx, m.voice, onDone = reset, onProgress = onProgress) }
                        if (!played) reset()
                    }
                }
                else -> gone = true
            }
        }
        Column(
            Modifier
                .then(
                    if (m.kind == "voice") Modifier.widthIn(min = 130.dp, max = 260.dp)
                    else Modifier.widthIn(max = 300.dp),
                )
                .background(
                    when {
                        flash -> MaterialTheme.colorScheme.tertiaryContainer
                        mine -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    RoundedCornerShape(12.dp),
                )
                .then(
                    if (m.kind == "voice") {
                        Modifier.combinedClickable(onClick = { onPlay() }, onLongClick = { menu = true })
                    } else {
                        Modifier.combinedClickable(
                            onClick = {},
                            onLongClick = { menu = true },
                        )
                    },
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            m.quote?.let { QuoteBlock(it, botName) { onJumpQuote(it) } }
            when (m.kind) {
                "sticker" -> Text(m.caption.ifBlank { m.name.ifBlank { "[表情]" } })
                "image" -> Text(if (mine) "[图片]" else "[Ta 发来一张图]")
                "file" -> {
                    var docBusy by remember(m.id) { mutableStateOf(false) }
                    val local = downloads[m.mediaId]
                    var cachedOnDisk by remember(m.id) { mutableStateOf(false) }
                    LaunchedEffect(m.id, local) {
                        if (local != null) { cachedOnDisk = true; return@LaunchedEffect }
                        if (m.mediaId.isNotEmpty()) {
                            cachedOnDisk = withContext(Dispatchers.IO) { Media.cached(ctx, m.mediaId) != null }
                        }
                    }
                    Column {
                        Text("📎 " + m.fileName.ifBlank { "文件" } + "（" + fmtSize(m.bytes) + "）")
                        TextButton(
                            enabled = !docBusy && m.mediaId.isNotEmpty(),
                            onClick = {
                                val existing = local
                                val name = m.fileName.ifBlank { "file-" + m.shortId }
                                val mime = guessMime(m.fileName)
                                if (existing != null) {
                                    scope.launch { withContext(Dispatchers.IO) { openDoc(ctx, existing, name, mime) } }
                                } else {
                                    docBusy = true
                                    scope.launch {
                                        val f = withContext(Dispatchers.IO) {
                                            val ff = Media.fetch(ctx, api, m.mediaId)
                                            if (ff != null) openDoc(ctx, ff, name, mime)
                                            ff
                                        }
                                        docBusy = false
                                        if (f != null) downloads[m.mediaId] = f
                                        else tip = "下载失败（文件可能过期了）"
                                    }
                                }
                            },
                        ) {
                            Text(
                                when {
                                    docBusy -> "下载中…"
                                    m.mediaId.isNotEmpty() && cachedOnDisk -> "打开"
                                    else -> "下载"
                                },
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
                "voice" -> Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(6.dp))
                        VoiceBars(progress = if (isPlaying) progress else 0f, playing = isPlaying)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                gone -> "[语音已过期]"
                                downloading -> "下载中…"
                                isPlaying -> "${posSec.coerceAtLeast(0)}″ / ${m.dur}″"
                                m.dur > 0 -> "${m.dur}″"
                                else -> "语音"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    // 服务端 ASR 转写后同 id 重发，带 heard
                    if (m.heard.isNotBlank()) {
                        Text(
                            "听成了：${m.heard}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                else -> Text(m.text)
            }
            Text(
                clock.format(Date(if (m.t > 0) m.t else System.currentTimeMillis())),
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray,
                modifier = Modifier.align(Alignment.End),
            )
            if (tip.isNotEmpty()) {
                Text(tip, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            }
        }
        Box {
            BubbleMenu(
                expanded = menu,
                onDismiss = { menu = false },
                onQuote = if (canQuote) { { menu = false; onQuote(m) } } else null,
                onCopy = if (m.kind == "text") {
                    { menu = false; copyText() }
                } else null,
                onSaveImage = if (m.kind == "image") {
                    {
                        menu = false
                        scope.launch {
                            val bmp = withContext(Dispatchers.IO) {
                                if (m.mediaId.isNotEmpty()) {
                                    api.mediaBytes(m.mediaId)?.let { decodeBytes(it, BIG_SIDE) }
                                } else {
                                    decodeInline(m.image, BIG_SIDE)
                                }
                            }
                            val ok = bmp != null && withContext(Dispatchers.IO) { saveImage(ctx, bmp!!, "auralife-" + m.shortId) }
                            tip = resultTip(ok)
                        }
                    }
                } else null,
                // 收进表情库：把聊天里的图存成表情（web 同功能）
                onSticker = if (m.kind == "image") {
                    {
                        menu = false
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                val bytes = if (m.mediaId.isNotEmpty()) {
                                    api.mediaBytes(m.mediaId)
                                } else {
                                    runCatching { Base64.decode(m.image, Base64.DEFAULT) }.getOrNull()
                                }
                                bytes != null && runCatching {
                                    SettingsApi.uploadSticker(api, Base64.encodeToString(bytes, Base64.NO_WRAP), "来自聊天").optBoolean("ok")
                                }.getOrDefault(false)
                            }
                            tip = resultTip(ok)
                        }
                    }
                } else null,
                onSaveVoice = if (m.kind == "voice") {
                    {
                        menu = false
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                val f = when {
                                    m.mediaId.isNotEmpty() -> Media.fetch(ctx, api, m.mediaId)
                                    m.voice.isNotEmpty() -> writeTempWav(ctx, m.voice, m.id)
                                    else -> null
                                }
                                f != null && saveFile(ctx, f, "auralife-" + m.shortId + ".wav", "audio/wav")
                            }
                            tip = resultTip(ok)
                        }
                    }
                } else null,
            )
        }
    }
}

@Composable
internal fun FailBubble(p: Pending, onRetry: () -> Unit, onDrop: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Column(
            Modifier
                .widthIn(max = 300.dp)
                .background(
                    if (p.sent) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                    RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (p.kind == "file") {
                    Icon(
                        Icons.Outlined.AttachFile,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    if (p.kind == "file") p.name.ifBlank { p.text } else p.text,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            when {
                p.sent -> Text(
                    "已发送",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                p.sending -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("发送中…", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    }
                }
                else -> {
                    Text(
                        p.error.ifBlank { "发送失败" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row {
                        TextButton(onClick = onRetry) { Text("重试", style = MaterialTheme.typography.labelMedium) }
                        TextButton(onClick = onDrop) { Text("扔掉", style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BubbleMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onQuote: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    onSaveImage: (() -> Unit)? = null,
    onSaveVoice: (() -> Unit)? = null,
    onSticker: (() -> Unit)? = null,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (onQuote != null) DropdownMenuItem(text = { Text("引用这条") }, onClick = onQuote)
        if (onCopy != null) DropdownMenuItem(text = { Text("复制文字") }, onClick = onCopy)
        if (onSaveImage != null) DropdownMenuItem(text = { Text("保存图片") }, onClick = onSaveImage)
        if (onSticker != null) DropdownMenuItem(text = { Text("收进表情库") }, onClick = onSticker)
        if (onSaveVoice != null) DropdownMenuItem(text = { Text("保存语音") }, onClick = onSaveVoice)
        if (onQuote == null && onCopy == null && onSaveImage == null && onSaveVoice == null && onSticker == null) {
            DropdownMenuItem(text = { Text("长按没有可用操作") }, onClick = onDismiss, enabled = false)
        }
    }
}

/**
 * 气泡里的引用块：左侧竖线 + 引用人 + 快照（单行省略），点击跳到被引用的消息。
 * 显示直接用服务端返回的 quote.text；引用人 bot 显示 Ta 的名字，其余显示「你」。
 */
@Composable
internal fun QuoteBlock(q: Quote, botName: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f))
            .clickable { onClick() }
            .padding(vertical = 3.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(26.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                QuoteRules.quoteName(q, botName),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                q.text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun VoiceBars(progress: Float, playing: Boolean) {
    val lit = (progress.coerceIn(0f, 1f) * VOICE_BAR_HEIGHTS.size).toInt()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        VOICE_BAR_HEIGHTS.forEachIndexed { i, h ->
            Box(
                Modifier
                    .width(3.dp)
                    .height(h.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        if (playing && i < lit) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    ),
            )
        }
    }
}

@Composable
internal fun GoneBubble(mine: Boolean) {
    Text(
        "图片已过期",
        style = MaterialTheme.typography.bodyMedium,
        color = Color.Gray,
        modifier = Modifier
            .background(
                if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
