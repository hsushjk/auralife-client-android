package dev.auralife.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.auralife.client.net.AuraApi
import dev.auralife.client.net.Live
import dev.auralife.client.net.SettingsApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun SpaceScreen(api: AuraApi, owner: Boolean = false, subject: String = "") {
    var tick by remember { mutableStateOf(0) }
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(tick) {
        err = null
        val r = runCatching { withContext(Dispatchers.IO) { SettingsApi.diary(api) } }
        if (r.isSuccess) {
            val j = r.getOrNull()
            if (j?.optBoolean("ok") == false) err = j.optString("reason").ifBlank { "读不到" } else data = j
        } else {
            err = "读不到"
        }
    }

    // 空间有新动态时原地刷新：azone 事件由 Live 在 UI 线程递增序号，避免 SSE 线程直接写 Compose
    LaunchedEffect(Live.azoneSeq) {
        if (Live.azoneSeq > 0) tick++
    }

    val entries = (data?.opt("entries") as? JSONArray ?: JSONArray())
    val stats = data?.optJSONObject("stats") ?: JSONObject()

    Column(Modifier.fillMaxSize()) {
        PageHeader("空间") {
            val total = stats.optInt("total", entries.length())
            val today = stats.optInt("today", 0)
            Text("共 $total 篇 · 今天 $today 篇", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Note(note)
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(12.dp),
        ) {
            if (err != null) item { Text(err!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (data != null && entries.length() == 0) item { EmptyText("还没有记录。") }
            items((0 until entries.length()).toList()) { i ->
                val e = entries.optJSONObject(i) ?: return@items
                EntryCard(
                    api = api,
                    entry = e,
                    owner = owner,
                    subject = subject,
                    onChanged = { tick++ },
                    onNote = { note = it },
                )
            }
        }
    }
}

@Composable
private fun EntryCard(
    api: AuraApi,
    entry: JSONObject,
    owner: Boolean,
    subject: String,
    onChanged: () -> Unit,
    onNote: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val id = entry.optString("id")
    val comments = entry.opt("comments") as? JSONArray ?: JSONArray()
    val drafts = remember { mutableStateMapOf<String, String>() }
    var busy by remember { mutableStateOf(false) }

    fun sendComment() {
        val text = drafts[id].orEmpty().trim()
        if (text.isEmpty() || busy) return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { SettingsApi.diaryComment(api, id, text) }.getOrNull() }
            busy = false
            if (r?.optBoolean("ok") == true) {
                drafts[id] = ""
                onChanged()
            } else {
                onNote(r?.optString("reason").orEmpty().ifBlank { r?.optString("message").orEmpty() }.ifBlank { "留言失败" })
            }
        }
    }

    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(fmtWhen(entry.optLong("at")), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (entry.optString("visibility", "all") == "self") {
                Text("  仅主人可见", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(entry.optString("text"), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(8.dp))
        if (comments.length() == 0) {
            EmptyText("还没有留言")
        } else {
            for (ci in 0 until comments.length()) {
                val c = comments.optJSONObject(ci) ?: continue
                CommentRow(
                    api = api,
                    comment = c,
                    entryId = id,
                    replyId = "",
                    commentId = c.optString("id"),
                    owner = owner,
                    subject = subject,
                    indent = 0,
                    onChanged = onChanged,
                    onNote = onNote,
                )
                val replies = c.opt("replies") as? JSONArray ?: JSONArray()
                for (ri in 0 until replies.length()) {
                    val rep = replies.optJSONObject(ri) ?: continue
                    CommentRow(
                        api = api,
                        comment = rep,
                        entryId = id,
                        replyId = rep.optString("id"),
                        commentId = c.optString("id"),
                        owner = owner,
                        subject = subject,
                        indent = 1,
                        onChanged = onChanged,
                        onNote = onNote,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = drafts[id].orEmpty(),
                onValueChange = { drafts[id] = it },
                placeholder = { Text("说点什么…", fontSize = 13.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { sendComment() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { sendComment() }, enabled = !busy) { Text("评论", fontSize = 13.sp) }
        }
    }
}

@Composable
private fun CommentRow(
    api: AuraApi,
    comment: JSONObject,
    entryId: String,
    replyId: String,
    commentId: String = "",
    owner: Boolean,
    subject: String,
    indent: Int,
    onChanged: () -> Unit,
    onNote: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val from = comment.optString("from")
    val mine = subject.isNotBlank() && from == subject
    var replying by remember { mutableStateOf(false) }
    var replyText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun sendReply() {
        val text = replyText.trim()
        if (text.isEmpty() || busy) return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { SettingsApi.diaryReply(api, entryId, commentId, text) }.getOrNull() }
            busy = false
            if (r?.optBoolean("ok") == true) {
                replyText = ""
                replying = false
                onChanged()
            } else {
                onNote(r?.optString("reason").orEmpty().ifBlank { r?.optString("message").orEmpty() }.ifBlank { "回复失败" })
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(start = if (indent > 0) 20.dp else 0.dp, top = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                comment.optString("name").ifBlank { from },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(" ${comment.optString("text")}", fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("  " + fmtStamp(comment.optLong("at")), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (indent == 0) {
                IconButton(onClick = { replying = !replying }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.Reply, contentDescription = "回复")
                }
            }
        }
        if (replying) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = replyText,
                    onValueChange = { replyText = it },
                    placeholder = { Text("回复…", fontSize = 13.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { sendReply() }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Button(onClick = { sendReply() }, enabled = !busy) { Text("回复", fontSize = 13.sp) }
            }
        }
    }
}

private val LIFE_TABS = listOf("总览", "闹钟", "内分泌", "身体", "执念", "人格", "器官")

// 与后端 src/life/chemistry.js 的 CHEM 一致（基线 / 半衰期，单位分钟）
private data class ChemMeta(val label: String, val baseline: Double, val halfLifeMin: Int, val note: String)

private val CHEM_META = listOf(
    "dopamine" to ChemMeta("多巴胺", 50.0, 25, "开心、奖励、做成事会涨；相位性尖峰，兴头半小时左右"),
    "cortisol" to ChemMeta("皮质醇", 20.0, 90, "压力、受挫、被怼会涨"),
    "serotonin" to ChemMeta("血清素", 50.0, 180, "安全感；被感谢被依赖会涨，皮质醇长期偏高会把它拖低"),
)

// 与后端 wishTension 一致：base + 每小时·rate − relief，clamp 0~100
private fun wishTension(w: JSONObject, now: Long = System.currentTimeMillis()): Int {
    if (w.optString("status", "open") != "open") return 0
    val created = w.optLong("createdAt", now).takeIf { it > 0 } ?: now
    val ageH = maxOf(0.0, (now - created) / 3600_000.0)
    val base = if (w.has("baseTension") && !w.isNull("baseTension")) w.optDouble("baseTension", 80.0) else 80.0
    val rate = if (w.has("tensionRate") && !w.isNull("tensionRate")) w.optDouble("tensionRate", 5.0) else 5.0
    val relief = if (w.has("relief") && !w.isNull("relief")) w.optDouble("relief", 0.0) else 0.0
    return Math.round(base + ageH * rate - relief).toInt().coerceIn(0, 100)
}

@Composable
fun MoodScreen(api: AuraApi, owner: Boolean = false) {
    var life by remember { mutableStateOf<JSONObject?>(null) }
    var organs by remember { mutableStateOf<JSONArray?>(null) }
    var wishes by remember { mutableStateOf<JSONArray?>(null) }
    var cfg by remember { mutableStateOf<JSONObject?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(0) }
    var tick by remember { mutableStateOf(0) }
    var organDetail by remember { mutableStateOf<JSONObject?>(null) }
    // 正在编辑设置的器官 id（null=不显示）
    var orgSettingsFor by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(tab, tick) {
        err = null
        val c = runCatching { withContext(Dispatchers.IO) { SettingsApi.config(api) } }.getOrNull()
        val cj = c?.optJSONObject("config")
        if (c?.optBoolean("ok") != false) cfg = cj
        when (tab) {
            4 -> {
                val w = runCatching { withContext(Dispatchers.IO) { SettingsApi.wishes(api) } }.getOrNull()
                if (w?.optBoolean("ok") == false) err = w.optString("reason").ifBlank { "读不到" } else wishes = w?.optJSONArray("wishes") ?: JSONArray()
            }
            6 -> {
                val o = runCatching { withContext(Dispatchers.IO) { SettingsApi.organs(api) } }.getOrNull()
                if (o?.optBoolean("ok") == false) err = o.optString("reason").ifBlank { "读不到" } else organs = (o?.opt("organs") as? JSONArray) ?: (o?.opt("list") as? JSONArray) ?: JSONArray()
            }
            else -> {
                val m = runCatching { withContext(Dispatchers.IO) { SettingsApi.life(api) } }
                val lj = m.getOrNull()
                if (m.isFailure) err = "读不到"
                else if (lj?.optBoolean("ok") == false) err = lj.optString("reason").ifBlank { "读不到" }
                else {
                    life = lj
                    val o = runCatching { withContext(Dispatchers.IO) { SettingsApi.organs(api) } }.getOrNull()
                    if (o?.optBoolean("ok") == true) organs = o.optJSONArray("organs") ?: JSONArray()
                }
            }
        }
    }

    // 总览/器官页每 8 秒刷新一次，Ta 长出新器官或状态变化能立刻看到（与 web life.js 的轮询一致）
    LaunchedEffect(tab) {
        if (tab != 0 && tab != 6) return@LaunchedEffect
        while (true) {
            delay(8_000)
            tick++
        }
    }

    val chem = life?.optJSONObject("chemistry") ?: JSONObject()
    val dop = chem.optDouble("dopamine", 50.0)
    val cor = chem.optDouble("cortisol", 20.0)
    val ser = chem.optDouble("serotonin", 50.0)
    val hist = chem.optJSONArray("history") ?: JSONArray()
    val energy = life?.optJSONObject("energy") ?: JSONObject()
    val alarms = life?.optJSONArray("alarms") ?: JSONArray()
    val idn = life?.optJSONObject("identity") ?: JSONObject()
    val self = life?.optJSONObject("self") ?: JSONObject()
    val mdl = life?.optJSONObject("model")
    val ctx = life?.optJSONObject("context") ?: JSONObject()
    val drive = life?.optJSONObject("drive") ?: JSONObject()
    val boot = life?.optJSONObject("boot") ?: JSONObject()
    val rhythm = drive.optJSONObject("rhythm") ?: JSONObject()
    val assess = drive.optJSONObject("lastAssess")
    val persona = life?.optJSONObject("persona")
    val selfCount =
        (self.optJSONArray("traits")?.length() ?: 0) + (self.optJSONArray("values")?.length() ?: 0) + (self.optJSONArray("boundaries")?.length() ?: 0)
    val wishList = life?.optJSONArray("wishes") ?: JSONArray()
    val openWishes = (0 until wishList.length()).count {
        wishList.optJSONObject(it)?.optString("status", "open") == "open"
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("生命") { }
        TabStrip(LIFE_TABS, tab) { tab = it }
        if (err != null) {
            Text(err!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp))
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(12.dp),
        ) {
            when (tab) {
                0 -> item {
                    val organCount = organs?.let { arr ->
                        (0 until arr.length()).count { arr.optJSONObject(it)?.optString("status") == "active" }
                    } ?: 0
                    val urge = assess?.optInt("urge", 0)
                    Panel("总览") {
                        val cells = listOf(
                            "内分泌" to "${fmt1(dop)} / ${fmt1(cor)} / ${fmt1(ser)}",
                            "冲动（想找你的动力）" to (if (assess != null) "$urge / 100" else "—"),
                            "执念" to "$openWishes 件惦记着",
                            "自我" to "$selfCount 条 · v${self.optInt("version", 0)}",
                            "器官" to "$organCount 个",
                            "当前作息" to rhythm.optString("quietFrom", "02:00") + "-" + rhythm.optString("quietTo", "07:00") + "（睡眠时段）",
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (row in cells.chunked(3)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (c in row) {
                                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(c.second, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                            Text(c.first, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Panel("现在") {
                        val at = boot.optLong("at", 0)
                        InfoLine("总开关", if (cfg?.optBoolean("enabled", true) != false) "开" else "关")
                        InfoLine("Ta 认为 Ta 是", idn.optString("name").ifBlank { cfg?.optString("botName").orEmpty() }.ifBlank { "AuraLife" })
                        InfoLine("Ta 认为你是", idn.optString("ownerName").ifBlank { cfg?.optString("ownerName").orEmpty() }.ifBlank { "主人" })
                        InfoLine("主动搭话", if (cfg?.optJSONObject("drive")?.optBoolean("enabled", true) != false) "开" else "关")
                        InfoLine(
                            "模型",
                            if (mdl == null || (mdl.optString("provider").isBlank() && mdl.optString("model").isBlank())) "默认"
                            else mdl.optString("model") + (if (mdl.optString("provider").isNotBlank()) " @" + mdl.optString("provider") else "") +
                                " · 思考：" + mdl.optString("reasoningEffort", "low"),
                        )
                        InfoLine("AuraLife 启动时间", if (at > 0) fmtStamp(at) + " 加载" else "—")
                        InfoLine(
                            "上下文",
                            if (ctx.length() > 0) fmt1(ctx.optDouble("ratio", 0.0)) + "%（估算 " + ctx.optLong("tokens", 0) + "/" + ctx.optLong("window", 0) + "）" else "—",
                        )
                    }
                }
                1 -> item {
                    Panel("闹钟") {
                        if (alarms.length() == 0) {
                            EmptyText("Ta 还没给自己设闹钟")
                        } else {
                            val all = (0 until alarms.length()).mapNotNull { alarms.optJSONObject(it) }.sortedBy { it.optLong("at", 0) }
                            val pending = all.filter { !it.optBoolean("fired", false) }
                            val fired = all.filter { it.optBoolean("fired", false) }
                            if (pending.isEmpty()) EmptyText("Ta 还没给自己设闹钟")
                            pending.forEach { a ->
                                InfoLine(fmtStamp(a.optLong("at", 0)), a.optString("reason").ifBlank { "（没写原因）" }.take(60))
                            }
                            fired.forEach { a ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    Text(fmtStamp(a.optLong("at", 0)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.width(8.dp))
                                    Text(a.optString("reason").ifBlank { "（没写原因）" }.take(60) + "（已响过）", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                2 -> item {
                    Panel("内分泌") {
                        CHEM_META.forEach { (k, m) ->
                            InfoLine(m.label, fmt1(chem.optDouble(k, m.baseline)))
                        }
                        Text("会推它的事", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                        CHEM_META.forEach { (_, m) ->
                            Text(m.label + "（基线 ${m.baseline.toInt()} · 半衰期 ${m.halfLifeMin} 分钟）", fontSize = 12.sp)
                            Text(m.note, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("激素变化记录", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                        if (hist.length() == 0) EmptyText("还没有变化记录。")
                        else for (i in 0 until minOf(hist.length(), 20)) {
                            val h = hist.optJSONObject(i) ?: continue
                            val parts = ArrayList<String>()
                            val d = h.optDouble("dopamine", 0.0)
                            val c = h.optDouble("cortisol", 0.0)
                            val s = h.optDouble("serotonin", 0.0)
                            if (d != 0.0) parts.add("多巴胺 " + (if (d > 0) "↑" + fmt1(d) else "↓" + fmt1(-d)))
                            if (c != 0.0) parts.add("皮质醇 " + (if (c > 0) "↑" + fmt1(c) else "↓" + fmt1(-c)))
                            if (s != 0.0) parts.add("血清素 " + (if (s > 0) "↑" + fmt1(s) else "↓" + fmt1(-s)))
                            val reason = h.optString("reason")
                            val head = if (parts.isEmpty()) "— " + reason.ifBlank { "（没写原因）" }
                            else parts.joinToString(" · ") + if (reason.isNotBlank()) " — " + reason else ""
                            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text(head, fontSize = 12.sp)
                                Text(fmtStamp(h.optLong("at", 0)), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                3 -> item {
                    Panel("冲动（主动找你的动力）") {
                        val a = assess
                        Text(
                            if (a != null) "${a.optInt("urge", 0)} / 100" else "— / 100",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        val threshold = drive.optInt("threshold", 55)
                        Hint("想不想找你，由 Ta 自己评估——以挂念着的事、心情、内分泌、你多久没来计算。冲动过 $threshold 且醒着，Ta 就会主动开口" +
                            if (a?.optBoolean("quiet", false) == true) "（此刻在 Ta 自己的睡眠时段，不会醒）" else "" + "。")
                        Hint(
                            if (a != null) "最近一次自我评估 ${fmtStamp(a.optLong("at", 0))}：" + (if (a.optBoolean("awake", false)) "醒着" else "在睡") +
                                "，想找你的冲动 ${a.optInt("urge", 0)}/100" + (if (a.optString("topic").isNotBlank()) "，想聊「${a.optString("topic")}」" else "") + "。"
                            else "Ta 还没做过自我评估（闲置超过 20 分钟才会评估一次）。",
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Panel("作息") {
                        InfoLine("睡眠时段", rhythm.optString("quietFrom", "02:00") + " - " + rhythm.optString("quietTo", "07:00"))
                        Hint("Ta 自己会随生活节奏调。")
                    }
                }
                4 -> item {
                    Panel("惦记着") {
                        val list = wishes ?: JSONArray()
                        if (list.length() == 0) EmptyText("心里还没有惦记的事。")
                        else for (i in 0 until list.length()) {
                            val w = list.optJSONObject(i) ?: continue
                            val open = w.optString("status", "open") == "open"
                            val usedAt = w.optLong("lastUsedAt", 0)
                            val used = if (usedAt > 0) "上次拿来当由头 " + fmtStamp(usedAt) else "还没拿来当过由头"
                            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(w.optString("text"), fontSize = 13.sp, color = if (open) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    if (open) "惦记中 · 想念 ${wishTension(w)}/100 · $used"
                                    else "已了结" + (if (w.optString("closedBy").isNotBlank()) " · " + w.optString("closedBy") else ""),
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                5 -> {
                    item {
                        Panel("现在的人格") {
                            InfoLine("Ta 认为 Ta 是", idn.optString("name").ifBlank { cfg?.optString("botName").orEmpty() }.ifBlank { "AuraLife" })
                            InfoLine("Ta 认为你是", idn.optString("ownerName").ifBlank { cfg?.optString("ownerName").orEmpty() }.ifBlank { "主人" })
                            val upd = idn.optLong("updatedAt", 0)
                            InfoLine("版本", if (upd > 0) "Ta 自己改的 · " + fmtStamp(upd) else "Ta 还没改过人格（出厂种子在用）")
                            val body = idn.optString("body")
                            val seed = idn.optString("seedBody").ifBlank { persona?.optString("body").orEmpty() }
                            if (body.isNotBlank()) {
                                Hint("底色（Ta 自己定的）")
                                Text(body, fontSize = 13.sp)
                            } else if (seed.isNotBlank()) {
                                val pn = persona?.optString("name").orEmpty()
                                Hint("底色（出厂种子" + (if (pn.isNotBlank()) " · $pn" else "") + "，Ta 还没自己改）")
                                Text(seed, fontSize = 13.sp)
                            } else {
                                Hint("出厂没写底色——Ta 的人格全看 Ta 自己长。")
                            }
                        }
                    }
                    item {
                        Panel("形象") {
                            Hint("头像只能由 Ta 自己换，这里只展示。")
                        }
                    }
                    item {
                        Panel("Ta 自己认定的") {
                            Hint(
                                if (self.optLong("updatedAt", 0) > 0) "上次长出新认识：" + fmtStamp(self.optLong("updatedAt", 0))
                                else "还没长出新认识",
                            )
                            listOf("性格" to "traits", "看重" to "values", "底线" to "boundaries").forEach { (label, field) ->
                                val arr = self.optJSONArray(field) ?: JSONArray()
                                Text("$label（${arr.length()}）", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                                if (arr.length() == 0) {
                                    EmptyText("还没有。")
                                } else {
                                    for (i in 0 until arr.length()) {
                                        val e = arr.optJSONObject(i) ?: continue
                                        val conf = Math.round(e.optDouble("conf", 0.0) * 100)
                                        InfoLine(e.optString("label").ifBlank { "（没标签）" }, "信度 $conf% · " + srcLabel(e.optString("src")))
                                    }
                                }
                            }
                            Hint("每天重放记忆时 Ta 从自己的经历里长出来。长出来的可以覆盖底色。")
                        }
                    }
                }
                else -> item {
                    val list = organs ?: JSONArray()
                    val tripped = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.filter { it.optString("status") == "tripped" }
                    val builtin = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.filter { it.optString("status") != "tripped" && it.optString("source") != "self-made" }
                    val selfMade = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.filter { it.optString("status") != "tripped" && it.optString("source") == "self-made" }

                    if (tripped.isNotEmpty()) {
                        Panel("熔断停用（${tripped.size}）") {
                            tripped.forEach { o -> OrganRow(o, "连续出错被自动停用（保护性熔断）", onClick = { organDetail = o }) }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Panel("出厂自带（${builtin.size}）") {
                        if (builtin.isEmpty()) EmptyText("还没有。")
                        builtin.forEach { o ->
                            OrganRow(o, o.optString("description"), { organDetail = o }, o.optJSONArray("capabilities"))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Panel("Ta 自己长的（${selfMade.size}）") {
                        if (selfMade.isEmpty()) EmptyText("还没有。")
                        selfMade.forEach { o ->
                            OrganRow(o, o.optString("description"), { organDetail = o }, o.optJSONArray("capabilities"))
                            val settings = o.optJSONArray("settings")
                            if (settings != null && settings.length() > 0) {
                                TextButton(onClick = { orgSettingsFor = o.optString("id") }) {
                                    Text("设置（${settings.length()} 项）", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    organDetail?.let { o -> OrganDetailDialog(o, onClose = { organDetail = null }) }
    orgSettingsFor?.let { id -> OrganSettingsDialog(api, id, onClose = { orgSettingsFor = null }) }
}

@Composable
private fun OrganRow(o: JSONObject, desc: String, onClick: () -> Unit, caps: JSONArray? = null) {
    Column(Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(o.optString("name").ifBlank { o.optString("id") }, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(o.optString("id"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (desc.isNotBlank()) Text(desc, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (caps != null && caps.length() > 0) {
            Text(
                (0 until caps.length()).joinToString(" · ") { idx ->
                    val c = caps.optJSONObject(idx)
                    if (c == null) "" else c.optString("name").ifBlank { c.optString("id") }
                },
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Text(
            value,
            fontSize = 12.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(max = 230.dp),
        )
    }
}

@Composable
private fun OrganSettingsDialog(api: AuraApi, orgId: String, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var schema by remember { mutableStateOf<JSONArray?>(null) }
    var values by remember { mutableStateOf(JSONObject()) }
    var loadErr by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // key → 本地输入（字符串或布尔），提交时按 schema 类型转换
    val inputs = remember { mutableStateMapOf<String, Any>() }

    LaunchedEffect(orgId) {
        val r = runCatching { withContext(Dispatchers.IO) { SettingsApi.organsSettings(api, orgId) } }.getOrNull()
        if (r?.optBoolean("ok") == true) {
            val sch = r.optJSONArray("schema") ?: JSONArray()
            val vals = r.optJSONObject("values") ?: JSONObject()
            schema = sch
            values = vals
            for (i in 0 until sch.length()) {
                val s = sch.optJSONObject(i) ?: continue
                val key = s.optString("key")
                if (key.isBlank()) continue
                val v = when {
                    vals.has(key) && !vals.isNull(key) -> vals.opt(key)
                    s.has("default") && !s.isNull("default") -> s.opt("default")
                    s.optString("type") == "boolean" -> false
                    else -> ""
                }
                inputs[key] = when (s.optString("type")) {
                    "boolean" -> v as? Boolean ?: false
                    else -> v?.toString() ?: ""
                }
            }
        } else {
            loadErr = r?.optString("reason").orEmpty().ifBlank { r?.optString("message").orEmpty() }.ifBlank { "读不到" }
        }
    }

    fun save() {
        val sch = schema ?: return
        val out = JSONObject()
        for (i in 0 until sch.length()) {
            val s = sch.optJSONObject(i) ?: continue
            val key = s.optString("key")
            if (key.isBlank()) continue
            val v = inputs[key]
            when (s.optString("type")) {
                "boolean" -> out.put(key, v as? Boolean ?: false)
                "number" -> out.put(key, (v as? String)?.toDoubleOrNull() ?: 0.0)
                else -> out.put(key, (v as? String ?: v?.toString() ?: "").take(200))
            }
        }
        scope.launch {
            busy = true
            val r = withContext(Dispatchers.IO) { runCatching { SettingsApi.saveOrganSettings(api, orgId, out) }.getOrNull() }
            busy = false
            if (r?.optBoolean("ok") == true) note = "已保存" else note = r?.optString("reason").orEmpty().ifBlank { r?.optString("message").orEmpty() }.ifBlank { "保存失败" }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("器官设置", style = MaterialTheme.typography.titleMedium)
                        Text(orgId, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onClose) { Text("关闭") }
                }
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(top = 8.dp)) {
                    item {
                        if (loadErr.isNotBlank()) {
                            Text(loadErr, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                        } else if (schema == null) {
                            LoadingRow()
                        } else if (schema!!.length() == 0) {
                            Text("这个器官没有声明设置项。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text("Ta 的器官代码会用这些值。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    val sch = schema
                    if (sch != null) {
                        items((0 until sch.length()).toList()) { i ->
                            val s = sch.optJSONObject(i) ?: return@items
                            val key = s.optString("key")
                            val label = s.optString("label").ifBlank { key }
                            if (s.optString("type") == "boolean") {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(label, fontSize = 13.sp)
                                        Text(key, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(
                                        checked = inputs[key] as? Boolean ?: false,
                                        onCheckedChange = { inputs[key] = it },
                                    )
                                }
                            } else {
                                val v = inputs[key] as? String ?: ""
                                OutlinedTextField(
                                    value = v,
                                    onValueChange = { inputs[key] = it },
                                    label = { Text(label) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = if (s.optString("type") == "number") KeyboardType.Decimal else KeyboardType.Text,
                                    ),
                                    supportingText = { Text(key, fontSize = 10.sp) },
                                )
                            }
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { save() }, enabled = !busy && schema != null) { Text(if (busy) "保存中…" else "保存") }
                            Spacer(Modifier.width(10.dp))
                            if (note.isNotBlank()) Text(note, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrganDetailDialog(o: JSONObject, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(o.optString("name").ifBlank { o.optString("id") }, style = MaterialTheme.typography.titleMedium)
                        Text(o.optString("id"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onClose) { Text("关闭") }
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(top = 8.dp),
                ) {
                    item {
                        Panel("状态") {
                            val tripped = o.optString("status") == "tripped"
                            InfoLine("状态", if (tripped) "停用（连续出错被自动熔断）" else "运行中")
                            InfoLine("来源", if (o.optString("source") == "self-made") "Ta 自己写的" else "出厂自带")
                        }
                    }
                    item {
                        Panel("描述") {
                            Text(o.optString("description").ifBlank { "（没有描述）" }, fontSize = 13.sp)
                        }
                    }
                    item {
                        Panel("能力") {
                            val caps = o.optJSONArray("capabilities") ?: JSONArray()
                            if (caps.length() == 0) EmptyText("（没有声明能力）")
                            else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (i in 0 until caps.length()) {
                                    val c = caps.optJSONObject(i) ?: continue
                                    Text(
                                        c.optString("name").ifBlank { c.optString("id") },
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                    item {
                        Panel("工具") {
                            val tools = o.optJSONArray("toolDefs") ?: JSONArray()
                            val caps = o.optJSONArray("capabilities") ?: JSONArray()
                            when {
                                tools.length() > 0 -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for (i in 0 until tools.length()) {
                                        val t = tools.optJSONObject(i) ?: continue
                                        Column {
                                            Text(t.optString("name"), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                            val params = t.optJSONObject("params") ?: t.optJSONObject("parameters")
                                            if (params != null) {
                                                Text(
                                                    params.toString(2),
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            } else if (t.optString("description").isNotBlank()) {
                                                Text(t.optString("description"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                                caps.length() > 0 -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for (i in 0 until caps.length()) {
                                        val c = caps.optJSONObject(i) ?: continue
                                        Column {
                                            Text(c.optString("name").ifBlank { c.optString("id") }, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                            if (c.optString("description").isNotBlank()) {
                                                Text(c.optString("description"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                                else -> EmptyText("这个器官没有注册工具。")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun fmt1(v: Double): String = String.format(java.util.Locale.CHINA, "%.1f", v)
