package dev.auralife.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.auralife.client.net.AuraApi
import dev.auralife.client.net.SettingsApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dayClock = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
private fun fmtT(t: Long): String = if (t > 0) dayClock.format(Date(t)) else "—"

// 与 web app.js 的 SRC_LABEL 一致
internal fun srcLabel(src: String): String = when (src) {
    "told" -> "你说过"
    "inferred" -> "我推测"
    "self_did" -> "我自己做的"
    "manual" -> "手动"
    "imagined" -> "想象的"
    else -> src.ifBlank { "?" }
}

@Composable
fun MemoryScreen(api: AuraApi) {
    var mem by remember { mutableStateOf<JSONObject?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        err = null
        val r = runCatching { withContext(Dispatchers.IO) { SettingsApi.memory(api) } }
        if (r.isSuccess) {
            val j = r.getOrNull()
            if (j?.optBoolean("ok") == false) {
                err = j.optString("reason").ifBlank { "读不到" }
            } else {
                mem = j
            }
        } else {
            err = "读不到"
        }
    }

    val stats = mem?.optJSONObject("stats")
    val tabs = listOf("事实", "事件", "联想", "衰减")

    Column(Modifier.fillMaxSize()) {
        PageHeader("记忆") {
            Text(
                "事实 ${stats?.optInt("facts", 0) ?: 0} · 事件 ${stats?.optInt("episodes", 0) ?: 0} · 联想 ${stats?.optInt("edges", 0) ?: 0}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TabStrip(tabs, tab) { tab = it }
        if (err != null) {
            Text(err!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 14.dp))
        }
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> FactsTab(mem)
                1 -> EpisodesTab(mem)
                2 -> EdgesTab(mem)
                else -> DecayTab(mem)
            }
        }
    }
}

