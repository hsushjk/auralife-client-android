package dev.auralife.client.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.auralife.client.data.Prefs
import dev.auralife.client.net.decodeBytes

enum class ThemeMode(val key: String, val label: String) {
    Follow("follow", "跟随系统"),
    Light("light", "浅色"),
    Dark("dark", "深色"),
    Acrylic("acrylic", "亚克力"),
    Frosted("frosted", "毛玻璃");

    companion object {
        fun of(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: Follow
    }
}

// 背景图是客户端本地资产（独立于服务端）：单张 filesDir/backdrop.jpg，设置页上传/清除。
// 填充方式与遮罩深浅同样只存本地，横竖屏切换时按设置适配，不跟网页端互通。
object Backdrop {
    enum class Fit(val key: String, val label: String) {
        Crop("crop", "铺满裁切"),
        Fit("fit", "完整显示"),
        Soft("soft", "柔焦铺底");

        companion object {
            fun of(key: String?): Fit = entries.firstOrNull { it.key == key } ?: Crop
        }
    }

    var bmp by mutableStateOf<Bitmap?>(null)
        private set
    var fit by mutableStateOf(Fit.Crop)
        private set
    var shade by mutableStateOf(60)
        private set
    @Volatile private var loading = false

    // 从本地 Prefs 读外观旋钮：只动状态、不重读图片文件
    fun configure(ctx: Context) {
        val p = Prefs(ctx)
        fit = Fit.of(p.backdropFit)
        shade = p.backdropShade
    }

    fun load(ctx: Context) {
        configure(ctx)
        if (bmp != null || loading) return
        loading = true
        Thread {
            runCatching {
                val f = java.io.File(ctx.filesDir, "backdrop.jpg")
                if (f.exists() && f.length() > 0) decodeBytes(f.readBytes(), 1440)?.let { bmp = it }
            }
            loading = false
        }.apply { isDaemon = true }.start()
    }

    // 上传后刷内存：不清文件（刚写好），置空 bmp 让 load 重新读盘
    fun refresh(ctx: Context) {
        bmp = null
        loading = false
        load(ctx)
    }

    fun clear(ctx: Context) {
        bmp = null
        loading = false
        runCatching { java.io.File(ctx.filesDir, "backdrop.jpg").delete() }
    }
}

@Composable
fun AppTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.Follow -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark, ThemeMode.Acrylic, ThemeMode.Frosted -> true
    }
    val translucent = mode == ThemeMode.Acrylic || mode == ThemeMode.Frosted
    val scheme = when {
        !dark -> lightColorScheme()
        translucent -> darkColorScheme().copy(
            background = Color.Transparent,
            surface = if (mode == ThemeMode.Frosted) Color(0xDB11141A) else Color(0xE611141A),
            surfaceVariant = if (mode == ThemeMode.Frosted) Color(0xB3222730) else Color(0xCC222730),
            primaryContainer = Color(0xFF3A4A6B),
        )
        else -> darkColorScheme()
    }
    MaterialTheme(colorScheme = scheme) {
        // content() 只能在此调用一次，否则切主题会重置 remember 状态
        val baseBlur: Dp = if (mode == ThemeMode.Frosted) 28.dp else 10.dp
        val image = Backdrop.bmp
        val fit = Backdrop.fit
        val blur = if (fit == Backdrop.Fit.Soft) baseBlur + 18.dp else baseBlur
        // 遮罩深浅 0~100：0 最透，100 最遮；保证正文始终可读
        val shade = (Backdrop.shade / 100f).coerceIn(0f, 1f) * 0.85f
        Box(Modifier.fillMaxSize()) {
            if (!translucent) {
                Box(Modifier.fillMaxSize().background(scheme.background))
            } else {
                if (image != null) {
                    if (fit == Backdrop.Fit.Fit) {
                        // 完整显示：底下先铺一层同图模糊放大，避免横竖屏比例差留下黑边
                        Image(
                            bitmap = image.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().blur(baseBlur + 12.dp),
                        )
                        Image(
                            bitmap = image.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().blur(if (mode == ThemeMode.Frosted) 12.dp else 4.dp),
                        )
                    } else {
                        Image(
                            bitmap = image.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().blur(blur),
                        )
                    }
                } else {
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                listOf(Color(0xFF1B2436), Color(0xFF2A1F33), Color(0xFF101318)),
                            ),
                        ),
                    )
                }
                Box(Modifier.fillMaxSize().background(Color(0x070A0E).copy(alpha = shade)))
            }
            content()
        }
    }
}
