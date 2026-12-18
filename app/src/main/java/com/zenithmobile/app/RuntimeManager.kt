package com.zenithmobile.app

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * 运行环境管理：把 APK 内置的 ARM64 OpenJDK 25 解压到应用私有目录，
 * 修好可执行权限，再用 `java -version` 做一次真实自检。
 *
 * 之所以能直接 exec 私有目录里的文件：本应用 targetSdk = 28，
 * Android 10+ 的 W^X 限制只作用于 targetSdk >= 29 的应用。
 */
object RuntimeManager {

    // 注意：不能叫 .tar.gz，aapt2 会在打包时自动解压 .gz 并改名，asset 就读不到了
    const val ASSET = "runtime/jre-arm64.pack"
    const val SIZE_ASSET = "runtime/jre-size.txt"

    fun jreDir(ctx: Context) = File(ctx.filesDir, "runtime/jre")
    fun javaBin(ctx: Context) = File(jreDir(ctx), "bin/java")
    fun marker(ctx: Context) = File(jreDir(ctx), ".ok")

    fun isInstalled(ctx: Context) = javaBin(ctx).exists() && marker(ctx).exists()

    fun installedVersion(ctx: Context): String =
        if (marker(ctx).exists()) marker(ctx).readText().trim().take(160) else ""

    fun hasBundledRuntime(ctx: Context): Boolean = runCatching {
        ctx.assets.open(ASSET).close(); true
    }.getOrDefault(false)

    /**
     * 解压 + 赋权 + 自检。阻塞调用，请放在后台线程。
     * @param onProgress (百分比 0..100, 说明文字)
     */
    /** 下载好的 pack 文件（优先）；没有则从 assets 读（老版本兼容） */
    fun packFile(ctx: Context): File = File(ctx.cacheDir, "runtime/jre-arm64.pack")

    fun install(ctx: Context, onProgress: (Int, String) -> Unit): Result<String> {
        // 解压到旁边的 .tmp 目录，全部成功后再原子替换真正的 jre 目录：
        // 中途被杀 / 断电只会留下一个 .tmp，下次重解会把它清掉，不会半成品当成品用。
        val tmpDir = File(jreDir(ctx).parentFile, jreDir(ctx).name + ".tmp")
        return try {
            val dir = tmpDir
            tmpDir.deleteRecursively()
            dir.mkdirs()

            onProgress(1, "准备解压运行环境…")
            val pack = packFile(ctx)
            val hasPack = pack.exists() && pack.length() > 1_000_000
            if (!hasPack && !hasBundledRuntime(ctx)) {
                return Result.failure(
                    IOException("运行环境文件缺失（未下载且 assets/$ASSET 不存在）")
                )
            }

            val expected = runCatching {
                ctx.assets.open(SIZE_ASSET).bufferedReader().readText().trim().toLong()
            }.getOrDefault(180L * 1024 * 1024)

            var written = 0L
            var lastPct = -1
            val input = if (hasPack) pack.inputStream() else ctx.assets.open(ASSET)
            input.use { raw ->
                GZIPInputStream(raw, 1 shl 16).use { gz ->
                    written = TarExtractor(dir).extract(gz) { bytes ->
                        val pct = (5 + (bytes * 85 / expected)).toInt().coerceIn(5, 90)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct, "解压中… ${bytes / 1048576} MB")
                        }
                    }
                }
            }

            onProgress(90, "修复文件权限…")
            fixPermissions(dir)

            onProgress(93, "切换到新运行环境…")
            val real = jreDir(ctx)
            real.deleteRecursively()
            if (!tmpDir.renameTo(real)) {
                tmpDir.copyRecursively(real, overwrite = true)
                tmpDir.deleteRecursively()
            }

            onProgress(96, "自检 java -version…")
            val ver = selfTest(ctx)
            marker(ctx).writeText(ver)
            onProgress(100, "运行环境就绪")
            Result.success(ver)
        } catch (t: Throwable) {
            runCatching { tmpDir.deleteRecursively() }
            Result.failure(t)
        }
    }

    /** 递归给 bin/ 与 *.so 加可执行位（Android 上 0644 的 java 是 exec 不了的） */
    private fun fixPermissions(root: File) {
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val f = stack.removeLast()
            if (f.isDirectory) {
                f.listFiles()?.forEach { stack.add(it) }
                f.setExecutable(true, false)
                continue
            }
            val n = f.name
            val executable = n == "java" || n == "keytool" || n == "jexec" ||
                n == "jspawnhelper" || n.endsWith(".so") ||
                f.parentFile?.name == "bin"
            f.setReadable(true, true)
            if (executable) f.setExecutable(true, false)
        }
    }

    /** 给子进程用的环境变量：内嵌 JRE 的 .so 都在 lib 与 lib/server 下 */
    fun jreEnv(ctx: Context): Map<String, String> {
        val lib = File(jreDir(ctx), "lib")
        return mapOf(
            "LD_LIBRARY_PATH" to "${lib.absolutePath}:${File(lib, "server").absolutePath}",
            "JAVA_HOME" to jreDir(ctx).absolutePath
        )
    }

    fun jreArgs(ctx: Context): List<String> {
        val lib = File(jreDir(ctx), "lib")
        return listOf(
            "-Djava.library.path=${lib.absolutePath}:${File(lib, "server").absolutePath}"
        )
    }

    /** 真正跑一次 java -version，把输出返回给界面显示 */
    fun selfTest(ctx: Context): String {
        val cmd = listOf(javaBin(ctx).absolutePath, "-version")
        val p = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .directory(ctx.filesDir)
            .apply { environment().putAll(jreEnv(ctx)) }
            .start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        if (code != 0) throw IOException("java 自检失败（exit=$code）：\n" + explain(out))
        return out.trim()
    }

    /**
     * 把 linker 的英文报错翻成人话。最常见的就是某个 .so 没打进包里，
     * 例如 "library \"libc++_shared.so\" not found"。
     */
    private fun explain(raw: String): String {
        val missing = Regex("library \"([^\"]+\\.so[^\"]*)\" not found").find(raw)?.groupValues?.get(1)
        if (missing != null) {
            return "内置运行环境缺少 $missing。\n\n" +
                "这是安装包本身的问题（不是手机权限，也不是存储），" +
                "把这一条报错发给我，我补上这个库重新打包。\n\n" +
                "原始信息：\n$raw"
        }
        return raw
    }
}

