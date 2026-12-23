package dev.auralife.client.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.auralife.client.Version
import dev.auralife.client.data.Prefs
import dev.auralife.client.net.AuraApi
import dev.auralife.client.net.SettingsApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 与网页端设置页分组一致：模块节 / 系统 / 数据 / AuraLife（2.0.0 起含「数据」全量备份）
private val OWNER_GROUPS = listOf(
    "chat" to "聊天",
    "web" to "网页入口",
    "tts" to "语音（TTS）",
    "stt" to "听语音（STT）",
    "imagegen" to "生图",
    "stickers" to "表情库",
    "sound" to "提示音",
    "master" to "总开关",
    "model" to "模型",
    "guest" to "客人",
    "announcement" to "云公告",
    "account" to "账号",
    "logs" to "日志",
    "data" to "数据",
    "appearance" to "外观",
    "about" to "关于",
    "cache" to "本地缓存",
)

private val GUEST_GROUPS = listOf(
    "appearance" to "外观",
    "account" to "账号",
    "about" to "关于",
    "cache" to "本地缓存",
)

private val SECTION_ALIASES = mapOf(
    "voice" to "tts",
    "sticker" to "stickers",
    "history" to "chat",
    "reply" to "chat",
)

// 选择保存路径期间暂存的 zip 字节；存顶层属性，Activity 重建后回调仍能消费
private var pendingBackup: ByteArray? = null

