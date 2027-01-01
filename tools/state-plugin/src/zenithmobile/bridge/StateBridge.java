package zenithmobile.bridge;

import com.zenith.Globals;
import com.zenith.Proxy;
import com.zenith.cache.data.PlayerCache;
import com.zenith.cache.data.entity.EntityCache;
import com.zenith.cache.data.entity.EntityPlayer;
import com.zenith.cache.data.tab.TabListCache;
import com.zenith.plugin.api.PluginAPI;
import com.zenith.plugin.api.ZenithProxyPlugin;
import org.geysermc.mcprotocollib.protocol.data.game.PlayerListEntry;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 把代理内存里的玩家状态每秒写一份 JSON，给手机端 App 读。
 *
 * 为什么需要这个插件：MC 的 tab list 里没有血量，代理的 status 命令也不输出饱食度，
 * 这两个值只存在于代理的 PlayerCache 里。插件跑在代理进程内，能直接读到。
 *
 * 1.1.0 新增：
 *  - name：自己的游戏名（App 用它过滤别人的死亡播报）；
 *  - near：128 格内的玩家（名字 + 距离 + 坐标），App 拿去做"有人靠近"提醒和白名单。
 * 1.2.0 新增：
 *  - cpu / rss / threads：进程自己的 CPU 占用、常驻内存、线程数。
 *    在 JVM 内部读自身 CPU 时间（clock_gettime），不经过 /proc/&lt;pid&gt;，
 *    所以 Android 10+ 卡跨进程 /proc 也照样能读到 —— App 从外面读会一直是"受限"。
 * 1.3.0 新增：
 *  - q：队列状态。以前 App 只能从日志里正则抓 "Position in queue"，既慢又不全；
 *    代理自己就在队列里，Proxy#getQueuePosition / isInQueue 才是准确来源。
 *    q.inQueue 为 false 且 q.connected 为 true，就是已经进服了。
 * 1.4.0 新增：
 *  - 修地图画变空白 / 变黑，见 {@link MapKeeper}。
 */
public final class StateBridge implements ZenithProxyPlugin {

    /** 写多少格以内的玩家。App 端还会再按用户设的半径过滤一次 */
    private static final double NEAR_RADIUS = 128.0;
    private static final int NEAR_LIMIT = 12;

    private final int cores = Runtime.getRuntime().availableProcessors();
    private long lastCpuNs = -1L;
    private long lastCpuAt = 0L;
    private double lastCpuPct = -1.0;

    @Override
    public void onLoad(PluginAPI api) {
        System.out.println("[ZenithBridge] state bridge loaded");
        try {
            MapKeeper.install();
        } catch (Throwable e) {
            // 换了别的代理版本、接口对不上时只少这个功能，状态照写
            System.out.println("[ZenithBridge] map keeper disabled: " + e);
        }
        Thread t = new Thread(this::loop, "zenith-state-bridge");
        t.setDaemon(true);
        t.start();
    }