/**
 * 极简 tar 读取器（ustar + GNU long name），只依赖 JDK 自带的 GZIPInputStream，
 * 免得往 APK 里再塞一个 commons-compress。
 */
class TarExtractor(private val dest: File) {

    fun extract(input: InputStream, onBytes: (Long) -> Unit): Long {
        val header = ByteArray(512)
        var total = 0L
        var longName: String? = null

        while (true) {
            if (!readFully(input, header)) break
            if (header.all { it.toInt() == 0 }) break

            var name = string(header, 0, 100)
            val size = octal(header, 124, 12)
            val type = header[156].toInt().toChar()
            val linkName = string(header, 157, 100)

            if (type == 'L') { // GNU long name
                val buf = ByteArray(size.toInt())
                readFully(input, buf)
                longName = String(buf, Charsets.UTF_8).trimEnd('\u0000')
                skipPadding(input, size)
                continue
            }
            if (type == 'x' || type == 'g' || type == 'K') { // pax / 其它元数据
                val buf = ByteArray(size.toInt())
                readFully(input, buf)
                skipPadding(input, size)
                continue
            }

            val realName = longName ?: name
            longName = null

            val safe = sanitize(realName)
            if (safe == null) {
                skipData(input, size)
                skipPadding(input, size)
                continue
            }

            when (type) {
                '5' -> File(dest, safe).mkdirs()
                '2' -> {
                    val target = sanitize(linkName)
                    val linkFile = File(dest, safe)
                    linkFile.parentFile?.mkdirs()
                    if (linkFile.exists()) linkFile.delete()
                    if (target != null) runCatching { createSymlink(linkFile, target) }
                }
                '0', '\u0000', '7' -> {
                    val out = File(dest, safe)
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { fos ->
                        copyN(input, fos, size) { total += it }
                    }
                    applyMode(out, octal(header, 100, 8))
                }
                else -> skipData(input, size)
            }
            skipPadding(input, size)
            onBytes(total)
        }
        return total
    }

    private fun applyMode(f: File, mode: Long) {
        val exec = (mode and 0b001_000_000L) != 0L || (mode and 0b000_001_000L) != 0L
        f.setReadable(true, true)
        f.setWritable(true, true)
        if (exec) f.setExecutable(true, false)
    }

    private fun createSymlink(link: File, target: String) {
        // Android 上没有 java.nio.file.Files.createSymbolicLink 之前的便捷 API，
        // 这里用 Os.symlink（API 21+），失败则退化成复制真实文件。
        try {
            val os = Class.forName("android.system.Os")
            os.getMethod("symlink", String::class.java, String::class.java)
                .invoke(null, target, link.absolutePath)
        } catch (t: Throwable) {
            val real = File(link.parentFile, target)
            if (real.exists() && real.isFile) real.copyTo(link, overwrite = true)
        }
    }

    private fun sanitize(raw: String): String? {
        var n = raw.replace('\\', '/')
        while (n.startsWith("./")) n = n.substring(2)
        n = n.trimStart('/')
        if (n.isEmpty()) return null
        if (n.split('/').any { it == ".." }) return null
        return n
    }

    private fun skipData(input: InputStream, size: Long) {
        var left = size
        val buf = ByteArray(8192)
        while (left > 0) {
            val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (r < 0) break
            left -= r
        }
    }

    private fun skipPadding(input: InputStream, size: Long) {
        val pad = ((512 - (size % 512)) % 512).toInt()
        if (pad > 0) readFully(input, ByteArray(pad))
    }

    private fun copyN(input: InputStream, out: FileOutputStream, size: Long, onChunk: (Long) -> Unit) {
        var left = size
        val buf = ByteArray(64 * 1024)
        while (left > 0) {
            val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (r < 0) break
            out.write(buf, 0, r)
            left -= r
            onChunk(r.toLong())
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val r = input.read(buf, off, buf.size - off)
            if (r < 0) return false
            off += r
        }
        return true
    }

    private fun string(b: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && b[end].toInt() != 0) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }

    private fun octal(b: ByteArray, off: Int, len: Int): Long {
        var v = 0L
        for (i in off until off + len) {
            val c = b[i].toInt() and 0xFF
            if (c == 0 || c == ' '.code) continue
            if (c < '0'.code || c > '7'.code) continue
            v = v * 8 + (c - '0'.code)
        }
        return v
    }
}
