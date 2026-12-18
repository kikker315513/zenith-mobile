package com.zenithmobile.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

/**
 * 插件管理。
 *
 * 官方机制（`/plugins` 命令那套）：
 *  - 只支持 `java` 构建通道（本 App 默认就是 java.1.21.4，所以没问题）；
 *  - 插件就是工作目录下 `plugins/` 里的 jar，jar 里必须有 `zenithproxy.plugin.json`；
 *  - 启动时扫描加载，运行中安装要重启代理才生效。
 *
 * 这里的"开关"用的是改名法：`xxx.jar` ⇄ `xxx.jar.disabled`，
 * 关掉的插件不会被扫描到，但文件还留着，随时能开回来。
 */
object Plugins {

    private const val META = "zenithproxy.plugin.json"

    data class Info(
        val jar: File,
        val id: String,
        val version: String,
        val name: String,
        val enabled: Boolean,
        /** jar 里 panel 段的原始对象；没有面板的插件这里是 null */
        val panel: JSONObject? = null
    ) {
        val display: String
            get() = buildString {
                append(if (enabled) "● " else "○ ")
                append(if (name.isNotEmpty()) name else id)
                if (version.isNotEmpty()) append("  v$version")
                append("\n   ")
                append("${jar.name} · ${jar.length() / 1024} KB")
            }
    }

    fun dir(ctx: Context): File = File(ConfigRepo.dir(ctx), "plugins").apply { mkdirs() }

    fun list(ctx: Context): List<Info> {
        val files = dir(ctx).listFiles()?.filter { it.isFile } ?: return emptyList()
        return files
            .filter { it.name.endsWith(".jar") || it.name.endsWith(".jar.disabled") }
            .map { f ->
                val enabled = f.name.endsWith(".jar")
                val meta = readMeta(f)
                Info(
                    jar = f,
                    id = meta?.optString("id").orEmpty().ifEmpty { f.nameWithoutExtension },
                    version = meta?.optString("version").orEmpty(),
                    name = meta?.optString("name").orEmpty(),
                    enabled = enabled,
                    panel = meta?.optJSONObject("panel")
                )
            }
            .sortedBy { it.id.lowercase() }
    }

    fun setEnabled(info: Info, enabled: Boolean): Result<File> = runCatching {
        val now = info.jar
        val target = if (enabled) {
            File(now.parentFile, now.name.removeSuffix(".disabled"))
        } else {
            File(now.parentFile, now.name + ".disabled")
        }
        if (now.renameTo(target)) target
        else throw java.io.IOException("改名失败（文件被占用？）")
    }

    fun remove(info: Info): Boolean = runCatching { info.jar.delete() }.getOrDefault(false)

    /**
     * 装插件。支持三种写法：
     *  - 完整 jar 地址：https://github.com/xxx/yyy/releases/download/v1/p.jar
     *  - GitHub 仓库：xxx/yyy（自动取最新 release 里的 jar）
     *  - 直链到 raw jar
     */
    fun install(ctx: Context, input: String, onProgress: (String) -> Unit): Result<Info> {
        return runCatching {
            val r = resolveUrl(input.trim(), onProgress)
            onProgress("下载中…")
            val tmp = File(ctx.cacheDir, "plugin-${System.currentTimeMillis()}.jar")
            download(r.url, tmp, r.sha256)
            if (r.sha256 != null) onProgress("SHA-256 校验通过")
            else onProgress("来源没有提供校验值，已记录 SHA-256：${Hashes.sha256(tmp).take(16)}…")
            commit(ctx, tmp, onProgress)
        }
    }

    /** 解析出来的下载目标；sha256 来自 GitHub release 的 digest 字段（有就校验） */
    private data class Target(val url: String, val sha256: String?)

    /**
     * 从手机本地导入已经下载好的 jar（系统文件选择器选的 URI）。
     *
     * ★ 为什么要单独一条路：
     *   原来只能填 jar 直链或 GitHub 仓库，等于强迫用户联网从源头下载。
     *   但插件经常是别人传过来的（QQ / 群文件 / 浏览器下好的），
     *   这类文件本地就有，不该再逼人去找一个公网地址。
     *
     * ★ 用 content:// 而不是文件路径：
     *   Android 10+ 分区存储下，别的 App 的文件目录（尤其 Download/QQ 的）
     *   拿不到真实路径，只能通过 SAF 给的 URI 读流。
     */
    fun installFromUri(
        ctx: Context,
        uri: android.net.Uri,
        onProgress: (String) -> Unit = {}
    ): Result<Info> {
        return runCatching {
            onProgress("读取文件…")
            val tmp = File(ctx.cacheDir, "plugin-import-${System.currentTimeMillis()}.jar")
            val stream = ctx.contentResolver.openInputStream(uri)
                ?: throw java.io.IOException("打不开这个文件，可能没给存储权限")
            stream.use { i ->
                tmp.outputStream().use { o -> i.copyTo(o) }
            }
            commit(ctx, tmp, onProgress)
        }
    }

