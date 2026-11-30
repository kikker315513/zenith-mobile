package com.zenithmobile.app

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 运行时文件分片下载器。
 *
 * APK 不再内置 JRE(59M) 和 ZenithProxy.jar(61M)，首次安装时从 Gitee 公开仓库
 * 下载分片、逐片校验 md5、拼接成完整文件，再交给 Bootstrap/RuntimeManager 解压。
 * 分片直链匿名可访问；每片独立校验，坏片自动重试，中途失败下次续传。
 */
object RuntimeFetch {

    private const val BASE = "https://gitee.com/hiii66/zenith-runtime/raw/master/"
    private const val CHUNK = 8 * 1024 * 1024
    private const val CONNECT_MS = 20_000
    private const val READ_MS = 40_000

    // 每片的 md5（按顺序）—— 下载后逐片校验，防止 CDN 缓存错 / 传输损坏
    private val JRE_MD5 = listOf(
        "a9bb16ab9a2a8bf5d4ecc3c77034a840",
        "5778b782f745c4a7ab9877fd6ed0aec1",
        "cd8646d3b9dd5823e82f9d32df017db6",
        "c1ed549dd6e2fc7b9459ecb7d954e004",
        "2f2bf8f154ee2b8d3e0550f2de0af42a",
        "69396d5e4f4b4a354875311bd445a924",
        "b3e9dc7aa1ffd5fa8d9ce16bb9f93792",
        "f4e869ad612d1d634c192704f088f395"
    )
    private val JAR_MD5 = listOf(
        "724a571d598eed52ba6928445cdf2e54",
        "da38283240f75abcd1da5b084ada6cc8",
        "b16058defb566c18c396571851b64b56",
        "80d69fb73c5aaa59260a2c08626af700",
        "e01c0bbcdc2dc8a5464d87d2818dd230",
        "ceb05a6865bfda126a64810480d0e7c7",
        "56714f0ff771eb2a2621b7459c7c049c",
        "1ab8546889160e1d814b796743c6e060"
    )

    /**
     * 下载并组装一个运行时文件。
     * @param kind "jre" 或 "jar"
     * @param out 目标文件（jre-arm64.pack 或 ZenithProxy.jar）
     * @param onProgress (0..100, 说明)
     */
    fun fetch(ctx: Context, kind: String, out: File, onProgress: (Int, String) -> Unit): Result<File> {
        return try {
            val md5s = if (kind == "jre") JRE_MD5 else JAR_MD5
            val tmpDir = File(ctx.cacheDir, "fetch-$kind").also { it.mkdirs() }
            val total = md5s.size

            for (i in 0 until total) {
                val expect = md5s[i]
                val part = File(tmpDir, "part%02d".format(i))
                // 已存在且校验通过 → 跳过（断点续传）
                if (!part.exists() || !md5(part).equals(expect, true)) {
                    var ok = false
                    var lastErr: Throwable? = null
                    for (attempt in 1..3) {
                        try {
                            onProgress(
                                (i * 100 / total),
                                "下载 ${kind} ${i + 1}/$total（第 $attempt 次）"
                            )
                            download("${BASE}${kind}.part%02d".format(i), part)
                            if (!md5(part).equals(expect, true)) {
                                throw IllegalStateException("分片 $i 校验失败")
                            }
                            ok = true
                            break
                        } catch (t: Throwable) {
                            lastErr = t
                            part.delete()
                        }
                    }
                    if (!ok) throw IllegalStateException("分片 $i 下载失败：${lastErr?.message}")
                }
                onProgress((i + 1) * 100 / total, "校验 ${kind} ${i + 1}/$total")
            }

            // 拼接
            out.parentFile?.mkdirs()
            val tmpOut = File(out.path + ".tmp")
            FileOutputStream(tmpOut).use { fos ->
                for (i in 0 until total) {
                    File(tmpDir, "part%02d".format(i)).inputStream().use { input ->
                        input.copyTo(fos, 1 shl 16)
                    }
                }
            }
            // 整体 md5 校验（整文件已知值，防止拼接顺序错）
            val wholeMd5 = if (kind == "jre")
                "d1d86e0b1fc3d53e2654fec9b4077ae5"
            else "6c613379692e585fd8b5aefb5213e672"
            if (!md5(tmpOut).equals(wholeMd5, true)) {
                tmpOut.delete()
                throw IllegalStateException("${kind} 整体校验失败")
            }
            if (out.exists()) out.delete()
            if (!tmpOut.renameTo(out)) {
                tmpOut.copyTo(out, overwrite = true); tmpOut.delete()
            }
            tmpDir.deleteRecursively()
            onProgress(100, "${kind} 就绪")
            Result.success(out)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun download(urlStr: String, out: File) {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.apply {
            connectTimeout = CONNECT_MS
            readTimeout = READ_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Mozilla/5.0 (Zenith Mobile)")
            instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            conn.inputStream.use { input ->
                FileOutputStream(out).use { output -> input.copyTo(output, 1 shl 16) }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun md5(f: File): String {
        if (!f.exists()) return ""
        val md = MessageDigest.getInstance("MD5")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
