package com.zenithmobile.app

import android.content.Context
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.util.concurrent.CopyOnWriteArrayList

/**
 * ZenithProxy 进程的完整生命周期。进程用内嵌 JRE 启动，
 * stdout/stderr 合并后进 LogBus，stdin 保持打开以便在 App 里敲命令。
 */
object ProxyRunner {

    enum class State { STOPPED, STARTING, RUNNING, STOPPING }

    @Volatile
    var state: State = State.STOPPED
        private set

    @Volatile
    var startedAt: Long = 0L
        private set

    @Volatile
    var pid: Int = -1
        private set

    @Volatile
    var exitCode: Int? = null
        private set

    private var process: Process? = null
    private var stdin: BufferedWriter? = null
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    val isAlive: Boolean get() = process?.isAlive == true

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)
    private fun notifyChanged() = listeners.toList().forEach { runCatching { it() } }

    fun start(ctx: Context): Result<Unit> {
        if (isAlive) return Result.failure(IllegalStateException("已经在运行"))
        if (!RuntimeManager.isInstalled(ctx)) {
            return Result.failure(IllegalStateException("运行环境还没装好"))
        }
        if (!ConfigRepo.jarFile(ctx).exists()) {
            return Result.failure(IllegalStateException("ZenithProxy.jar 不存在，请重新安装"))
        }

        return try {
            ConfigRepo.apply(ctx)
            val logDir = File(ConfigRepo.dir(ctx), "log")
            if (!logDir.exists()) logDir.mkdirs()

            val cmd = buildCommand(ctx)
            LogBus.append("[系统] " + cmd.joinToString(" ") { if (it.contains(" ")) "\"$it\"" else it })

            state = State.STARTING
            exitCode = null
            notifyChanged()

            val pb = ProcessBuilder(cmd)
                .directory(ConfigRepo.dir(ctx))
                .redirectErrorStream(true)
            // 内嵌 JRE 的 .so 在 lib / lib/server 下，必须显式告诉 linker 去哪找
            val libDir = File(RuntimeManager.jreDir(ctx), "lib")
            val env = pb.environment()
            env["LD_LIBRARY_PATH"] = "${libDir.absolutePath}:${File(libDir, "server").absolutePath}"
            env["JAVA_HOME"] = RuntimeManager.jreDir(ctx).absolutePath
            val p = pb.start()
            process = p
            pid = pidOf(p)
            startedAt = System.currentTimeMillis()

            stdin = BufferedWriter(OutputStreamWriter(p.outputStream, Charsets.UTF_8))

            Thread({ pumpOutput(ctx, p) }, "zenith-stdout").apply { isDaemon = true }.start()
            Thread({ watchExit(p) }, "zenith-wait").apply { isDaemon = true }.start()

            Result.success(Unit)
        } catch (t: Throwable) {
            state = State.STOPPED
            notifyChanged()
            Result.failure(t)
        }
    }

    private fun buildCommand(ctx: Context): List<String> {
        val cache = File(ctx.cacheDir, "zenith-tmp").apply { mkdirs() }
        return listOf(
            RuntimeManager.javaBin(ctx).absolutePath,
            "-Xms64m",
            "-Xmx${Prefs.maxHeapMb.coerceIn(192, 2048)}m",
            "-XX:+UseSerialGC",
            "-XX:MaxMetaspaceSize=192m",
            "-XX:+ExitOnOutOfMemoryError",
            "-Dfile.encoding=UTF-8",
            "-Djava.io.tmpdir=${cache.absolutePath}",
            "-Djava.awt.headless=true",
            "-Djline.terminal=dumb",
            "-Dorg.jline.terminal.dumb=true",
            "-Dio.netty.transport.noNative=true"
        ) + RuntimeManager.jreArgs(ctx) + listOf(
            "-jar",
            ConfigRepo.jarFile(ctx).absolutePath
        )
    }

    private fun pumpOutput(ctx: Context, p: Process) {
        try {
            p.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                reader.lineSequence().forEach { raw ->
                    val line = stripAnsi(raw)
                    if (line.isNotBlank()) LogBus.append(line)
                    // 登录验证码 / 上下线 / 排队：抓出来弹提示、推送到 QQ / Discord
                    runCatching { Alerts.scan(ctx, line) }
                    runCatching { Notify.scan(ctx, line) }
                    // "离线账号进正版服" 这类失败原因要翻译成人话
                    runCatching { LoginIssues.scan(ctx, line) }
                    if (line.contains("ZenithProxy started!")) {
                        state = State.RUNNING
                        notifyChanged()
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun watchExit(p: Process) {
        val code = runCatching { p.waitFor() }.getOrDefault(-999)
        exitCode = code
        state = State.STOPPED
        pid = -1
        process = null
        runCatching { stdin?.close() }
        stdin = null
        LogBus.append("[系统] 进程已退出（exit=$code）")
        notifyChanged()
        ProxyService.onRunnerExit(App.instance)
    }

    fun stop() {
        val p = process ?: return
        if (!p.isAlive) return
        state = State.STOPPING
        notifyChanged()
        runCatching { command("stop") }
        Thread {
            runCatching { p.waitFor(6, java.util.concurrent.TimeUnit.SECONDS) }
            if (p.isAlive) {
                runCatching { p.destroy() }
                runCatching { p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) }
            }
            if (p.isAlive) runCatching { p.destroyForcibly() }
        }.apply { isDaemon = true }.start()
    }

    /**
     * 向代理终端发送一行命令（等价于官方 launcher 里的输入）。
     *
     * quiet = true 时不回显到日志 —— 发 /login 密码走的就是这条路，
     * 不然密码会明文躺在控制台里，截图发群里就漏了。
     */
    fun command(line: String, quiet: Boolean = false): Boolean {
        val w = stdin ?: return false
        return try {
            w.write(line)
            w.newLine()
            w.flush()
            if (!quiet) LogBus.append("> $line")
            true
        } catch (t: Throwable) {
            LogBus.append("[系统] 命令发送失败: ${t.message}")
            false
        }
    }

    fun killNow() {
        runCatching { process?.destroyForcibly() }
    }

    private fun stripAnsi(s: String): String =
        s.replace(Regex("\u001B\\[[;\\d]*[ -/]*[@-~]"), "").replace(Regex("\u001B\\][^\u0007]*\u0007"), "")

    /** Process.pid() 在部分 android.jar / Kotlin 组合下解析不到，用反射兜底 */
    private fun pidOf(p: Process): Int {
        runCatching {
            val m = p.javaClass.getMethod("pid")
            (m.invoke(p) as Number).toInt()
        }.getOrNull()?.let { if (it > 0) return it }

        runCatching {
            var c: Class<*>? = p.javaClass
            while (c != null) {
                val f = runCatching { c!!.getDeclaredField("pid") }.getOrNull()
                if (f != null) {
                    f.isAccessible = true
                    val v = (f.get(p) as Number).toInt()
                    if (v > 0) return v
                }
                c = c!!.superclass
            }
        }

        // 最后一招：直接问内核——同 UID 的子进程 cmdline 里一定有 jar 路径
        return findChildPid()
    }

    /**
     * 扫 /proc 找我们的 java 子进程。hidepid 只挡别的 UID，
     * 自己拉起来的进程（同 UID）是能看到的，所以这条路比反射稳。
     */
    fun findChildPid(): Int {
        val self = android.os.Process.myPid()
        val jar = runCatching { ConfigRepo.jarFile(App.instance).absolutePath }.getOrNull()
        val dirs = runCatching { File("/proc").list() }.getOrNull() ?: return -1
        for (name in dirs) {
            if (name.isEmpty() || !name.all { it.isDigit() }) continue
            val cand = name.toInt()
            if (cand == self) continue
            val cmd = runCatching {
                File("/proc/$name/cmdline").readBytes()
                    .toString(Charsets.UTF_8).replace('\u0000', ' ')
            }.getOrNull() ?: continue
            if (cmd.isBlank()) continue
            if (jar != null && cmd.contains(jar)) return cand
            if (cmd.contains("ZenithProxy.jar")) return cand
        }
        return -1
    }

    /** pid 丢过（反射失败）时补一次，Stats 会在采样前调用 */
    fun ensurePid() {
        if (pid > 0 || !isAlive) return
        val p = findChildPid()
        if (p > 0) pid = p
    }
}
