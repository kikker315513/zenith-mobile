package com.zenithmobile.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.SystemClock
import java.io.File

/** 一次性能采样，全部来自 /proc 与系统 API，不需要 root */
data class Sample(
    val cpuPercent: Double,
    val procRssMb: Double,
    val sysUsedMb: Double,
    val sysTotalMb: Double,
    val rxKbPerSec: Double,
    val txKbPerSec: Double,
    val batteryTempC: Double,
    val batteryPercent: Int,
    val uptimeSec: Long,
    val threadCount: Int,
    val cpuNote: String = ""
) {
    val sysUsedPercent: Double get() = if (sysTotalMb <= 0) 0.0 else sysUsedMb / sysTotalMb * 100
    val cpuKnown: Boolean get() = cpuPercent >= 0
}

/**
 * 性能采样。
 *
 * CPU 这块在 Android 上很容易读失败：不同 ROM 对 /proc/<pid> 的 SELinux 策略不一样，
 * /proc/<pid>/stat 读不到时整块就会变成 0。所以这里做了四级兜底：
 *   1. /proc/<pid>/stat             （标准 utime+stime）
 *   2. /proc/<pid>/task/<pid>/stat  （同上，路径不同）
 *   3. /proc/<pid>/schedstat        （累计运行纳秒，最不容易被拦）
 *   4. /proc/<pid>/task/&#42;/schedstat （按线程累加）
 * 全失败时返回 -1，界面显示「受限」并给出原因，而不是假装 0%。
 */
object Stats {

    private const val UNKNOWN = -1.0

    private var lastPid = -1
    private var lastProcTicks = 0L
    private var lastTotalTicks = 0L
    private var lastNs = 0L
    private var lastNsAt = 0L
    private var lastRx = 0L
    private var lastTx = 0L
    private var lastAt = 0L

    private val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    fun sample(ctx: Context): Sample {
        // pid 有时会因反射失败而拿不到，这里补一次，否则 CPU / 内存整块都是空的
        if (ProxyRunner.pid <= 0 && ProxyRunner.isAlive) ProxyRunner.ensurePid()
        val pid = ProxyRunner.pid
        val now = SystemClock.elapsedRealtime()

        var cpu = UNKNOWN
        var rss = 0.0
        var threads = 0
        var note = ""

        if (pid > 0) {
            if (!File("/proc/$pid").exists()) {
                // 进程刚退出，pid 还没被清掉
                resetProcBaselines()
                note = "进程已退出"
            } else {
                if (pid != lastPid) {
                    resetProcBaselines()
                    lastPid = pid
                }

                val stat = readProcStat(pid)
                threads = stat.threads
                rss = readRssMb(pid)
                if (threads <= 0) threads = countThreads(pid)

                // 1) tick 方案
                if (stat.ticks != null) {
                    val total = totalCpuTicks()
                    if (total <= 0L) {
                        // /proc/stat 都被挡了，别硬凑 0%
                        if (note.isEmpty()) note = "系统不让读 /proc/stat，CPU 百分比读不到"
                    } else {
                        if (lastProcTicks > 0) {
                            val dt = total - lastTotalTicks
                            cpu = if (dt > 0)
                                (stat.ticks - lastProcTicks).toDouble() / dt * 100.0 else 0.0
                        } else {
                            cpu = 0.0   // 第一个采样点没有差值
                        }
                        lastProcTicks = stat.ticks
                        lastTotalTicks = total
                    }
                    lastNs = 0
                }

                // 2) schedstat 方案（tick 读不到时才用）
                if (stat.ticks == null) {
                    val ns = readCpuNs(pid)
                    if (ns != null) {
                        if (lastNs > 0 && lastNsAt > 0 && now > lastNsAt) {
                            val dNs = (ns - lastNs).coerceAtLeast(0)
                            val elapsedNs = (now - lastNsAt) * 1_000_000.0
                            cpu = dNs / (elapsedNs * cores) * 100.0
                        } else {
                            cpu = 0.0
                        }
                        lastNs = ns
                        lastNsAt = now
                    } else {
                        note = "系统限制了 /proc 读取，CPU 百分比读不到"
                    }
                }
            }
        } else {
            resetProcBaselines()
        }

        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val totalMb = mi.totalMem / 1048576.0
        val availMb = mi.availMem / 1048576.0

        val rx = TrafficStats.getTotalRxBytes().coerceAtLeast(0)
        val tx = TrafficStats.getTotalTxBytes().coerceAtLeast(0)
        var rxKb = 0.0
        var txKb = 0.0
        if (lastAt > 0 && now > lastAt) {
            val sec = (now - lastAt) / 1000.0
            rxKb = ((rx - lastRx) / 1024.0 / sec).coerceAtLeast(0.0)
            txKb = ((tx - lastTx) / 1024.0 / sec).coerceAtLeast(0.0)
        }
        lastRx = rx; lastTx = tx; lastAt = now

        var temp = 0.0
        var pct = -1
        runCatching {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent != null) {
                val t = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
                temp = t / 10.0
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (level >= 0 && scale > 0) pct = level * 100 / scale
            }
        }

