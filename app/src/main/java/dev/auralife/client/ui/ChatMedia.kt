package dev.auralife.client.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.auralife.client.net.FileSend
import dev.auralife.client.net.ImageCache
import dev.auralife.client.net.Media
import dev.auralife.client.net.decodeBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

// 缩略图 720px，够 240dp 气泡在 3x 屏显示
internal const val THUMB_SIDE = 720

internal const val BIG_SIDE = 2160

// 单文件 data ≥30MB 服务端静默丢弃、请求体 32MB 上限；base64 会膨胀，按约 24MB 本地拦截
internal const val MAX_FILE_DATA_URI = 24 * 1024 * 1024

// 图片本地限制 10MB（spec §1.5）
internal const val MAX_IMAGE_BYTES = 10L * 1024 * 1024

/** GIF 解出的 AnimatedImageDrawable 进程级缓存（LRU 上限 16 条）：滚出视口再回来不重新解码 */
private val drawableCache = LruCache<String, Any>(16)

internal fun resultTip(ok: Boolean): String = if (ok) "已保存" else "保存失败"

internal fun fmtSize(bytes: Long): String = when {
    bytes <= 0 -> "0B"
    bytes < 1024 -> bytes.toString() + "B"
    bytes < 1024 * 1024 -> String.format(Locale.getDefault(), "%.1fKB", bytes / 1024.0)
    else -> String.format(Locale.getDefault(), "%.1fMB", bytes / 1024.0 / 1024.0)
}

/**
 * API 28+ 用 ImageDecoder 播 GIF，旧系统回退静态帧。
 * 解码全部在 IO 线程完成，结果进进程级缓存；组合期间只读状态。
 */
@Composable
internal fun AnimatedImage(f: File, modifier: Modifier = Modifier.fillMaxSize().padding(16.dp)) {
    val key = remember(f) { "anim:" + f.absolutePath + ":" + f.lastModified() + ":" + f.length() }
    var drawable by remember(key) { mutableStateOf(drawableCache.get(key) as? android.graphics.drawable.AnimatedImageDrawable) }
    var bmp by remember(key) { mutableStateOf(ImageCache.get(key)) }
    LaunchedEffect(key) {
        if (drawable != null || bmp != null) return@LaunchedEffect
        val d = if (Build.VERSION.SDK_INT >= 28) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val src = android.graphics.ImageDecoder.createSource(f)
                    android.graphics.ImageDecoder.decodeDrawable(src) as? android.graphics.drawable.AnimatedImageDrawable
                }.getOrNull()
            }
        } else null
        if (d != null) {
            drawableCache.put(key, d)
            drawable = d
            return@LaunchedEffect
        }
        val b = withContext(Dispatchers.IO) { runCatching { decodeBytes(f.readBytes(), BIG_SIDE) }.getOrNull() }
        if (b != null) {
            ImageCache.put(key, b)
            bmp = b
        }
    }
    if (drawable != null) {
        LaunchedEffect(drawable) { drawable?.start() }
        androidx.compose.ui.viewinterop.AndroidView(
            modifier = modifier,
            factory = { android.widget.ImageView(it).apply { setImageDrawable(drawable) } },
        )
        return
    }
    bmp?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Fit) }
}

/** 图片消息的 GIF 判定：等缩略图就绪后再查本地缓存文件头，全程 IO 线程 */
@Composable
internal fun rememberGifFile(ctx: Context, mediaId: String, thumbReady: Boolean): File? {
    var gif by remember(mediaId) { mutableStateOf<File?>(null) }
    LaunchedEffect(mediaId, thumbReady) {
        if (mediaId.isEmpty() || !thumbReady || gif != null) return@LaunchedEffect
        gif = withContext(Dispatchers.IO) { Media.cached(ctx, mediaId)?.takeIf { isGif(it) } }
    }
    return gif
}

@Composable
internal fun LoadedBitmap(key: String, load: suspend () -> Bitmap?, modifier: Modifier) {
    var bmp by remember(key) { mutableStateOf(ImageCache.get(key)) }
    LaunchedEffect(key) {
        if (bmp != null) return@LaunchedEffect
        val b = withContext(Dispatchers.IO) { load() }
        if (b != null) {
            ImageCache.put(key, b)
            bmp = b
        }
    }
    bmp?.let {
        Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier)
    }
}

internal fun readFileSend(ctx: Context, uri: Uri): FileSend? = runCatching {
    val cr = ctx.contentResolver
    var name = "file"
    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0) name = c.getString(i) ?: name
        }
    }
    val mime = cr.getType(uri) ?: "application/octet-stream"
    val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: return null
    // 空文件以空 dataUri 作哨兵，调用方跳过
    if (bytes.isEmpty()) return FileSend("", name, mime)
    FileSend("data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP), name, mime)
}.getOrNull()

// 读文件头判断 GIF（IO 线程调用）
internal fun isGif(f: File): Boolean = runCatching {
    val b = ByteArray(3)
    var n = 0
    f.inputStream().use { s -> while (n < 3) { val r = s.read(b, n, 3 - n); if (r < 0) break; n += r } }
    n == 3 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()
}.getOrDefault(false)

// 存进 Downloads/AuraLife 并用系统应用打开
internal fun openDoc(ctx: Context, src: File, name: String, mime: String): Boolean = runCatching {
    val uri: Uri?
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AuraLife")
        }
        uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        ctx.contentResolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } } ?: return false
    } else {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "AuraLife").apply { mkdirs() }
        val dst = File(dir, name)
        src.copyTo(dst, overwrite = true)
        uri = Uri.fromFile(dst)
    }
    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        setDataAndType(uri, mime)
    }
    ctx.startActivity(intent)
    true
}.getOrDefault(false)

internal fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "txt", "md", "markdown", "log", "conf", "ini", "yml", "yaml" -> "text/plain"
    "json" -> "application/json"
    "pdf" -> "application/pdf"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "zip" -> "application/zip"
    "gz" -> "application/gzip"
    "7z" -> "application/x-7z-compressed"
    "mp3" -> "audio/mpeg"
    "wav" -> "audio/wav"
    "mp4" -> "video/mp4"
    "apk" -> "application/vnd.android.package-archive"
    "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv" -> "application/octet-stream"
    else -> "application/octet-stream"
}

internal fun saveImage(ctx: Context, bmp: Bitmap, name: String): Boolean = runCatching {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AuraLife")
        }
    }
    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: return false
    true
}.getOrDefault(false)

// 存进 Music/AuraLife，API<29 直接写公共目录
internal fun saveFile(ctx: Context, src: File, name: String, mime: String): Boolean = runCatching {
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/AuraLife")
            put(MediaStore.Audio.Media.IS_MUSIC, true)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        ctx.contentResolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } } ?: return false
        true
    } else {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "AuraLife").apply { mkdirs() }
        src.copyTo(File(dir, name), overwrite = true)
        true
    }
}.getOrDefault(false)

// 老协议内联语音先落临时文件
internal fun writeTempWav(ctx: Context, b64: String, id: String): File? = runCatching {
    val raw = Base64.decode(b64, Base64.DEFAULT)
    File(ctx.cacheDir, "voice-" + id.take(8) + ".wav").apply { writeBytes(raw) }
}.getOrNull()
