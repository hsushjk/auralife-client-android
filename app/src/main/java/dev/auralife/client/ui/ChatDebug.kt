package dev.auralife.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.auralife.client.net.AuraApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// 危险动作两击确认的回退窗口
private const val CONFIRM_RESET_MS = 3000L

private const val OUT_MAX = 4000

private data class DebugAction(
    val key: String,
    val label: String,
    val module: String,
    val action: String,
    val def: String = "{}",
    val burn: Boolean = false,
    val danger: Boolean = false,
)

// 动作表对齐 web 调试面板（public/app.js ACTS + 三个 test 按钮）；
// 服务端 2.0.0 已移除 energy 器官，旧「体力」组不再提供
private val debugGroups: List<Pair<String, List<DebugAction>>> = listOf(
    "记忆" to listOf(
        DebugAction("mem-list", "列事实", "memory", "list"),
        DebugAction("mem-seed", "种入测试事实", "memory", "seed", """{"facts":[{"text":"测试事实：主人最近喜欢喝热水","conf":0.7,"tags":["debug"]}]}"""),
        DebugAction("mem-forget", "忘掉一条（给 id）", "memory", "forget", """{"id":""}"""),
        DebugAction("mem-consolidate", "整理对话（调模型）", "memory", "consolidate", burn = true),
        DebugAction("mem-replay", "记忆重放（调模型）", "memory", "replay", burn = true),
        DebugAction("mem-clear", "清空（危险）", "memory", "clear", danger = true),
    ),
    "内分泌" to listOf(
        DebugAction("chem-set", "设置", "chemistry", "set", """{"dopamine":50,"reason":"debug"}"""),
        DebugAction("chem-reset", "重置", "chemistry", "reset"),
        DebugAction("chem-event", "事件", "chemistry", "event", """{"dopamine":5}"""),
    ),
    "执念" to listOf(
        DebugAction("wish-list", "列执念", "wishes", "list"),
        DebugAction("wish-add", "加一条", "wishes", "add", """{"text":"debug 执念"}"""),
        DebugAction("wish-resolve", "了结一条", "wishes", "resolve", "{}"),
        DebugAction("wish-clear", "清空执念（危险）", "wishes", "clear", danger = true),
    ),
    "自我" to listOf(
        DebugAction("self-list", "列自我", "self", "list"),
        DebugAction("self-set", "设置", "self", "set", """{"field":"traits","entries":[{"label":"debug","conf":0.6,"src":"manual"}]}"""),
        DebugAction("self-remove", "移除一条", "self", "remove", """{"field":"traits","label":""}"""),
        DebugAction("self-reset", "重置", "self", "reset"),
    ),
    "身份" to listOf(
        DebugAction("idn-set", "设置", "identity", "set", """{"name":"","ownerName":"","body":""}"""),
        DebugAction("idn-reset", "重置", "identity", "reset"),
    ),
    "闹钟" to listOf(
        DebugAction("alarm-list", "列闹钟", "alarm", "list"),
        DebugAction("alarm-set", "设闹钟", "alarm", "set", """{"in_minutes":1,"reason":"debug 闹钟"}"""),
        DebugAction("alarm-cancel", "取消一个", "alarm", "cancel", """{"id":""}"""),
        DebugAction("alarm-clear", "清空闹钟（危险）", "alarm", "clear", danger = true),
    ),
    "聊天" to listOf(
        DebugAction("chat-inject", "注入消息", "chat", "inject", """{"who":"user","text":"debug 假消息"}"""),
        DebugAction("chat-prune", "裁剪记录（危险）", "chat", "prune", danger = true),
    ),
    "跑一轮" to listOf(
        DebugAction("run-drive", "叫 Ta 一次（调模型）", "", "drive", burn = true),
        DebugAction("run-diary", "让 Ta 写日记（调模型）", "", "diary", burn = true),
        DebugAction("run-social", "跑一轮社交（调模型）", "", "social", burn = true),
    ),
)

@Composable
internal fun DebugDialog(api: AuraApi, onClose: () -> Unit) {
    var out by remember { mutableStateOf("（操作结果会显示在这里）") }
    var busy by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var confirmKey by remember { mutableStateOf<String?>(null) }
    var body by remember { mutableStateOf("{}") }
    val scope = rememberCoroutineScope()

    fun execute(a: DebugAction) {
        if (busy) return
        val parsed = runCatching { JSONObject(body) }.getOrNull()
        if (parsed == null) {
            out = "参数不是合法 JSON，改好再执行"
            return
        }
        // 这些动作必须带定位参数，空参数只会得到「要给 id/label」「没找到」这类报错
        val required = when (a.key) {
            "mem-forget" -> listOf("id")
            "wish-resolve" -> listOf("id", "text")
            "self-remove" -> listOf("label")
            "alarm-cancel" -> listOf("id")
            else -> emptyList()
        }
        if (required.isNotEmpty() && required.none { parsed.optString(it).isNotBlank() }) {
            out = "先填参数：${required.joinToString(" 或 ")} 至少填一个"
            return
        }
        busy = true
        scope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    if (a.module.isEmpty()) {
                        parsed.put("what", a.action)
                        api.call("api/test", parsed, "POST")
                    } else {
                        parsed.put("module", a.module).put("action", a.action)
                        api.call("api/debug", parsed, "POST")
                    }
                }
            }.getOrNull()
            busy = false
            out = (r ?: JSONObject()).toString(2).take(OUT_MAX)
        }
    }

    fun onClick(a: DebugAction) {
        when {
            a.danger -> {
                // 危险动作两击确认，超时自动回退
                if (confirmKey == a.key) {
                    confirmKey = null
                    body = a.def
                    execute(a)
                } else {
                    confirmKey = a.key
                    scope.launch {
                        delay(CONFIRM_RESET_MS)
                        if (confirmKey == a.key) confirmKey = null
                    }
                }
            }
            expanded == a.key -> expanded = null
            else -> {
                expanded = a.key
                body = a.def
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("调试面板", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("关闭") }
                }
                Text(
                    "只有标「（调模型）」的动作会消耗模型额度",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    debugGroups.forEach { (title, actions) ->
                        Text(
                            title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                        )
                        actions.chunked(2).forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pair.forEach { a ->
                                    val confirming = confirmKey == a.key
                                    TextButton(
                                        onClick = { onClick(a) },
                                        enabled = !busy,
                                        colors = ButtonDefaults.textButtonColors(
                                            contentColor = if (confirming) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        ),
                                    ) {
                                        Text(
                                            if (confirming) "再点一下确认"
                                            else a.label,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                            }
                        }
                        if (expanded != null) {
                            val a = actions.firstOrNull { it.key == expanded }
                            if (a != null) {
                                OutlinedTextField(
                                    value = body,
                                    onValueChange = { body = it },
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    textStyle = MaterialTheme.typography.bodySmall,
                                    minLines = 2,
                                    maxLines = 4,
                                    label = { Text("参数（JSON）") },
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TextButton(onClick = { execute(a) }, enabled = !busy) { Text("执行", fontSize = 12.sp) }
                                    TextButton(onClick = { expanded = null }, enabled = !busy) { Text("收起", fontSize = 12.sp) }
                                }
                            }
                        }
                    }
                }
                if (busy) Text("正在执行…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = out,
                    onValueChange = { out = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp, max = 200.dp),
                    textStyle = MaterialTheme.typography.bodySmall,
                    readOnly = true,
                )
            }
        }
    }
}
