# 给 Zenith Mobile 写插件

> 这份文档讲的是**插件**，不是改 App 本身。插件跑在 ZenithProxy 进程里（Java），
> 能读到代理内存里的血量、饱食度、队列位置，也能起线程、写文件、开本地端口；
> 写得好还能在 App 的插件页直接长出一个原生控制面板，不用写 HTML。

配套文件：

- [`docs/panel-spec-v1.md`](panel-spec-v1.md) —— 面板的完整字段与协议
- [`docs/examples/hello-plugin/`](examples/hello-plugin/) —— 一个能编译、能装、能跑的最小示例

> 范围：第 1–6 节（manifest、`onLoad`、线程、代理内部 API、文件通道）适用于所有构建；
> 第 7 节的面板入口（Panel Spec v1）实现于 1.3.x 的保活构建，当前 `main` 的 Compose 版
> 插件页还没有通用面板，只有 botctl 专属页面。

---

## 0. 三十秒版

1. 写一个类，`implements com.zenith.plugin.api.ZenithProxyPlugin`，在 `onLoad()` 里干活；
2. 把它和 `zenithproxy.plugin.json` 打进同一个 jar；
3. jar 丢进代理工作目录的 `plugins/`，**重启代理**；
4. 想要界面，在 `zenithproxy.plugin.json` 里多加一段 `panel`。

就这些。不需要 Gradle，`javac` + `jar` 两条命令就够。

---

## 1. 先准备两样东西

### JDK 21+

```bash
javac -version    # 要 21 或更高，推荐 25
```

插件本身编成 Java 21 字节码（`--release 21`）就够了，手机上的运行时是 JRE 25，能跑。
如果你编译时报 `class file has wrong version 66.0 / 67.0`，说明 javac 太旧，换 JDK 25。

### ZenithProxy.jar（编译时的 classpath）

插件要用代理的接口，编译时必须能看见它。三个来源，任选：