    /**
     * 把缓存里的临时 jar 落到插件目录。URL 安装和本地导入共用这一步。
     * 校验顺序：大小 → 是不是 ZenithProxy 插件（jar 里有没有元数据）→ 同 id 老版本替换。
     */
    private fun commit(ctx: Context, tmp: File, onProgress: (String) -> Unit): Info {
        if (tmp.length() < 1024) {
            tmp.delete()
            throw java.io.IOException("文件只有 ${tmp.length()} 字节，不是有效的 jar")
        }

        val meta = readMeta(tmp)
            ?: run {
                tmp.delete()
                throw java.io.IOException("这不是 ZenithProxy 插件：jar 里没有 $META")
            }

        val id = meta.optString("id").orEmpty().ifEmpty { "plugin" }
        val version = meta.optString("version").orEmpty().ifEmpty { "0" }
        onProgress("安装 $id v$version…")

        val target = File(dir(ctx), "$id-$version.jar")
        list(ctx).filter { it.id == id && it.jar.absolutePath != target.absolutePath }
            .forEach { it.jar.delete() }   // 同 id 老版本直接替换
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) tmp.copyTo(target, overwrite = true).also { tmp.delete() }

        return Info(
            jar = target,
            id = id,
            version = version,
            name = meta.optString("name").orEmpty(),
            enabled = true
        )
    }

    private fun resolveUrl(input: String, onProgress: (String) -> Unit): Target {
        if (input.startsWith("http://")) throw java.io.IOException("只接受 HTTPS 地址（http 会被中间人换包）")
        if (input.startsWith("https://")) return Target(input, null)
        if (!input.matches(Regex("""[\w.\-]+/[\w.\-]+"""))) {
            throw java.io.IOException("填完整 jar 地址，或 GitHub 仓库（owner/repo）")
        }
        onProgress("查询 $input 的最新 release…")
        val body = httpGet("https://api.github.com/repos/$input/releases/latest")
            ?: throw java.io.IOException("查不到这个仓库的 release")
        val arr = JSONObject(body).optJSONArray("assets") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            val name = a.optString("name")
            if (name.endsWith(".jar") && !name.contains("sources") && !name.contains("javadoc")) {
                // GitHub 会附 digest: "sha256:<hex>"；老 release 可能没有
                val digest = a.optString("digest").removePrefix("sha256:").takeIf { it.length == 64 }
                return Target(a.optString("browser_download_url"), digest)
            }
        }
        throw java.io.IOException("这个 release 里没有 .jar 附件")
    }

    private fun download(url: String, out: File, expectedSha256: String?) {
        if (!url.startsWith("https://")) throw java.io.IOException("只接受 HTTPS 下载地址")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ZenithMobile")
        }
        if (conn.responseCode !in 200..299) {
            throw java.io.IOException("HTTP ${conn.responseCode}")
        }
        conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }

        // ★ 下载物是要"执行"的 jar：有官方 digest 就必须对得上，对不上直接删掉
        if (expectedSha256 != null) {
            val actual = Hashes.sha256(out)
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                out.delete()
                throw SecurityException("SHA-256 不一致，已丢弃：期望 $expectedSha256，实际 $actual")
            }
        }
    }

    private fun readMeta(f: File): JSONObject? = runCatching {
        ZipFile(f).use { zip ->
            val entry = zip.getEntry(META) ?: zip.getEntry("zenithproxy.plugin.json")
                ?: return@use null
            val text = zip.getInputStream(entry).bufferedReader().readText()
            JSONObject(text)
        }
    }.getOrNull()

    private fun httpGet(url: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", "ZenithMobile")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        if (conn.responseCode !in 200..299) return null
        conn.inputStream.bufferedReader().readText()
    }.getOrNull()
}
