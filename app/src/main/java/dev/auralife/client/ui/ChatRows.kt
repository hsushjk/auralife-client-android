package dev.auralife.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.auralife.client.net.Message
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
private val dayKey = SimpleDateFormat("yyyyMMdd", Locale.getDefault())

internal sealed interface Row {
    val key: String

    data class Sep(val label: String, override val key: String) : Row
    data class Item(val m: Message) : Row {
        override val key: String get() = "m:" + m.id
    }
    data class Fail(val p: Pending) : Row {
        override val key: String get() = "f:" + p.key
    }
}

/**
 * 时间正序的消息流 → 行列表（含日期分隔与乐观发送占位：发送中、已发送、失败待重试）。
 * 搜索只过滤已加载的消息；占位只在非搜索态显示。
 */
internal fun buildRows(list: List<Message>, query: String, pending: List<Pending>): List<Row> {
    val q = query.trim()
    val hit = if (q.isEmpty()) list else list.filter {
        it.text.contains(q, true) || it.name.contains(q, true) || it.caption.contains(q, true) ||
            (it.kind == "image" && "图片".contains(q)) || (it.kind == "voice" && "语音".contains(q))
    }
    val out = ArrayList<Row>(hit.size + 8)
    var lastDay = ""
    for (m in hit) {
        val d = dayKey.format(Date(if (m.t > 0) m.t else System.currentTimeMillis()))
        if (d != lastDay) {
            lastDay = d
            out.add(Row.Sep(dayLabel(m.t), "sep:" + d))
        }
        out.add(Row.Item(m))
    }
    if (q.isEmpty()) {
        pending.forEach { out.add(Row.Fail(it)) }
    }
    return out
}

internal fun dayLabel(t: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = if (t > 0) t else now.timeInMillis }
    val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
    val dayMs = 24 * 60 * 60 * 1000L
    val today = now.clone() as Calendar
    today.set(Calendar.HOUR_OF_DAY, 0); today.set(Calendar.MINUTE, 0); today.set(Calendar.SECOND, 0); today.set(Calendar.MILLISECOND, 0)
    val todayStart = today.timeInMillis
    val tStart = then.timeInMillis - (then.get(Calendar.HOUR_OF_DAY) * 3600_000L + then.get(Calendar.MINUTE) * 60_000L + then.get(Calendar.SECOND) * 1000L + then.get(Calendar.MILLISECOND))
    return when {
        tStart >= todayStart -> "今天"
        tStart >= todayStart - dayMs -> "昨天"
        sameYear -> SimpleDateFormat("M月d日", Locale.getDefault()).format(Date(then.timeInMillis))
        else -> SimpleDateFormat("yyyy年M月d日", Locale.getDefault()).format(Date(then.timeInMillis))
    }
}

@Composable
internal fun DayDivider(label: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}