    private void loop() {
        while (true) {
            try {
                writeOnce();
            } catch (Throwable ignored) {
                // 代理刚启动、还没连上服务器时缓存是空的，正常现象
            }
            try {
                Thread.sleep(1000L);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void writeOnce() throws Exception {
        PlayerCache pc = Globals.CACHE.getPlayerCache();
        EntityPlayer p = pc == null ? null : pc.getThePlayer();
        boolean connected = p != null && pc.isClientLoaded();

        StringBuilder sb = new StringBuilder(896);
        sb.append("{\"ts\":").append(System.currentTimeMillis());
        appendProcStats(sb);
        appendQueue(sb);

        if (p == null) {
            sb.append(",\"online\":false,\"near\":[]}");
        } else {
            sb.append(",\"online\":").append(connected);
            sb.append(",\"name\":\"").append(esc(selfName(p))).append('"');
            sb.append(",\"x\":").append(num(p.getX()));
            sb.append(",\"y\":").append(num(p.getY()));
            sb.append(",\"z\":").append(num(p.getZ()));
            Float health = p.getHealth();
            sb.append(",\"health\":").append(health == null ? "null" : num(health));
            sb.append(",\"food\":").append(p.getFood());
            Float sat = p.getSaturation();
            sb.append(",\"saturation\":").append(sat == null ? "null" : num(sat));
            sb.append(",\"level\":").append(p.getLevel());
            sb.append(",\"xp\":").append(p.getTotalExperience());
            sb.append(",\"alive\":").append(p.isAlive());
            appendNear(sb, p);
            sb.append('}');
        }

        Path dir = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath();
        Path target = dir.resolve("zn-state.json");
        Path tmp = dir.resolve("zn-state.json.tmp");
        Files.write(tmp, sb.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * 进程自身的 CPU / 内存 / 线程。
     *
     * CPU 用 com.sun.management.OperatingSystemMXBean#getProcessCpuTime（内核 clock_gettime，
     * 不是读 /proc），所以不受 Android 对 /proc/&lt;pid&gt; 的限制影响；反射调用是为了
     * 万一某个精简 JRE 没带 jdk.management 时不至于整段挂掉。
     */
    private void appendProcStats(StringBuilder sb) {
        long ns = processCpuNanos();
        long now = System.currentTimeMillis();

        if (ns >= 0) {
            if (lastCpuNs >= 0 && now > lastCpuAt) {
                double delta = ns - lastCpuNs;
                double elapsedNs = (now - lastCpuAt) * 1_000_000.0;
                if (delta >= 0 && elapsedNs > 0) {
                    lastCpuPct = delta / (elapsedNs * cores) * 100.0;
                }
            } else {
                lastCpuPct = 0.0;   // 第一秒没有差值
            }
            lastCpuNs = ns;
            lastCpuAt = now;
        }

        sb.append(",\"cpu\":").append(lastCpuPct < 0 ? "-1" : num(lastCpuPct));

        double rss = 0.0;
        int threads = 0;
        try {
            for (String line : Files.readAllLines(
                Path.of("/proc/self/status"), StandardCharsets.UTF_8)) {
                if (line.startsWith("VmRSS:")) {
                    rss = digits(line) / 1024.0;          // kB → MB
                } else if (line.startsWith("Threads:")) {
                    threads = (int) digits(line);
                }
            }
        } catch (Throwable ignored) {
            // /proc/self 正常都能读，读不到就走内存兜底
        }
        if (rss <= 0) {
            Runtime rt = Runtime.getRuntime();
            rss = (rt.totalMemory() - rt.freeMemory()) / 1048576.0;
        }
        if (threads <= 0) threads = Thread.activeCount();

        sb.append(",\"rss\":").append(num(rss));
        sb.append(",\"threads\":").append(threads);
    }

    /**
     * 队列状态，全部取代理自己的内存字段，不做任何网络请求。
     *
     * 排队时 thePlayer 还是 null（还没 login 完成），所以这段必须写在 player 判断之外，
     * 否则"排队中"反而拿不到位置。
     *
     * inQueue    正在排队（Proxy 收到 QueueStartEvent 后置 true，QueueCompleteEvent 后置 false）
     * position   队列位置；刚进队列的瞬间是 0，等服务器第一次播报才有值
     * prio       是否优先队列（2b2t 的 paid queue）
     * total      全服排队人数；Queue.getQueueStatus() 未初始化时给 -1
     * waitSec    按 2b2t.vc 的 ETA 公式估算的等待秒数；公式没准备好时给 -1（会 NPE，必须兜住）
     * onlineSec  累计在线秒数，进服之后用来显示"已进入 · 在线多久"
     * connected  客户端会话是否已连上目标服务器
     */
    private static void appendQueue(StringBuilder sb) {
        try {
            Proxy px = Proxy.getInstance();
            if (px == null) {
                sb.append(",\"q\":null");
                return;
            }
            boolean inQueue = px.isInQueue();
            int pos = px.getQueuePosition();
            boolean prio = px.isPrio();

            int total = -1;
            try {
                com.zenith.feature.queue.QueueStatus qs =
                    com.zenith.feature.queue.Queue.getQueueStatus();
                if (qs != null) total = prio ? qs.prio() : qs.regular();
            } catch (Throwable ignored) {
                // 队列状态还没拉过一次
            }

            long wait = -1L;
            if (inQueue && pos > 0) {
                try {
                    wait = com.zenith.feature.queue.Queue.getQueueWait(pos);
                    if (wait < 0 || wait > 86400L * 7) wait = -1L;
                } catch (Throwable ignored) {
                    // ETA 公式未加载时会 NPE，忽略即可
                }
            }

            long online = -1L;
            try {
                online = px.getOnlineTimeSeconds();
            } catch (Throwable ignored) {
            }

            sb.append(",\"q\":{\"in\":").append(inQueue)
                .append(",\"pos\":").append(pos)
                .append(",\"prio\":").append(prio)
                .append(",\"total\":").append(total)
                .append(",\"wait\":").append(wait)
                .append(",\"online\":").append(online)
                .append(",\"conn\":").append(px.isConnected())
                .append('}');
        } catch (Throwable t) {
            sb.append(",\"q\":null");
        }
    }

    private static long digits(String line) {
        StringBuilder d = new StringBuilder(8);
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c >= '0' && c <= '9') d.append(c);
        }
        if (d.length() == 0) return 0L;
        try {
            return Long.parseLong(d.toString());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static long processCpuNanos() {
        try {
            Object bean = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            Class<?> iface = Class.forName("com.sun.management.OperatingSystemMXBean");
            Object v = iface.getMethod("getProcessCpuTime").invoke(bean);
            if (v instanceof Long && ((Long) v) >= 0) return (Long) v;
        } catch (Throwable ignored) {
            // 没有 jdk.management 的精简 JRE
        }
        // 兜底：自己的 /proc/self/stat（进程读自己不受 SELinux 限制），HZ 固定 100
        try {
            String s = new String(
                Files.readAllBytes(Path.of("/proc/self/stat")), StandardCharsets.UTF_8);
            int idx = s.lastIndexOf(')');
            if (idx <= 0) return -1L;
            String[] f = s.substring(idx + 2).trim().split("\\s+");
            long ut = Long.parseLong(f[11]);
            long st = Long.parseLong(f[12]);
            return (ut + st) * 10_000_000L;   // 1 tick = 10 ms
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    /** 自己的名字在 tab list 里，按自己的 UUID 查 */
    private static String selfName(EntityPlayer p) {
        try {
            TabListCache tl = Globals.CACHE.getTabListCache();
            if (tl == null || p.getUuid() == null) return "";
            Optional<PlayerListEntry> e = tl.get(p.getUuid());
            if (e.isPresent()) {
                String n = e.get().getName();
                if (n != null) return n;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 附近玩家：名字从 tab list 按 UUID 查，查不到就给个兜底名 */
    private static void appendNear(StringBuilder sb, EntityPlayer self) {
        EntityCache ec = Globals.CACHE.getEntityCache();
        TabListCache tl = Globals.CACHE.getTabListCache();
        List<EntityPlayer> list = new ArrayList<>();
        try {
            if (ec != null) {
                for (EntityPlayer other : ec.getPlayers().values()) {
                    if (other == null || other == self || other.isSelfPlayer()) continue;
                    double dx = other.getX() - self.getX();
                    double dy = other.getY() - self.getY();
                    double dz = other.getZ() - self.getZ();
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d <= NEAR_RADIUS) list.add(other);
                }
            }
        } catch (Throwable ignored) {
            // 缓存被重置时 getPlayers 可能并发修改，这一秒跳过就行
        }

        list.sort(Comparator.comparingDouble(o ->
            Math.abs(o.getX() - self.getX()) + Math.abs(o.getZ() - self.getZ())));
        if (list.size() > NEAR_LIMIT) list = list.subList(0, NEAR_LIMIT);

        sb.append(",\"near\":[");
        boolean first = true;
        for (EntityPlayer other : list) {
            double dx = other.getX() - self.getX();
            double dy = other.getY() - self.getY();
            double dz = other.getZ() - self.getZ();
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            String name = "未知玩家";
            try {
                if (tl != null && other.getUuid() != null) {
                    Optional<PlayerListEntry> e = tl.get(other.getUuid());
                    if (e.isPresent() && e.get().getName() != null && !e.get().getName().isEmpty()) {
                        name = e.get().getName();
                    }
                }
            } catch (Throwable ignored) {
            }
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"name\":\"").append(esc(name)).append('"');
            sb.append(",\"d\":").append(num(d));
            sb.append(",\"x\":").append(num(other.getX()));
            sb.append(",\"y\":").append(num(other.getY()));
            sb.append(",\"z\":").append(num(other.getZ()));
            sb.append('}');
        }
        sb.append(']');
    }

    private static String num(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "0";
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