@Composable
private fun FactsTab(mem: JSONObject?) {
    val arr = mem?.optJSONArray("facts")
    if (arr == null || arr.length() == 0) {
        EmptyHint("还没有记忆")
        return
    }
    // 被新版本取代的旧事实：web 端以 supersedes 链判定，旧行不该再当有效记忆展示为正常色
    val superseded = HashSet<String>()
    for (i in 0 until arr.length()) {
        val f = arr.optJSONObject(i) ?: continue
        val s = f.optString("supersedes")
        if (s.isNotBlank()) superseded.add(s)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
        items((0 until arr.length()).mapNotNull { arr.optJSONObject(it) }) { f ->
            val dead = (f?.optLong("invalidAt", 0) ?: 0) > 0 || superseded.contains(f?.optString("id").orEmpty())
            val arch = f?.optBoolean("archived", false) == true
            val isNew = !f?.optString("supersedes").isNullOrBlank()
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(
                    f?.optString("text").orEmpty(),
                    fontSize = 14.sp,
                    textDecoration = if (dead) TextDecoration.LineThrough else null,
                    color = if (dead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    buildString {
                        val about = f?.optString("aboutName").orEmpty()
                        if (about.isNotBlank()) append("[$about] ")
                        val tags = f?.optJSONArray("tags")
                        if (tags != null) {
                            for (i in 0 until minOf(tags.length(), 4)) append("#" + tags.optString(i) + " ")
                        }
                        append(srcLabel(f?.optString("src").orEmpty()))
                        append(" · 信度 " + (f?.optDouble("conf", 0.0)?.times(100))?.toInt() + "%")
                        if (arch) append(" · 硬档")
                        if (dead) append(" · 已失效")
                        if (isNew) append(" · 新版本")
                        val hits = f?.optInt("hits", 0) ?: 0
                        if (hits > 0) append(" · 想起过 $hits 次")
                        val t0 = f?.optLong("t0", 0) ?: 0
                        if (t0 > 0) append(" · 从 " + fmtT(t0) + " 起")
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EpisodesTab(mem: JSONObject?) {
    val arr = mem?.optJSONArray("episodes")
    if (arr == null || arr.length() == 0) {
        EmptyHint("还没有事件")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
        items((0 until arr.length()).mapNotNull { arr.optJSONObject(it) }) { e ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(
                    e.optString("summary").orEmpty().ifBlank { "（无摘要）" },
                    fontSize = 14.sp,
                )
                Text(
                    fmtT(e.optLong("t0", 0)) + " → " + fmtT(e.optLong("t1", 0)) +
                        " · 重要度 " + Math.round(e.optDouble("salience", 0.0) * 100) + "%",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EdgesTab(mem: JSONObject?) {
    val arr = mem?.optJSONArray("edges")
    if (arr == null || arr.length() == 0) {
        EmptyHint("还没有联想")
        return
    }
    val label = HashMap<String, String>()
    mem.optJSONArray("facts")?.let { fs ->
        for (i in 0 until fs.length()) {
            val o = fs.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isNotEmpty()) label[id] = o.optString("text").ifBlank { id }
        }
    }
    mem.optJSONArray("episodes")?.let { eps ->
        for (i in 0 until eps.length()) {
            val o = eps.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isNotEmpty()) label[id] = "事件：" + o.optString("summary").ifBlank { id }
        }
    }
    fun name(id: String): String = label[id] ?: id.take(8)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
        items((0 until arr.length()).mapNotNull { arr.optJSONObject(it) }) { e ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(name(e.optString("a")) + " ↔ " + name(e.optString("b")), fontSize = 13.sp)
                Text(
                    buildString {
                        append(
                            when (e.optString("kind")) {
                                "evidence" -> "证据"
                                "assoc" -> "相关"
                                else -> e.optString("kind")
                            },
                        )
                        append(" · 强度 " + Math.round(e.optDouble("w", 0.0) * 100) + "%")
                        val why = e.optString("why")
                        if (why.isNotBlank()) append(" · " + why)
                        append(" · " + fmtT(e.optLong("at", 0)))
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// 衰减可视化：数据在 /api/memory 响应的 decay 字段里，后端已算好清晰度/倒计时，这里只画。
@Composable
private fun DecayTab(mem: JSONObject?) {
    val d = mem?.optJSONObject("decay") ?: JSONObject()
    val facts = d.optJSONArray("facts") ?: org.json.JSONArray()
    val eps = d.optJSONArray("episodes") ?: org.json.JSONArray()
    val cold = d.optJSONObject("cold") ?: JSONObject()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
        item {
            Hint("记忆都会慢慢淡去，被想起就会重新清晰。这里画的，就是每晚整理时真正在跑的规律。")
            Text("事实", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        }
        if (facts.length() == 0) item { EmptyText("还没有记忆") }
        items((0 until facts.length()).toList()) { i ->
            val f = facts.optJSONObject(i) ?: return@items
            val pct = Math.round(f.optDouble("r", 0.0) * 100).toInt()
            val archived = f.optBoolean("archived", false)
            val pending = f.optBoolean("pendingForget", false)
            val hasFade = !f.isNull("fadeDays")
            val countdown = when {
                pending -> "已在遗忘线下，下次凌晨整理会淡掉（再想起就续上）"
                hasFade -> "不再被提起的话约 ${f.optLong("fadeDays", 0)} 天后" + (if (archived) "磨灭" else "模糊")
                else -> "刚想起过，还很清晰"
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(f.optString("text"), fontSize = 14.sp)
                Text(
                    (if (archived) "硬档" else "") + (if (archived) " · 烙印清晰度 " else "清晰度 ") + "$pct% · $countdown",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DecayBar(pct)
            }
        }
        item {
            Text("事件和梦", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        }
        if (eps.length() == 0) item { EmptyText("还没有事件") }
        items((0 until eps.length()).toList()) { i ->
            val e = eps.optJSONObject(i) ?: return@items
            val anchored = e.optBoolean("anchored", false)
            val keepDays = e.optInt("keepDays", 1).coerceAtLeast(1)
            val leftDays = e.optInt("leftDays", 0)
            val pct = if (anchored) 100 else Math.round(leftDays * 100.0 / keepDays).toInt().coerceIn(0, 100)
            val label = when {
                anchored -> "和记得的事连着，不会自己退场"
                leftDays <= 0 -> "已在退场边缘，下次凌晨整理收进冷箱"
                else -> "再过约 $leftDays 天没被想起就收进冷箱"
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(e.optString("summary").ifBlank { "（无摘要）" }, fontSize = 14.sp)
                Text(fmtT(e.optLong("t0", 0)) + " · " + label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                DecayBar(pct)
            }
        }
        item {
            Text("冷箱", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            val rows = cold.optInt("rows", 0)
            val shards = cold.optJSONArray("shards")
            val coldLine = if (rows > 0 && shards != null) {
                val list = (0 until shards.length()).joinToString("、") { idx ->
                    val s = shards.optJSONObject(idx) ?: return@joinToString ""
                    s.optString("file") + "（" + s.optInt("rows", 0) + " 行）"
                }
                "已收进 $rows 行退场的记忆：$list。"
            } else {
                "还是空的——退场的旧事、旧梦和被取代的旧想法都会收在这里。"
            }
            Text(coldLine, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
        }
    }
}

@Composable
private fun DecayBar(pct: Int) {
    val color = when {
        pct >= 60 -> MaterialTheme.colorScheme.primary
        pct >= 25 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        else -> Color(0xFFD08770)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = 5.dp)
            .height(6.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.RoundedCornerShape(999.dp)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(pct.coerceIn(1, 100) / 100f)
                .fillMaxHeight()
                .background(color, androidx.compose.foundation.shape.RoundedCornerShape(999.dp)),
        )
    }
}

@Composable
private fun EmptyHint(text: String) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Normal)
    }
}
