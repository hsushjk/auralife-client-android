package dev.auralife.client.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.Stable
import dev.auralife.client.net.AuraApi
import dev.auralife.client.net.Message
import dev.auralife.client.net.Quote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 发送失败的默认提示（服务端原因优先） */
internal const val SEND_FAIL_DEFAULT = "发送失败，请点重试"

/** 认领时间窗：消息 t 与占位发出时间的最大偏差 */
internal const val RECONCILE_WINDOW_MS = 90_000L

// 乐观发送的消息与真实回显对账：字段足够唯一地认领一条刚发出的消息
internal data class Pending(
    val key: String,
    val kind: String,
    val text: String,
    val dur: Int = 0,
    val name: String = "",
    val stickerMd5: String = "",
    val quoteId: String = "",
    val sentAt: Long = System.currentTimeMillis(),
    val sending: Boolean = true,
    /** HTTP 已确认：占位标记保留，认领（回显/补拉）或兜底清扫时移除 */
    val sent: Boolean = false,
    val error: String = "",
)

// 消息 id 短形式（文件命名、临时文件名用）
internal val Message.shortId: String get() = id.take(8)

/**
 * 乐观发送的登记与对账。
 *
 * 发送先登记占位：HTTP 确认即标记「已发送」保留，真实消息经 SSE 回显（或断线
 * 重连补拉合并）被 reconcile 认领后才移除——断线期间消息不会从界面上凭空消失。
 * 文件发送无回显，由下一条到达时的兜底清扫或用户扔掉收尾。重试前先在内存与
 * /api/messages?file=last 里对账，避免超时场景下重复落库。
 */
@Stable
internal class PendingRegistry(
    private val api: AuraApi,
    private val scope: CoroutineScope,
    private val onNote: (String) -> Unit,
    private val onQuoteSent: (Quote) -> Unit,
) {
    val pending = mutableStateListOf<Pending>()
    /** pending key → 发送附带的引用快照（发送成功才清空输入区的引用） */
    val quotes = mutableStateMapOf<String, Quote>()
    private val retries = mutableStateMapOf<String, suspend () -> JSONObject>()

    /** 对账用的消息来源（构造处注入 Live.messages，避免本类反向依赖 Live） */
    var messageSource: () -> List<Message> = { emptyList() }

    fun track(
        kind: String,
        preview: String,
        dur: Int = 0,
        name: String = "",
        stickerMd5: String = "",
        quote: Quote? = null,
        send: suspend () -> JSONObject,
    ) {
        val key = "p" + System.nanoTime()
        pending.add(Pending(key, kind, preview, dur, name, stickerMd5, quote?.id ?: ""))
        retries[key] = send
        if (quote != null) quotes[key] = quote
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { send() } }.getOrNull()
            settle(key, kind, r)
        }
    }

    fun retry(p: Pending) {
        val f = retries[p.key] ?: return
        val i = pending.indexOfFirst { it.key == p.key }
        if (i >= 0) pending[i] = p.copy(sending = true, error = "")
        scope.launch {
            // 超时场景下请求可能已落库：先对账，认领到就不重发
            val landed = withContext(Dispatchers.IO) {
                messageSource().any { matchPending(p, it) } ||
                    runCatching { api.page("last").messages.any { matchPending(p, it) } }.getOrDefault(false)
            }
            if (landed) {
                settle(p.key, p.kind, null, alreadyLanded = true)
                return@launch
            }
            val r = runCatching { withContext(Dispatchers.IO) { f() } }.getOrNull()
            settle(p.key, p.kind, r)
        }
    }

    fun drop(key: String) {
        pending.removeAll { it.key == key }
        retries.remove(key)
        quotes.remove(key)
    }

    /** SSE 到达或补拉合并后调用：把已回显的占位认领掉 */
    fun reconcile(messages: List<Message>) {
        val copy = pending.toList()
        if (copy.isEmpty()) return
        for (p in copy) {
            if (!p.sent && !p.sending) continue
            if (messages.any { matchPending(p, it) }) settle(p.key, p.kind, null, alreadyLanded = true)
        }
    }

    private fun settle(key: String, kind: String, r: JSONObject?, alreadyLanded: Boolean = false) {
        val ok = alreadyLanded || r?.optBoolean("ok") == true || r?.has("messages") == true
        if (ok) {
            if (alreadyLanded) {
                // 已在消息列表里认领到真实消息：占位立即移除，避免与真实气泡重复
                pending.removeAll { it.key == key }
            } else {
                // HTTP 已确认但真实气泡还没回显：标记已发送保留，认领（SSE 回显 / 补拉合并）时移除
                val i = pending.indexOfFirst { it.key == key }
                if (i >= 0) pending[i] = pending[i].copy(sending = false, sent = true)
            }
            retries.remove(key)
            val q = quotes.remove(key)
            if (q != null) onQuoteSent(q)
        } else {
            val reason = r?.optString("reason").orEmpty().ifBlank {
                if (kind == "voice") "语音发送失败" else SEND_FAIL_DEFAULT
            }
            if (kind == "file") onNote(reason)
            val i = pending.indexOfFirst { it.key == key }
            if (i >= 0) pending[i] = pending[i].copy(sending = false, error = reason)
        }
    }
}

/**
 * 占位与新到达消息的认领判定（与 Windows 端 ReconcilePending 同规则）：
 * 文本比内容+引用、表情比 md5、语音比时长±1s、文件比文件名、图片等无内容消息
 * 退到同 kind + 引用 + 时间窗的宽松匹配。
 */
internal fun matchPending(p: Pending, m: Message): Boolean {
    if (m.who != "user") return false
    fun quoteHit(): Boolean = p.quoteId.isEmpty() || (m.quote?.id ?: "") == p.quoteId
    return when (p.kind) {
        "text" -> m.kind == "text" && m.text == p.text && quoteHit()
        "sticker" -> m.kind == "sticker" && m.sticker == p.stickerMd5
        "voice" -> m.kind == "voice" && m.dur > 0 && kotlin.math.abs(m.dur - p.dur) <= 1
        "file" -> m.kind == "file" && m.fileName == p.name
        "image" -> m.kind == "image" && quoteHit() && inWindow(p, m)
        else -> m.kind == p.kind && quoteHit() && inWindow(p, m)
    }
}

private fun inWindow(p: Pending, m: Message): Boolean =
    m.t > 0 && kotlin.math.abs(m.t - p.sentAt) < RECONCILE_WINDOW_MS