- 上游 [rfresh2/ZenithProxy releases](https://github.com/rfresh2/ZenithProxy/releases) 的 jar（版本尽量贴近 App 内置的 3.8.2）；
- 从内置版 APK 里抠出来（1.3.0 及更早的完整包才有）：

  ```bash
  unzip -p Zenith-Mobile-1.3.0-arm64.apk assets/ZenithProxy.jar > ZenithProxy.jar
  ```

- 自己构建仓库时放在 `app/src/main/assets/ZenithProxy.jar` 的那份。

> 这个 jar 有 60 MB，`.gitignore` 里已经排除，不会进仓库，也别塞进你自己的插件仓库。

---

## 2. 第一个插件：Hello

### 2.1 目录

```
hello-plugin/
├─ src/example/hello/HelloPlugin.java
├─ res/zenithproxy.plugin.json
├─ res/META-INF/services/com.zenith.plugin.api.ZenithProxyPlugin
└─ build.sh
```

### 2.2 manifest（jar 根目录，名字必须精确）

`zenithproxy.plugin.json`：

```json
{
  "entrypoint": "example.hello.HelloPlugin",
  "id": "hello-zenith",
  "version": "1.0.0",
  "description": "示例插件：一个开关 + 一个数字",
  "url": "https://github.com/you/hello-plugin",
  "authors": ["you"],
  "mcVersions": ["*"],
  "mixins": []
}
```

- `entrypoint` 是**全限定类名**，代理直接 `Class.forName` 它，所以类必须 public、有无参构造；
- `id` 有硬性规则：`[a-z][a-z0-9-_]{0,63}` —— 小写字母开头，只能有小写字母、数字、`-`、`_`。
  不合规的 id 会被代理直接拒绝加载；
- `mcVersions` 是**支持的 Minecraft 版本**，不是代理版本。写 `["*"]` 表示都行；
- `mixins` 留空数组。当前 App 的加载链路不走 mixin。

### 2.3 代码

```java
package example.hello;

import com.zenith.plugin.api.PluginAPI;
import com.zenith.plugin.api.ZenithProxyPlugin;

public final class HelloPlugin implements ZenithProxyPlugin {

    @Override
    public void onLoad(PluginAPI api) {
        api.getLogger().info("[hello] 加载了");

        Thread t = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                // 你的逻辑
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "hello-worker");
        t.setDaemon(true);   // 一定要 daemon，否则代理退不出去
        t.start();
    }
}
```

完整版（读面板配置、原子写状态文件）在
[`docs/examples/hello-plugin/src/example/hello/HelloPlugin.java`](examples/hello-plugin/src/example/hello/HelloPlugin.java)。

### 2.4 那个 `META-INF/services` 文件

内容只有一行，就是入口类名：

```
example.hello.HelloPlugin
```

代理的 `PluginManager` 是按 manifest 的 `entrypoint` 用 `Class.forName` 加载的，
这个文件不是加载的必需项。但带上没坏处（老的加载方式、以及某些工具链依赖它），
示例里保留了。

### 2.5 编译

```bash
cd docs/examples/hello-plugin
./build.sh /path/to/ZenithProxy.jar     # 不传就用 ../../../app/src/main/assets/ZenithProxy.jar
# 产出 build/hello-zenith.jar
```

核心就一行：

```bash
javac --release 21 -proc:none -encoding UTF-8 \
      -cp ZenithProxy.jar -d out $(find src -name '*.java')
cd out && jar --create --file ../hello-zenith.jar .
```

三个参数别省：

- `--release 21`：手机上的 JRE 25 能跑 21 字节码；用默认 target 编成 25 反而可能在别处跑不了；
- `-proc:none`：代理 jar 自带的注解处理器是给 Gradle 用的，命令行编译时跳过更省事；
- `-encoding UTF-8`：源码里有中文注释/字符串，不写会乱码甚至编译失败。

### 2.6 装到手机上

App 的「插件」页只接受两种输入，**不能直接选本地文件**：

| 输入 | 例子 |
|---|---|
| jar 直链 | `https://example.com/hello-zenith.jar` |
| GitHub 仓库 | `you/hello-plugin`（自动取 latest release 里的 `.jar`） |

所以本地调试要么在电脑上起个静态服务：

```bash
cd build && python -m http.server 8000
# 手机浏览器能打开 http://192.168.x.x:8000/hello-zenith.jar 就行
# App 里填这个地址
```

要么直接发一个 Release（推荐，见第 9 节）。

装完**重启代理**才加载。App 的插件页会显示 `● hello-zenith v1.0.0`。

### 2.7 看日志

`api.getLogger()` 和 `System.out` 都会进代理自己的输出，也就是 App 的日志/控制台页。
排查加载问题时，在日志里搜 `plugin`、`Plugin`、你的插件 id，以及
`Unable to read plugin metadata` / `does not implement ZenithProxyPlugin` 这两句。

---

## 3. 装着就有效果：几个能直接用的入口

这些是内置状态插件（`tools/state-plugin/`）实际在用的 API，跑在代理进程里才有意义：

```java
import com.zenith.Globals;
import com.zenith.Proxy;
import com.zenith.cache.data.PlayerCache;
import com.zenith.cache.data.entity.EntityPlayer;
import com.zenith.cache.data.entity.EntityCache;

// 自己的血量 / 饱食度 / 坐标 / 等级
PlayerCache pc = Globals.CACHE.getPlayerCache();
EntityPlayer me = pc.getThePlayer();
if (me != null && pc.isClientLoaded()) {
    float health = me.getHealth();
    int food = me.getFood();
    double x = me.getX(), y = me.getY(), z = me.getZ();
}

// 周围实体（找玩家、算距离）
EntityCache ec = Globals.CACHE.getEntityCache();

// 队列状态（排队第几位 / 是否已进服）
Proxy proxy = Proxy.getInstance();
int pos = proxy.getQueuePosition();
boolean inQueue = proxy.isInQueue();
```

代理的内部结构会随上游版本变。编译不过时，用 javap 现查，比翻文档快：

```bash
javap -cp ZenithProxy.jar com.zenith.Proxy | head -40
javap -cp ZenithProxy.jar com.zenith.Globals
```

---

## 4. 生命周期：只有 `onLoad`，没有 `onUnload`

- `onLoad(PluginAPI)` 在代理启动扫描插件时调用一次，**在加载线程里同步执行**。
  这里只做注册和起线程，别写 `Thread.sleep`、别做网络请求，否则会把代理启动卡住。
- 没有卸载回调。App 里「禁用」是改名 `x.jar` → `x.jar.disabled`，下次启动扫不到；
  运行中的插件不会被停掉。所以别指望热卸载，**改代码 → 换 jar → 重启代理**。
- 你起的线程一定要 `setDaemon(true)`。非 daemon 线程会让进程退不掉。
- 线程里所有异常自己兜住。未捕获异常只会杀掉那一个线程，不会让代理崩，
  但你的功能会静默消失，很难查。
- 插件和代理共用类加载器（`SharedApplicationClassLoader`）。别在静态字段里存
  「只初始化一次」的全局状态然后指望重启后还在。

---

## 5. `PluginAPI` 能做什么

| 方法 | 用途 |
|---|---|
| `getLogger()` | slf4j 的 `ComponentLogger`，输出进代理日志。**优先用它**，别用 `System.out` |
| `getPluginInfo()` | 拿到自己的 id / version / description（`PluginInfo` record） |
| `registerConfig(name, Class<T>)` | 注册一个配置类，代理负责读写 config 文件，返回实例 |
| `registerModule(Module)` | 注册一个代理模块（需要继承 `com.zenith.module.api.Module`） |
| `registerCommand(Command)` | 往代理控制台注册一条命令（`com.zenith.command.api.Command`） |

对大多数插件，`getLogger()` + 自己的线程 + 文件就够了；`registerConfig` / `registerModule`
属于「深度集成」，接口随上游变动较大，用之前先 `javap` 看清楚当前版本的签名：

```bash
javap -cp ZenithProxy.jar com.zenith.plugin.api.PluginAPI
```

---

## 6. 和 App 交换数据：走文件，别走别的

### 6.1 两个目录，别搞混

代理的工作目录（`System.getProperty("user.dir")`）是 App 的私有目录：

```
/data/data/com.zenithmobile.app/files/zenith/          ← user.dir
├─ config.json
├─ zn-state.json                                        ← 内置插件写的
└─ plugins/                                             ← 插件都在这
   ├─ hello-zenith-1.0.0.jar
   └─ hello-zenith/                                     ← App 给你的面板目录
      ├─ panel.json                                      ← App 写的配置
      └─ hello.json                                      ← 你写的状态（示例）
```

所以插件里拿自己的目录，**不要写死绝对路径**：

```java
Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath();
Path myDir = cwd.resolve("plugins").resolve("hello-zenith");  // 用你的 id
```

App 会在 `<plugins>/<id>/` 下建目录、写 `panel.json`；你写回去的状态文件也放这里，
两边都能看见。别去写 App 的 SharedPreferences —— 多进程下不可靠，而且格式是私有的。

### 6.2 写文件要原子

App 随时可能读你的文件。先写 `.tmp` 再 rename：

```java
Path tmp = myDir.resolve("hello.json.tmp");
Files.writeString(tmp, json, StandardCharsets.UTF_8);
Files.move(tmp, myDir.resolve("hello.json"),
        StandardCopyOption.REPLACE_EXISTING,
        StandardCopyOption.ATOMIC_MOVE);
```

直接 `writeString` 到目标文件，App 有一定概率读到半截 JSON。

### 6.3 内置插件就是这么干的

`tools/state-plugin/src/zenithmobile/bridge/StateBridge.java` 每秒把
血量/饱食度/坐标/附近玩家/CPU 写进 `zn-state.json`，App 侧 `PlayerState.kt` 读它。
这是目前最稳的「插件 → App」通道，可以直接抄。

---

## 7. 给插件做一个原生面板

App 1.2.0 起支持 **Panel Spec v1**：在 manifest 里加一段 `panel`，插件页就会出现
「面板」按钮，App 按 schema 画原生控件。完整规范见 [`panel-spec-v1.md`](panel-spec-v1.md)，
这里只讲最小可用。

### 7.1 L1：只写 schema，值走文件（推荐起点）

```json
"panel": {
  "spec": 1,
  "title": "示例插件",
  "desc": "开关 / 间隔",
  "stateFile": "panel.json",
  "schema": [
    { "type": "switch", "key": "enabled", "label": "启用", "default": true },
    { "type": "number", "key": "interval", "label": "间隔", "min": 1, "max": 300, "unit": "秒", "default": 10 }
  ]
}
```

- App 第一次打开面板时，会把 `default` 写进 `<plugins>/<id>/panel.json`；
- 用户改一个值，App 整文件原子替换，并把 `__rev` 加一；
- 你的插件每秒读一次文件，发现 `__rev` 变了就重载。用 `Files.readString` + 正则/JSON 都行，
  文件很小，开销可以忽略。

示例插件的 `reload()` 就是干这个的，可以直接抄。

`title` 和 `schema` 是必填的：**没有 title 就没有入口**，`schema` 里的条目
缺 `key` / `label`、`type` 不认识、`select` 没有 `options`，都会被静默跳过（页脚会提示几条不支持）。
第一次写建议只放一个 `switch`，确认入口出来了再加别的。

### 7.2 L2：加接口，改完立刻生效

需要实时状态、按钮、日志时，加 `api` 段，自己起一个只绑 `127.0.0.1` 的 HTTP 服务：

```json
"api": {
  "base": "http://127.0.0.1:{port}",
  "port": 18080,
  "read": "/ui/state",
  "write": "/ui/set",
  "action": "/ui/action",
  "log": "/ui/log"
}
```

四个路径的契约（全部 JSON、只监听本机）：

```
GET  /ui/state                → {"ok":true,"values":{"enabled":true},"stats":{"count":12}}
POST /ui/set   {"key":"interval","value":30}
                              → {"ok":true,"values":{"interval":30}}
POST /ui/action{"key":"reload"} → {"ok":true,"message":"已重载"}
GET  /ui/log?lines=100        → {"ok":true,"lines":["12:01 已连接"]}
```

写接口必须**同步生效**：返回 `ok:true` 时值已经落盘并起作用了，App 会立刻用返回值刷新界面。
失败返回 `{"ok":false,"error":"人话说明"}`，别返回堆栈 —— App 会原样弹给用户。

不用引框架，`ServerSocket` 手写几十行就够（只处理 `GET`/`POST` + `Content-Length`，
回 `Connection: close`）：

```java
ServerSocket ss = new ServerSocket(18080, 16, InetAddress.getLoopbackAddress());
Thread t = new Thread(() -> {
    while (true) {
        try (Socket c = ss.accept()) {
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
            String reqLine = in.readLine();                 // POST /ui/set HTTP/1.1
            int len = 0;
            for (String h; (h = in.readLine()) != null && !h.isEmpty(); ) {
                if (h.regionMatches(true, 0, "content-length:", 0, 15)) {
                    len = Integer.parseInt(h.substring(15).trim());
                }
            }
            char[] body = new char[len];
            int off = 0;
            while (off < len) off += in.read(body, off, len - off);

            String json = "{\"ok\":true,\"values\":{}}";
            byte[] out = json.getBytes(StandardCharsets.UTF_8);
            c.getOutputStream().write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/json; charset=UTF-8\r\n"
                    + "Content-Length: " + out.length + "\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            c.getOutputStream().write(out);
        } catch (Exception ignored) {
        }
    }
}, "hello-panel");
t.setDaemon(true);
t.start();
```

硬性约束：`api.base` 只允许 `http://127.0.0.1` 或 `http://localhost`，
其他地址在解析阶段就被丢掉了；端口要么写死，要么写进 `credsFile` 让 App 读。
`secret` 类型的值 App 不存副本，每次从 `/ui/state` 读。

### 7.3 通道怎么选

| 情况 | 用 |
|---|---|
| 纯配置，重启插件生效就行 | L1 文件 |
| 改了要立刻生效 / 显示运行数据 / 要按钮 / 要日志 | L2 HTTP |
| token、密码 | L2 + `type: "secret"` |

L2 时不要再写 L1 的 `panel.json`，两份值会打架；有 `api` 段就以接口为准。

---

## 8. 打包与版本

- **一个 jar 一个插件**。jar 根目录只能有一份 `zenithproxy.plugin.json`；
- `id` 一旦发布就**别改**：App 按 id 判断新旧，装同 id 的新版会自动删掉老 jar；
- `version` 用 `x.y.z`，App 的插件列表直接显示它；
- jar 里不要打包 `ZenithProxy.jar` 或 JRE —— 代理已经在 classpath 上了，重复打包只会让 jar 变肥；
- 第三方依赖要么 shaded 进 jar，要么确认代理里本来就有（Gson、Jackson、Netty、MCProtocolLib 等通常有）。

---

## 9. 发布到 GitHub，让 App 能一键装

App 的「装插件」填 `owner/repo` 时，会请求：

```
https://api.github.com/repos/<owner>/<repo>/releases/latest
```

然后在 `assets` 里找**第一个**满足条件的文件：以 `.jar` 结尾、文件名不含 `sources`、不含 `javadoc`。

所以发版就三步：

1. `git tag v1.0.0 && git push origin v1.0.0`；
2. 在 GitHub 发 Release，把 `hello-zenith.jar` 作为 asset 传上去；
3. 确认它是 **latest**（预发布勾了 Pre-release 就不会被 `/latest` 选中）。

几个坑：

- 私有仓库装不了：App 请求不带 token，只能读公开仓库；
- 一个 release 里放多个 `.jar` 时，App 拿第一个，别把测试包也传上去；
- asset 名别用中文/空格，部分网络环境下 URL 编码会出问题；
- 直接给 jar 直链也行，但要保证是**最终的 jar 文件**，不是 GitHub 的 HTML 页面。

---

## 10. 常见错误

| 现象 | 原因 / 处理 |
|---|---|
| 编译报 `class file has wrong version 66.0` | javac 太旧。用 JDK 25，或至少 21（当前内置 jar 实测 21 能读） |
| 编译报 `package com.zenith... does not exist` | 忘了 `-cp ZenithProxy.jar`，或路径写错 |
| 插件列表里没有 | jar 里缺 `zenithproxy.plugin.json`（必须在**根目录**，不是 `META-INF/` 下）；或 `id` 不符合 `[a-z][a-z0-9-_]{0,63}`；或装完没重启代理 |
| 列表里有，但完全没反应 | `onLoad` 抛异常了。日志里搜你的类名和 `Exception`；`entrypoint` 类名拼错也会这样 |
| 日志报 `does not implement ZenithProxyPlugin` | 类没实现接口，或 `entrypoint` 指向了别的类 |
| 面板按钮不出现 | `panel.title` 空、`spec` ≤ 0、`schema` 为空，三者任一都会让入口不出现 |
| 面板出来了但少几个控件 | 该条 `type` 不在支持列表、`key` 含非法字符、`select` 没 `options`。看面板底部提示 |
| 面板读不到值 | 路径错了。是 `<plugins>/<你的 id>/panel.json`，不是 `<plugins>/panel.json` |
| 改了值不生效 | 你只读了一次文件。要轮询 `__rev`，或用 L2 |
| L2 连不上 | 端口没监听 / 绑到了 `0.0.0.0` 之外 / 代理没启动。App 只认 127.0.0.1 |
| 中文变乱码 | 编译加 `-encoding UTF-8`，文件本身也存成 UTF-8 |
| 代理退不出去 | 线程没设 daemon |

---

## 11. 提交前自测

- [ ] 装 jar → 重启代理 → 插件页能看到 id 和版本，`●` 是启用的
- [ ] 日志里出现你自己的加载日志，没有 `Exception`
- [ ] 禁用（改名 `.disabled`）→ 重启 → 插件消失；再启用 → 回来
- [ ] 有面板：入口出现，改一个开关，`<plugins>/<id>/panel.json` 立刻变，且 `__rev` 加一
- [ ] 有面板：不启动代理时点进去，显示只读 schema 和「代理未启动」，不白屏
- [ ] 杀掉 App 重开，你写的状态文件还在，值也还在
- [ ] L2：`adb shell curl` 或手机浏览器访问 `http://127.0.0.1:<port>/ui/state` 有 JSON
- [ ] 发 Release 后，换一台手机填 `owner/repo` 能装上

---

## 12. 示例工程

[`docs/examples/hello-plugin/`](examples/hello-plugin/)：

```
src/example/hello/HelloPlugin.java   读 panel.json、每秒检查、写 hello.json
res/zenithproxy.plugin.json          带 panel 段的 manifest（L1）
res/META-INF/services/...            ServiceLoader 声明（可选）
build.sh / build.bat                 一条命令出 jar
```

改法建议：先把 `ID` 和 manifest 里的 `id` 一起换成你自己的，跑通「装 → 重启 → 出面板 →
改值 → 日志里看到新值」，再往里加真正要做的事。

写完想让 App 的作者收录、或者不确定某个 API 在当前版本还在不在，
去 QQ 群 1137754644 问，或者在仓库开 issue。
