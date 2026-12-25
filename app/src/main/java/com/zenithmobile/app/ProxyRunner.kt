package com.zenithmobile.app

import android.content.Context
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 代理进程。
 *
 * 1.3.4 起支持多账号同时运行：一个账号 = 一个 JVM 进程 + 一个工作目录 + 一个监听端口。
 *
 * 结构上拆成两层：
 *  - [Engine]：单个账号的进程实体（进程、stdin、状态）；
 *  - 本对象：实例表 + 兼容层。所有旧的 `ProxyRunner.isAlive` / `state` / `command`
 *    现在都落到「当前作用域里那个账号」（[Scope.current]，默认是正在查看的账号），
 *    所以 UI、ServerChat、AutoLogin 这些调用点一行都不用改；
 *    后台泵输出、采样这些多实例并行的线程，进来先 `Scope.with(id) { … }` 就各归各的。
 */
object ProxyRunner {

    enum class State { STOPPED, STARTING, RUNNING, STOPPING }

    private val engines = ConcurrentHashMap<String, Engine>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun engine(id: String = Scope.current()): Engine = engines.getOrPut(id) { Engine(id) }

    fun all(): List<Engine> = engines.values.toList()

    fun isRunning(id: String): Boolean = engine(id).isAlive

    fun runningIds(): List<String> = engines.filterValues { it.isAlive }.keys.toList()

