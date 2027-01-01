package com.zenithmobile.app.botctl

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StrictMode
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import com.zenithmobile.app.ConfigRepo
import java.net.HttpURLConnection
import java.net.URL

/**
 * 地图图片的下载、显示与外部打开。
 *
 * ★ 为什么不用图片加载库：
 *   项目刻意保持零第三方依赖（只靠 Compose + core-ktx），
 *   而地图 PNG 是本机 8080 上的一张图，用 HttpURLConnection + BitmapFactory
 *   足够了，省掉一个 Coil/Glide 的体积和初始化成本。
 *
 * ★ 为什么要 FileProvider：
 *   targetSdk=28，直接传 file:// 给别的 App 会抛 FileUriExposedException。
 *   下载到 cache/maps/ 后用 content:// 交给系统查看器最稳。
 */
object MapImages {

    /** 每个进程内缓存已解码的位图，翻列表时不重复下载解码 */
    private val cache = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 16
    }

    /** 生成、删除、手动刷新后 +1，界面据此重新核对每张图是不是换过了 */
    var revision by mutableIntStateOf(0)
        private set

    @Synchronized
    fun changed() { revision++ }

    /**
     * 缓存的键。不能只用文件名：不同账号会有同名的图，删掉后也可能再生成同名的图，
     * 只认名字就会显示成别的账号的图或旧图。
     * 本机按「完整路径 + 修改时间 + 大小」认，远程面板按「地址 + 文件名 + 刷新次数」认。
     */
    fun cacheKey(ctx: Context, name: String, revision: Int): String {
        val local = if (BotCtlApi.isLocal()) localMapFile(ctx, name) else null
        return if (local != null) "${local.path}|${local.lastModified()}|${local.length()}"
        else "${BotCtlApi.mapImageUrl(name)}|${ConfigRepo.dir(ctx).path}|$revision"
    }

    @Synchronized
    fun cached(key: String): Bitmap? = cache[key]

    @Synchronized
    fun put(key: String, bmp: Bitmap) {
        cache[key] = bmp
    }

    /**
     * 按文件名取图并解码。失败返回 null，不抛给 UI。
     *
     * ★ 走 BotCtlApi.fetchMapBytes（带 Cookie），不用裸 URL：
     *   面板的 /maps 是静态路由，裸 URL 等于把图片公开给同网段任何人（issue #2）。
     */
    suspend fun load(ctx: Context, name: String, key: String): Bitmap? = withContext(Dispatchers.IO) {
        cached(key)?.let { return@withContext it }
        try {
            // 本机的图直接读文件，不绕一圈 HTTP；远程面板才下载
            val local = if (BotCtlApi.isLocal()) localMapFile(ctx, name) else null
            val bytes = local?.readBytes() ?: BotCtlApi.fetchMapBytes(name) ?: return@withContext null
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bytes.size) }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.also { put(key, it) }
        } catch (t: Throwable) {
            null
        }
    }

    /** 缩略图不需要原分辨率：按字节量粗估，最多解 1/4，省一半以上内存 */
    private fun sampleSize(byteCount: Int): Int = when {
        byteCount > 1_500_000 -> 4
        byteCount > 400_000 -> 2
        else -> 1
    }

    /** 把图下到 cache/maps/，返回可交给别的 App 的 content:// URI */
    suspend fun exportToCache(ctx: Context, url: String, name: String): Uri? =
        withContext(Dispatchers.IO) {
            try {
                val dir = File(ctx.cacheDir, "maps").apply { mkdirs() }
                val out = File(dir, if (name.endsWith(".png")) name else "$name.png")
                if (!out.exists() || out.length() == 0L) {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 8_000
                    conn.readTimeout = 20_000
                    conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
                }
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", out)
            } catch (t: Throwable) {
                null
            }
        }

    /**
     * 存进系统相册 Pictures/ZenithMobile/，返回相册那条记录的 content:// 地址。
     *
     * ★ 为什么不只用 FileProvider 的 cache 路径：
     *   ColorOS / MIUI 这类深度定制系统自带的图片查看器对「别的 App 的 content://」
     *   兼容性差，经常只显示空白或缩略图。存进 MediaStore 后打开的是相册自己的记录，
     *   系统一定认得；顺带图片也能长期留存，不会被缓存清理掉。
     */
    suspend fun saveToGallery(ctx: Context, url: String, name: String): Uri? =
        withContext(Dispatchers.IO) {
            try {
                val fileName = if (name.endsWith(".png")) name else "$name.png"
                val resolver = ctx.contentResolver

                // 已经存过就直接复用，避免相册里堆一堆重复图
                existingGalleryUri(ctx, fileName)?.let { return@withContext it }

                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.TITLE, fileName.removeSuffix(".png"))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH,
                            Environment.DIRECTORY_PICTURES + "/ZenithMobile")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext null

                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 8_000
                conn.readTimeout = 20_000
                conn.inputStream.use { input ->
                    resolver.openOutputStream(uri)?.use { out -> input.copyTo(out) }
                        ?: return@withContext null
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    resolver.update(uri, ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }, null, null)
                }
                uri
            } catch (t: Throwable) {
                null
            }
        }

    /** 相册里已有同名图就复用，重新点不会产生重复文件 */
    private fun existingGalleryUri(ctx: Context, fileName: String): Uri? {
        return try {
            val cols = arrayOf(MediaStore.Images.Media._ID)
            val sel = "${MediaStore.Images.Media.DISPLAY_NAME}=?"
            ctx.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, sel, arrayOf(fileName), null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val id = c.getLong(0)
                    Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                } else null
            }
        } catch (t: Throwable) {
            null
        }
    }

    /** maps/ 里那张图的本地文件（不存在时返回 null） */
    fun localMapFile(ctx: Context, name: String): File? {
        return try {
            val f = File(File(ConfigRepo.dir(ctx), "maps"), name)
            if (f.exists() && f.length() > 0) f else null
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * 存进相册后弹出系统的「查看 / 分享」面板（和 MT 管理器那种一致）。
     *
     * ★ 为什么用 ACTION_SEND + EXTRA_INITIAL_INTENTS：
     *   Android 的 chooser 默认只能塞一种 Intent。先放 ACTION_SEND（分享给 QQ/微信/互传），
     *   再把 ACTION_VIEW（查看）作为「初始 intent」塞进去，系统会把两者合并成同一个面板，
     *   用户既可以直接看大图，也能一按键发给别人。
     *
     * ★ 为什么先存相册：
     *   Android/data 下的文件别的 App 读不到（MT 也要先复制一份）。
     *   存进 MediaStore 后给出去的是相册自己的 content://，任何 App 都能正常打开。
     */
    suspend fun shareOrView(ctx: Context, url: String, name: String): String? {
        // ★ 优先用 maps/ 里的原文件：MT 这类文件管理器收到 file:// 会直接
        //   「定位所在位置」跳回 zenith/maps/，而不是复制一份去别处。
        //   targetSdk=28 下 file:// 只是 StrictMode 的告警，临时关掉即可，
        //   系统不会真的拦截（>=24 才会抛，但那是 VmPolicy 检查触发的）。
        //   连的是远程面板时不能用：本机碰巧有同名的图，打开的就不是列表里那张。
        val local = if (BotCtlApi.isLocal()) localMapFile(ctx, name) else null
        if (local != null) {
            val ok = withContext(Dispatchers.Main) {
                try {
                    val uri = Uri.fromFile(local)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val view = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "image/png")
                    }
                    val chooser = Intent.createChooser(send, "查看或分享地图").apply {
                        putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(view))
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val old = StrictMode.getVmPolicy()
                    try {
                        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
                        ctx.startActivity(chooser)
                    } finally {
                        StrictMode.setVmPolicy(old)
                    }
                    true
                } catch (t: Throwable) {
                    false
                }
            }
            if (ok) return null
        }

        // 原文件不在（或系统拒绝 file://）→ 退回相册副本，保证一定能看
        return shareFromGallery(ctx, url, name)
    }

    /** 兜底路径：存相册后用 content:// 分享 */
    private suspend fun shareFromGallery(ctx: Context, url: String, name: String): String? {
        val uri = saveToGallery(ctx, url, name) ?: exportToCache(ctx, url, name)
            ?: return withContext(Dispatchers.Main) {
                try {
                    ctx.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    null
                } catch (t: Throwable) {
                    "打不开这张图：${t.message}"
                }
            }

        return withContext(Dispatchers.Main) {
            try {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val view = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "image/png")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(share, "查看或分享地图").apply {
                    putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(view))
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(chooser)
                null
            } catch (t: Throwable) {
                "没有可用的应用：${t.message}"
            }
        }
    }


}

/**
 * 地图缩略图。
 *
 * 加载中显示浅色占位，失败显示「加载失败」而不是空白，
 * 这样一眼能分清「没生成」和「连不上面板」。
 */
@Composable
fun MapThumb(
    name: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val revision = MapImages.revision
    val cacheKey = remember(name, revision) { MapImages.cacheKey(ctx, name, revision) }
    // key()：produceState 换了参数也会先留着上一张图，整块重建才不会闪出别的图
    key(cacheKey) { MapThumbImage(name, cacheKey, modifier, contentScale) }
}

@Composable
private fun MapThumbImage(name: String, cacheKey: String, modifier: Modifier, contentScale: ContentScale) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var failed by remember { mutableStateOf(false) }
    val bmp by produceState<Bitmap?>(initialValue = MapImages.cached(cacheKey), key1 = cacheKey) {
        value = MapImages.load(ctx, name, cacheKey)
        failed = value == null
    }
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        val image = bmp
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = "地图",
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                if (failed) "加载失败" else "加载中…",
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