        val up = if (ProxyRunner.startedAt > 0 && ProxyRunner.isAlive)
            (System.currentTimeMillis() - ProxyRunner.startedAt) / 1000 else 0L

        return Sample(
            cpuPercent = if (cpu < 0) UNKNOWN else cpu.coerceIn(0.0, 100.0),
            procRssMb = rss,
            sysUsedMb = totalMb - availMb,
            sysTotalMb = totalMb,
            rxKbPerSec = rxKb,
            txKbPerSec = txKb,
            batteryTempC = temp,
            batteryPercent = pct,
            uptimeSec = up,
            threadCount = threads,
            cpuNote = note
        )
    }

    private fun resetProcBaselines() {
        lastPid = -1
        lastProcTicks = 0
        lastTotalTicks = 0
        lastNs = 0
        lastNsAt = 0
    }

    private data class ProcStat(val ticks: Long?, val threads: Int)

    /** /proc/<pid>/stat：拿 utime+stime 与线程数 */
    private fun readProcStat(pid: Int): ProcStat {
        val paths = listOf("$pid/stat", "$pid/task/$pid/stat")
        for (p in paths) {
            val s = readProc(p) ?: continue
            val idx = s.lastIndexOf(')')
            if (idx <= 0) continue
            val f = s.substring(idx + 2).trim().split(Regex("\\s+"))
            // f[0]=state(3) … utime(14)=f[11], stime(15)=f[12], num_threads(20)=f[17]
            val ut = f.getOrNull(11)?.toLongOrNull() ?: continue
            val st = f.getOrNull(12)?.toLongOrNull() ?: continue
            val th = f.getOrNull(17)?.toIntOrNull() ?: 0
            return ProcStat(ut + st, th)
        }
        return ProcStat(null, 0)
    }

    /** /proc/<pid>/schedstat 第一个字段是累计 CPU 纳秒；按线程累加做兜底 */
    private fun readCpuNs(pid: Int): Long? {
        readProc("$pid/schedstat")?.let { line ->
            line.trim().split(' ').firstOrNull()?.toLongOrNull()?.let { return it }
        }
        val taskDir = File("/proc/$pid/task")
        val names = runCatching { taskDir.list() }.getOrNull() ?: return null
        var sum = 0L
        var ok = false
        names.forEach { t ->
            readProc("$pid/task/$t/schedstat")?.let { line ->
                line.trim().split(' ').firstOrNull()?.toLongOrNull()?.let {
                    sum += it
                    ok = true
                }
            }
        }
        return if (ok) sum else null
    }

    private fun readRssMb(pid: Int): Double {
        readProc("$pid/status")?.lineSequence()?.forEach { l ->
            if (l.startsWith("VmRSS:")) {
                val kb = l.filter { it.isDigit() }.toDoubleOrNull() ?: return@forEach
                return kb / 1024.0
            }
        }
        // 兜底：statm 第二列是常驻页数
        readProc("$pid/statm")?.trim()?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull()
            ?.let { return it * 4096.0 / 1048576.0 }
        return 0.0
    }

    private fun countThreads(pid: Int): Int =
        runCatching { File("/proc/$pid/task").list()?.size ?: 0 }.getOrDefault(0)

    private fun readProc(rel: String): String? = runCatching {
        File("/proc/$rel").readText()
    }.getOrNull()

    private fun totalCpuTicks(): Long {
        val line = readProc("stat")?.lineSequence()?.firstOrNull { it.startsWith("cpu ") }
            ?: return 0
        return line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }.sum()
    }

    fun formatUptime(sec: Long): String {
        if (sec <= 0) return "--"
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }
}