    fun anyAlive(): Boolean = engines.values.any { it.isAlive }

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)
    internal fun notifyChanged() = listeners.toList().forEach { runCatching { it() } }

    // ---------------- 兼容层：都作用于 Scope.current() ----------------

    val state: State get() = engine().state
    val isAlive: Boolean get() = engine().isAlive
    val startedAt: Long get() = engine().startedAt
    val pid: Int get() = engine().pid
    val exitCode: Int? get() = engine().exitCode

    fun start(ctx: Context): Result<Unit> = engine().start(ctx)

    fun stop() = engine().stop()

    fun command(line: String, quiet: Boolean = false): Boolean = engine().command(line, quiet)

    fun killNow() = engine().killNow()

    fun ensurePid() {
        engines.values.forEach { it.ensurePid() }
    }

    fun stopAll() {
        engines.values.forEach { runCatching { it.stop() } }
    }

    /** 单账号的进程实体 */
    class Engine(val accountId: String) {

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

        @Volatile
        var lastError: String? = null
            private set

        /** 这次退出是不是我们（用户）要求的；不是的话按崩溃处理 */
        @Volatile
        private var stopRequested = false

        /** 正在重启：旧进程退出时不要收服务，马上还要起新的 */
        @Volatile
        private var restarting = false

        @Volatile
        private var process: Process? = null
        @Volatile
        private var stdin: BufferedWriter? = null

        val isAlive: Boolean get() = process?.isAlive == true

        @Synchronized
        fun start(ctx: Context): Result<Unit> {
            if (isAlive) return Result.failure(IllegalStateException("这个账号已经在运行"))

            // ★ 端口冲突要在起进程之前挡住：两个账号都用 25565 时，
            //   第二个 JVM 会 bind 失败然后自己退出，日志里只有一堆看不懂的报错。
            val port = Scope.with(accountId) { Prefs.bindPort }
            val clash = engines.values.firstOrNull {
                it !== this && it.isAlive && Scope.with(it.accountId) { Prefs.bindPort } == port
            }
            if (clash != null) {
                val name = Accounts.labelOf(clash.accountId)
                return Result.failure(IllegalStateException("端口 $port 正被「$name」占用，先停掉它或改端口"))
            }

            if (!RuntimeManager.isInstalled(ctx)) {
                return Result.failure(IllegalStateException("运行环境还没装好"))
            }
            if (!ConfigRepo.jarFile(ctx).exists()) {
                return Result.failure(IllegalStateException("ZenithProxy.jar 不存在，请重新安装"))
            }

            return Scope.with(accountId) {
                try {
                    ConfigRepo.apply(ctx)
                    val dir = ConfigRepo.dir(ctx)
                    val logDir = File(dir, "log")
                    if (!logDir.exists()) logDir.mkdirs()

                    val cmd = buildCommand(ctx)
                    LogBus.append("[系统] " + cmd.joinToString(" ") { if (it.contains(" ")) "\"$it\"" else it })

                    stopRequested = false
                    // 新进程 = 新会话，进服后要重新发登录指令
                    AutoLogin.reset(accountId)
                    state = State.STARTING
                    exitCode = null
                    lastError = null
                    notifyChanged()

                    val pb = ProcessBuilder(cmd)
                        .directory(dir)
                        .redirectErrorStream(true)
                    val libDir = File(RuntimeManager.jreDir(ctx), "lib")
                    val env = pb.environment()
                    env["LD_LIBRARY_PATH"] = "${libDir.absolutePath}:${File(libDir, "server").absolutePath}"
                    env["JAVA_HOME"] = RuntimeManager.jreDir(ctx).absolutePath
                    val p = pb.start()
                    process = p
                    pid = pidOf(ctx, p)
                    startedAt = System.currentTimeMillis()
                    stdin = BufferedWriter(OutputStreamWriter(p.outputStream, Charsets.UTF_8))

                    Thread({ Scope.with(accountId) { pumpOutput(ctx, p) } }, "zenith-out-$accountId")
                        .apply { isDaemon = true }.start()
                    Thread({ Scope.with(accountId) { watchExit(ctx, p) } }, "zenith-wait-$accountId")
                        .apply { isDaemon = true }.start()

                    Result.success(Unit)
                } catch (t: Throwable) {
                    state = State.STOPPED
                    lastError = t.message
                    notifyChanged()
                    Result.failure(t)
                }
            }
        }

        private fun buildCommand(ctx: Context): List<String> {
            val cache = File(ctx.cacheDir, "zenith-tmp-$accountId").apply { mkdirs() }
            return listOf(
                RuntimeManager.javaBin(ctx).absolutePath,
                // 堆起始给小一点：手机内存紧张，起得也快；上限仍由用户设
                "-Xms32m",
                "-Xmx${effectiveHeapMb(ctx, Prefs.maxHeapMb)}m",
                // 代理会开几十个线程，默认 1MB 栈太奢侈，512k 足够（线程里都是浅调用）
                "-Xss512k",
                // SerialGC：单核小堆比 G1 省内存也省电，官方 launcher 也是这个选择
                "-XX:+UseSerialGC",
                "-XX:MaxMetaspaceSize=192m",
                "-XX:+ExitOnOutOfMemoryError",
                "-Dfile.encoding=UTF-8",
                "-Djava.io.tmpdir=${cache.absolutePath}",
                "-Djava.awt.headless=true",
                "-Djline.terminal=dumb",
                "-Dorg.jline.terminal.dumb=true",
                "-Dio.netty.transport.noNative=true",
                // ★ 给每个实例打个记号：/proc 里靠它把 pid 认回来
                //   （多开时 jar 路径是同一个，不能再拿命令行里有没有 jar 来判断）
                "-Dzenith.account=$accountId"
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
                        if (line.isNotBlank()) LogBus.append(line, accountId)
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

        private fun watchExit(ctx: Context, p: Process) {
            val code = runCatching { p.waitFor() }.getOrDefault(-999)
            val byUser: Boolean
            val again: Boolean
            synchronized(this) {
                // 等退出这段时间里可能已经又起了一个新进程，别把新的状态冲掉
                if (process !== p) return
                byUser = stopRequested
                again = restarting
                exitCode = code
                state = State.STOPPED
                pid = -1
                process = null
                runCatching { stdin?.close() }
                stdin = null
            }
            LogBus.append("[系统] 进程已退出（exit=$code）", accountId)
            notifyChanged()
            if (again) return
            ProxyService.onAccountExit(App.instance, accountId, code, byUser)
        }

        /**
         * 停掉再起。等旧进程真正退出才启动，不靠固定延时猜：
         * 代理收尾最长要 8 秒，写死 2.5 秒会撞上「这个账号已经在运行」，结果停了却没起来。
         */
        fun restart(ctx: Context) {
            if (restarting) return
            restarting = true
            val app = ctx.applicationContext
            Thread({
                try {
                    stop()
                    var waited = 0
                    while (isAlive && waited < 15_000) {
                        Thread.sleep(100)
                        waited += 100
                    }
                    // 让 watchExit 先跑完收尾
                    while (state != State.STOPPED && waited < 16_000) {
                        Thread.sleep(50)
                        waited += 50
                    }
                } catch (_: InterruptedException) {
                } finally {
                    ProxyService.startOne(app, accountId)
                    restarting = false
                }
            }, "zenith-restart-$accountId").apply { isDaemon = true }.start()
        }

        fun stop() {
            val p = process ?: return
            if (!p.isAlive) return
            stopRequested = true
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
            // 用户在终端里手打 stop 也算「我要停」，不然保活会当成崩溃又拉起来
            if (line.trim().equals("stop", ignoreCase = true)) stopRequested = true
            return try {
                w.write(line)
                w.newLine()
                w.flush()
                if (!quiet) LogBus.append("> $line", accountId)
                true
            } catch (t: Throwable) {
                LogBus.append("[系统] 命令发送失败: ${t.message}", accountId)
                false
            }
        }

        fun killNow() {
            stopRequested = true
            runCatching { process?.destroyForcibly() }
        }

        fun ensurePid() {
            if (pid > 0 || !isAlive) return
            val p = findChildPid(accountId)
            if (p > 0) pid = p
        }

        private fun pidOf(ctx: Context, p: Process): Int {
            runCatching {
                val m = p.javaClass.getMethod("pid")
                (m.invoke(p) as Number).toInt()
            }.getOrNull()?.let { if (it > 0) return it }
            return findChildPid(accountId)
        }
    }

    /**
     * 按设备内存给堆设上限：总内存的 1/4，夹在 192~2048 MB，再和用户设置取小。
     * 12G 机器上还是用户设多少就是多少；4G 老机器上不会被 2G 的堆拖死。
     */
    fun effectiveHeapMb(ctx: Context, wanted: Int): Int {
        val totalMb = runCatching {
            val am = ctx.getSystemService(android.app.ActivityManager::class.java)
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            (mi.totalMem / 1048576L).toInt()
        }.getOrDefault(4096)
        val cap = (totalMb / 4).coerceIn(192, 2048)
        return minOf(wanted.coerceIn(192, 2048), cap)
    }

    /**
     * 清理"孤儿进程"：App 进程被系统杀掉后，它拉起来的 java 往往还活着，
     * 占着端口和内存，下次启动就会 bind 失败。启动前扫一遍 /proc，
     * 凡命令行里有我们 jar 路径、但不属于当前引擎的，一律 kill。
     */
    fun sweepOrphans(ctx: Context): Int {
        // 活着的实例先把 pid 认全，否则认不出来的那个会被当成孤儿误杀
        ensurePid()
        val alive = engines.values.filter { it.isAlive }.map { it.pid }.filter { it > 0 }.toSet()
        val self = android.os.Process.myPid()
        val jar = runCatching { ConfigRepo.jarFile(ctx).absolutePath }.getOrNull() ?: return 0
        var killed = 0
        val dirs = runCatching { File("/proc").list() }.getOrNull() ?: return 0
        for (name in dirs) {
            if (name.isEmpty() || !name.all { it.isDigit() }) continue
            val pid = name.toInt()
            if (pid == self || pid in alive) continue
            val cmd = runCatching {
                File("/proc/$name/cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ')
            }.getOrNull() ?: continue
            if (!cmd.contains(jar) || !cmd.contains("zenith.account=")) continue
            runCatching { android.os.Process.killProcess(pid) }
            killed++
        }
        if (killed > 0) LogBus.append("[系统] 清理了 $killed 个上次残留的代理进程")
        return killed
    }

    private fun stripAnsi(s: String): String =
        s.replace(Regex("\u001B\\[[;\\d]*[ -/]*[@-~]"), "").replace(Regex("\u001B\\][^\u0007]*\u0007"), "")

    /**
     * 扫 /proc 找某个账号的 java 子进程。
     *
     * 多开时所有实例跑的是同一个 jar，没法再用「cmdline 里有没有 jar」区分，
     * 所以启动参数里加了 `-Dzenith.account=<id>`，这里按它认人。
     */
    fun findChildPid(accountId: String): Int {
        val self = android.os.Process.myPid()
        val mark = "zenith.account=$accountId "   // 带空格，避免前缀相同的 id 认错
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
            if (cmd.contains(mark)) return cand
        }
        return -1
    }
}