@Composable
fun SettingsScreen(
    api: AuraApi,
    prefs: Prefs,
    onThemeChange: (String) -> Unit,
    onLogout: () -> Unit,
) {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var st by remember { mutableStateOf<JSONObject?>(null) }
    var cfg by remember { mutableStateOf<CfgState?>(null) }
    var loadErr by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    var themeKey by remember { mutableStateOf(prefs.theme) }
    var cacheBytes by remember { mutableStateOf(0L) }
    var saving by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var backingUp by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val zip = pendingBackup ?: return@rememberLauncherForActivityResult
        pendingBackup = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(zip); true } ?: false
                }.getOrDefault(false)
            }
            note = if (ok) "备份已下载" else "备份保存失败"
        }
    }

    LaunchedEffect(tick) {
        loading = true
        loadErr = null
        val sRes = withContext(Dispatchers.IO) { runCatching { SettingsApi.stateMe(api) } }
        // 读不到也保留上一次的值：离线时仍能显示账号区、退出登录
        sRes.getOrNull()?.let { st = it }
        if (sRes.isFailure) loadErr = "读不到状态：${sRes.exceptionOrNull()?.message ?: "网络异常"}"
        val role = sRes.getOrNull()?.optJSONObject("me")?.optString("role").orEmpty().ifBlank { prefs.role }
        if (role == "owner") {
            val cRes = withContext(Dispatchers.IO) { runCatching { SettingsApi.config(api) } }
            if (cRes.isSuccess) cRes.getOrNull()?.optJSONObject("config")?.let { cfg = CfgState(it) }
            if (cRes.isFailure) loadErr = "读不到设置：${cRes.exceptionOrNull()?.message ?: "网络异常"}"
        } else {
            cfg = null
        }
        cacheBytes = withContext(Dispatchers.IO) {
            File(ctx.cacheDir, "media").listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        }
        loading = false
    }

    val me = st?.optJSONObject("me")
    val role = me?.optString("role").orEmpty().ifBlank { prefs.role }
    val owner = role == "owner"

    fun save() {
        val c = cfg ?: return
        if (c.patch.length() == 0) {
            note = "无改动"
            return
        }
        scope.launch {
            saving = true
            val r = withContext(Dispatchers.IO) { runCatching { SettingsApi.patchConfig(api, c.patch) }.getOrNull() }
            saving = false
            val ok = r?.optBoolean("ok") == true
            note = if (ok) "已保存" else msgOf(r)
            if (ok) tick++
        }
    }

    fun clearCache() {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { File(ctx.cacheDir, "media").listFiles()?.forEach { it.delete() } }
            }
            cacheBytes = 0L
            note = "媒体缓存已清空"
        }
    }

    fun backup() {
        if (backingUp) return
        backingUp = true
        note = "正在生成备份…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { SettingsApi.backup(api) } }
            backingUp = false
            val pair = r.getOrNull()
            if (r.isFailure || pair == null) {
                note = "备份失败：" + (r.exceptionOrNull()?.message ?: "读不到")
                return@launch
            }
            val defaultName = pair.second.orEmpty()
                .let { Regex("filename\\*?=\"?([^\";]+)\"?").find(it)?.groupValues?.get(1) }
                ?.takeIf { it.isNotBlank() }
                ?: ("auralife-backup-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(Date()) + ".zip")
            pendingBackup = pair.first
            saveBackup.launch(defaultName)
        }
    }

    val onTheme: (String) -> Unit = {
        themeKey = it
        prefs.theme = it
        onThemeChange(it)
    }
    val backdropFitState = remember { mutableStateOf(prefs.backdropFit) }
    val onBackdropFit: (String) -> Unit = {
        prefs.backdropFit = it
        backdropFitState.value = it
    }
    val backdropShadeState = remember { mutableIntStateOf(prefs.backdropShade) }
    val onBackdropShade: (Int) -> Unit = {
        prefs.backdropShade = it
        backdropShadeState.value = it
    }
    val appearance = @Composable {
        AppearanceSection(
            themeKey,
            onTheme,
            onNote = { note = it },
            backdropFitState.value,
            onBackdropFit,
            backdropShadeState.value,
            onBackdropShade,
        )
    }

    val groups = if (owner) OWNER_GROUPS else GUEST_GROUPS
    var section by remember { mutableStateOf("chat") }
    val active = SECTION_ALIASES[section]
        ?.takeIf { groups.any { g -> g.first == it } }
        ?: section.takeIf { groups.any { g -> g.first == it } }
        ?: groups.first().first
    val c = cfg

    Column(Modifier.fillMaxSize()) {
        PageHeader("设置") {
            if (loading) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            } else if (owner && (c?.dirty ?: 0) > 0) {
                Text("${c?.dirty ?: 0} 处未保存", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
            }
            if (owner) {
                TextButton(enabled = c != null && !saving && (c?.dirty ?: 0) > 0, onClick = { save() }) {
                    Text(if (saving) "保存中…" else "保存设置", fontSize = 13.sp)
                }
            }
        }
        if (note.isNotBlank()) {
            Text(note, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 14.dp))
        }
        if (loadErr != null) {
            Text(loadErr!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 14.dp))
        }

        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier
                    .width(140.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
            ) {
                groups.forEach { (key, label) ->
                    val selected = key == active
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clickable { section = key }
                            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                    ) {
                        Text(
                            label,
                            fontSize = 14.sp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxHeight()) {
                when {
                    !owner -> LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        item {
                            when (active) {
                                "appearance" -> appearance()
                                "data" -> DataSection(false) { note = "仅主人可下载全量备份" }
                                "account" -> AccountSection(api, prefs, me, onLogout)
                                "about" -> AboutCard(prefs, st)
                                else -> CacheSection(cacheBytes) { clearCache() }
                            }
                        }
                        item { Hint("这份地址里你是访客，只能改主题、密码和本地缓存；其余设置在主人那边。") }
                    }
                    // 配置还没拉到时账号/关于/缓存/退出登录也必须可用（AND-2：离线不能卡在转圈）
                    c == null -> LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        item {
                            when (active) {
                                "account" -> AccountSection(api, prefs, me, onLogout)
                                "about" -> AboutCard(prefs, st)
                                "cache" -> CacheSection(cacheBytes) { clearCache() }
                                "appearance" -> appearance()
                                else -> Panel("设置") {
                                    if (loading) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(8.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                                    } else {
                                        Text(
                                            loadErr ?: "读不到设置：网络异常",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                        TextButton(onClick = { tick++ }) { Text("重试") }
                                    }
                                }
                            }
                        }
                        item { Hint("服务端设置暂时读不到；但账号、关于、本地缓存和退出登录不受影响。") }
                    }
                    else -> LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        item {
                            when (active) {
                                "chat" -> ChatSection(c)
                                "sound" -> SoundSection(c)
                                "master" -> MasterSection(c)
                                "appearance" -> appearance()
                                "model" -> ModelSection(api, c)
                                "tts" -> VoiceSection(api, c, onNote = { note = it })
                                "stt" -> SttSection(api, c)
                                "imagegen" -> ImageGenSection(c)
                                "stickers" -> StickerSection(api, c, onNote = { note = it })
                                "logs" -> LogsCfgSection(c)
                                "web" -> WebSection(c)
                                "announcement" -> AnnouncementSection(api, c, onNote = { note = it })
                                "guest" -> GuestSection(api, onNote = { note = it })
                                "account" -> AccountSection(api, prefs, me, onLogout)
                                "data" -> DataSection(backingUp) { backup() }
                                "about" -> AboutCard(prefs, st)
                                else -> CacheSection(cacheBytes) { clearCache() }
                            }
                        }
                    }
                }
            }
        }
    }
}

// 访客不拉 config，给空配置避免空指针
private fun placeholderCfg(): CfgState = CfgState(JSONObject())

@Composable
private fun AboutCard(prefs: Prefs, st: JSONObject?) {
    Panel("关于") {
        InfoRow("客户端版本", Version.APP)
        InfoRow("平台", "Android 客户端 · Jetpack Compose")
        InfoRow("服务端", prefs.base)
        InfoRow("服务端版本", st?.optString("version").orEmpty().ifBlank { "—" })
    }
}

@Composable
internal fun LoadingRow() {
    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
    }
}

@Composable
internal fun Err(msg: String) {
    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
