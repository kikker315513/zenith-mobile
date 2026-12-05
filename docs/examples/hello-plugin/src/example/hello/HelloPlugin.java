package example.hello;

import com.zenith.plugin.api.PluginAPI;
import com.zenith.plugin.api.ZenithProxyPlugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 最小可用示例：一个开关 + 一个数字，值从 App 面板写进 panel.json，
 * 插件每秒看一眼文件，变了就立刻按新值干活，并把心跳写进 hello.json。
 *
 * 这个文件只用 JDK 自带的东西，不依赖任何第三方库。
 */
public final class HelloPlugin implements ZenithProxyPlugin {

    /** 必须和 zenithproxy.plugin.json 里的 id 一致：面板就写在这个目录下 */
    private static final String ID = "hello-zenith";

    private static final Pattern REV = Pattern.compile("\"__rev\"\\s*:\\s*(\\d+)");
    private static final Pattern ENABLED = Pattern.compile("\"enabled\"\\s*:\\s*(true|false)");
    private static final Pattern INTERVAL = Pattern.compile("\"interval\"\\s*:\\s*(\\d+)");

    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private volatile int intervalSec = 10;

    private volatile String lastPanelText = "";

    private Path pluginDir;
    private Path panelFile;
    private Path stateFile;

    @Override
    public void onLoad(PluginAPI api) {
        // 代理的工作目录就是 App 私有目录下的 zenith/，插件目录在它下面的 plugins/<id>/
        Path cwd = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath();
        pluginDir = cwd.resolve("plugins").resolve(ID);
        panelFile = pluginDir.resolve("panel.json");
        stateFile = pluginDir.resolve("hello.json");

        api.getLogger().info("[hello] 已加载，工作目录=" + cwd + "，插件目录=" + pluginDir);

        Thread worker = new Thread(() -> loop(api), "hello-zenith");
        worker.setDaemon(true);
        worker.start();
    }

    private void loop(PluginAPI api) {
        long seq = 0;
        long lastWrite = 0;
        while (!Thread.currentThread().isInterrupted()) {
            reload(api);

            long now = System.currentTimeMillis();
            if (enabled.get() && now - lastWrite >= intervalSec * 1000L) {
                seq++;
                write(api, seq);
                lastWrite = now;
            }

            try {
                Thread.sleep(1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * 面板文件变了就重读。App 每次写入都会把 __rev 加一，
     * 所以比整个文件内容是最省事的做法（文件很小，一秒一次无所谓）。
     */
    private void reload(PluginAPI api) {
        if (!Files.isReadable(panelFile)) {
            return; // 用户还没打开过面板，先按默认值跑
        }
        String text = read(panelFile);
        if (text.isEmpty() || text.equals(lastPanelText)) {
            return;
        }
        lastPanelText = text;

        boolean newEnabled = matchBool(ENABLED, text, enabled.get());
        int newInterval = Math.max(1, Math.min(300, matchInt(INTERVAL, text, intervalSec)));
        int rev = matchInt(REV, text, 0);

        enabled.set(newEnabled);
        intervalSec = newInterval;
        api.getLogger().info("[hello] 配置更新 rev=" + rev
                + " enabled=" + newEnabled + " interval=" + newInterval + "s");
    }

    private void write(PluginAPI api, long seq) {
        try {
            Files.createDirectories(pluginDir);
            String json = "{\"seq\":" + seq
                    + ",\"interval\":" + intervalSec
                    + ",\"at\":" + System.currentTimeMillis() + "}";
            Path tmp = pluginDir.resolve("hello.json.tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            // 先写临时文件再原子改名：App 永远读不到写了一半的 JSON
            Files.move(tmp, stateFile,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            api.getLogger().warn("[hello] 写状态失败：" + e.getMessage());
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static boolean matchBool(Pattern p, String text, boolean def) {
        Matcher m = p.matcher(text);
        return m.find() ? Boolean.parseBoolean(m.group(1)) : def;
    }

    private static int matchInt(Pattern p, String text, int def) {
        Matcher m = p.matcher(text);
        if (!m.find()) {
            return def;
        }
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
