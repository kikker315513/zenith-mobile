# 插件面板规范 v1

> 适用于 Zenith Mobile **1.2.0 及以上**（1.3.x 全部支持）。
>
> 目的：插件作者只要在 jar 的 `zenithproxy.plugin.json` 里多加一段 `panel`，
> App 的插件页就会出现一个「面板」入口，按 schema 渲染**原生控件**——
> 开关、数字、下拉、按钮、状态、日志都在 App 里直接调，不用写 HTML，也不用改 App 源码。
>
> 状态：**v1 已实现并在用**。字段名不再变；新增字段只会向后兼容。

想先看怎么做出一个完整插件，读 [`plugin-guide.md`](plugin-guide.md)。

---

## 0. 三十秒版

```json
{
  "entrypoint": "com.example.MyPlugin",
  "id": "myplugin",
  "version": "1.0.0",
  "panel": {
    "spec": 1,
    "title": "我的插件",
    "schema": [
      { "type": "switch", "key": "autoEat", "label": "自动进食", "default": true,
        "help": "饱食度低于阈值时自动吃" },
      { "type": "number", "key": "eatAt", "label": "阈值", "min": 1, "max": 20, "default": 6 }
    ]
  }
}
```

重装插件、重启一次代理，插件页就多一个「面板」按钮。点进去是两个原生控件；
改完的值 App 会写回插件目录，插件读得到。

官方字段（`entrypoint` / `id` / `version` / `description` / `url` / `authors` / `mcVersions`）
一个都不用动，`panel` 只是多出来的一段，代理加载时会忽略它。

---

## 1. 三种深度，按需要选

| 等级 | 你要做的 | 用户看到 | 能干什么 |
|---|---|---|---|
| **L0 网页** | 只在自己端口上跑个 web 面板 | App 用 WebView 打开你的页面 | 想画什么画什么，但风格和 App 不一致，深色浅色要自己跟 |
| **L1 表单** | 只写 `schema`（不写接口） | App 渲染原生控件，值写进你目录下的 `panel.json` | 调参数、开关功能；值在你下次读文件时生效 |
| **L2 表单 + 接口** | `schema` + 一个极小的 HTTP 接口 | 原生控件 + 实时状态 + 按钮 + 日志 | 改了立刻生效、能看到运行数据、能触发动作 |

**L1 是推荐起点**：零接口、零依赖，`panel.json` 你爱什么时候读就什么时候读。
需要「改完马上生效」或「显示在线人数」的时候再升到 L2。

---

## 2. `panel` 段字段

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `spec` | int | ✅ | 规范版本，目前 `1`。App 见到不认识的大版本就整页只读 |
| `title` | string | ✅ | 入口名和页面标题，建议 ≤8 字。**为空则整个面板不出现** |
| `schema` | array | ✅ | 控件列表，见第 3 节。**为空则整个面板不出现** |
| `desc` | string | | 入口卡片的一行说明，≤20 字 |
| `stateFile` | string | | L1 用的文件名，默认 `panel.json`，只能是纯文件名（不能带路径） |
| `api` | object | | L2 用，见第 4 节。有它就走接口，忽略 `stateFile` |
| `icon` | string | | 保留字段，当前版本不生效（统一用默认齿轮） |
| `order` | int | | 保留字段，当前版本不生效（按插件 id 排序） |
| `minApp` | string | | 保留字段，当前版本不生效（不满足时不会隐藏入口） |

`api` 子字段：

| 字段 | 说明 |
|---|---|
| `base` | 基地址模板，**只允许** `http://127.0.0.1:{port}` / `http://localhost:{port}` |
| `port` | 端口。可写死，也可留空由 App 从 `credsFile` 里读 |
| `credsFile` | 你生成凭据的文件（如 `config.json`），相对插件目录 |
| `userKey` / `passKey` | 凭据在 `credsFile` 里的字段名，默认 `username` / `password` |
| `login` | 登录接口路径，登录成功后返回 `token` 或 `Set-Cookie` |
| `tokenCookie` | token 的 cookie 名，如 `webui_token` |
| `read` | 读状态路径，默认 `GET /ui/state` |
| `write` | 写值路径，默认 `POST /ui/set` |
| `action` | 触发按钮路径，默认 `POST /ui/action` |
| `log` | 日志路径，默认 `GET /ui/log` |

---

## 3. 控件类型

每个控件都是一个对象，公共字段：`type`、`key`、`label`（都必填）、`help`（可选说明，显示在小字里）、
`default`（可选）、`advanced`（可选，`true` 时收进「高级」折叠区）。

| `type` | 用途 | 专属字段 |
|---|---|---|
| `switch` | 开关 | — |
| `number` | 整数输入 | `min` `max` `step` `unit` |
| `slider` | 拖动条 | `min` `max` `step` `unit` |
| `text` | 单行文本 | `placeholder` `maxLen`（默认 200，范围 1–4096） |
| `secret` | 密码 / token | `placeholder`（值不回显，日志里打码） |
| `select` | 单选下拉 | `options: [{ "v": "safe", "t": "保守" }]`，**为空则整条跳过** |
| `multiselect` | 多选 | `options`，值为数组 |
| `button` | 触发一次动作 | `confirm`（`true` 时先弹确认）、`tone`（`normal` / `danger`） |
| `stat` | 只读状态块 | `unit`、`format`（`text` / `duration` / `percent`） |
| `log` | 日志窗口 | `lines`（默认 100，范围 10–2000）、`source`（缺省走 `api.log`） |
| `group` | 分组标题 | `collapsed`（默认是否收起） |

`key` 规则：`[A-Za-z0-9_.-]+`，同一次 `schema` 内唯一。带 `.` 的表示嵌套写入
（`eat.threshold` → `{"eat":{"threshold":6}}`）。

解析时任何一条写错（缺 `key`、`label` 为空、`type` 不认识、`select` 无 `options`），
只会**跳过这一条**，其余照常渲染，面板底部提示「有 N 个控件当前 App 不支持」。

---

## 4. 读写协议

### 4.1 L1：文件通道（零接口）

文件位置：

```
/data/data/com.zenithmobile.app/files/zenith/plugins/<插件 id>/panel.json
```

不是 `plugins/panel.json`，而是**每个插件一个子目录**。插件里这样拿：

```java
Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath();
Path panel = cwd.resolve("plugins").resolve(myId).resolve("panel.json");
```

流程：

1. App 首次打开面板，把 `schema` 里各控件的 `default` 补进文件
   （`button` / `stat` / `log` / `group` 不写，它们不是值）；
2. 用户改一个值，App **整文件原子替换**（写 `.tmp` 再 rename），`__rev` 加一：

```json
{
  "__rev": 7,
  "__updatedAt": 1765000000000,
  "autoEat": true,
  "eatAt": 6
}
```

3. 插件监听文件变化（或每秒 stat 一次 mtime），`__rev` 变了就重载；
4. 插件写回这个文件时，保留 `__rev` / `__updatedAt` 并自增 `__rev`，App 下次读到会刷新界面。

约定：

- App **不删除** schema 之外的键 —— 你可以在里面存自己的东西；
- 文件可能不存在（用户还没打开过面板），按默认值跑，别报错；
- 单文件、小 JSON，别拿它存大数组。

### 4.2 L2：HTTP 通道（实时）

读状态：

```
GET /ui/state
→ { "ok": true,
    "values": { "autoEat": true, "eatAt": 6 },
    "stats":  { "online": "2h13m", "queue": 0 } }
```

`values` 是控件当前值，`stats` 是 `stat` 控件显示的数字/文本（key 对应 `stat.key`）。

写值（单个）：

```
POST /ui/set   { "key": "autoEat", "value": false }
→ { "ok": true, "values": { "autoEat": false, "eatAt": 6 } }
```

写值（批量，可选）：`{ "values": { "autoEat": false, "eatAt": 8 } }`

按钮：

```
POST /ui/action { "key": "reload" }
→ { "ok": true, "message": "配置已重载" }
```

日志（给 `log` 控件用）：

```
GET /ui/log?lines=100
→ { "ok": true, "lines": ["12:01 已连接", "12:02 排队第 37 位"] }
```

约定：

- 全部 `Content-Type: application/json; charset=UTF-8`，**只监听 `127.0.0.1`**；
- 失败返回 `{ "ok": false, "error": "人话说明" }`，App 会原样弹给用户，别返回堆栈；
- 写接口必须**同步生效**：返回 `ok:true` 时值已经落盘并起作用，App 会立刻拿返回值刷新界面；
- 不需要鉴权也可以（同机同沙盒）；如果沿用你 web 面板的鉴权，给 `login` / `credsFile`，
  App 会先登录拿 token 再一次重试。

### 4.3 通道怎么选

| 情况 | 用哪个 |
|---|---|
| 纯配置项，重启插件生效即可 | L1 文件 |
| 改了要立刻生效 / 要显示运行数据 / 要按钮 / 要日志 | L2 HTTP |
| token、密码这类不能让 App 存副本的 | L2，只走接口，`type: "secret"` |

L2 时 L1 的 `panel.json` **不写**，避免两份值打架；`api` 存在就以接口为准。

---

## 5. App 侧的检测与状态

入口的三种状态，作者要保证三种都能看：

| 状态 | App 判据 | 界面 |
|---|---|---|
| 已安装未运行 | 插件 jar 在、`enabled`，但端口连不上 | 入口显示，标注「代理未启动」，点进去只显示只读 schema |
| 运行中 | `GET /ui/state` 或 `read` 返回 200 | 正常可编辑 |
| 出错 | 401 / 500 / 超时 | 顶部一条红字 + 重试按钮，能自动重登一次 |

对作者的要求只有一条：**代理没启动时不要占着端口**，也别在没启动时假装接口可用。

---

## 6. 兼容与降级

- 不认识的 `type` → 该控件**隐藏**，并在面板底部提示「有 N 个控件当前 App 不支持」，
  不会让整个面板崩掉；
- `spec` 高于 App 支持范围 → 整页只读，顶部提示升级 App；
- `schema` 里字段写错 → 跳过该条，其余照常渲染；
- 所有可选字段都可能为空：`help` 不写就不显示，`default` 不写就用类型零值
  （`false` / `0` / `""` / 第一项）；
- 同一个 App 版本里，`icon` / `order` / `minApp` 尚未生效，别依赖它们做功能。

---

## 7. 安全约束（硬性）

1. `api.base` 只允许 `http://127.0.0.1` 或 `http://localhost`，其他一律拒绝加载；
2. 不允许 `file://`、不允许外链跳转；页面里点外链走系统浏览器；
3. App 只写插件自己的目录，`stateFile` 不许出现 `/` 或 `..`；
4. `secret` 类型的值：不显示明文、不进日志、不导出到诊断包；
5. App **不会**执行你 schema 里的任何脚本——只有数据，没有代码。

---

## 8. 自测清单（提交前过一遍）

- [ ] 装插件 → 重启代理 → 插件页出现「面板」按钮，标题和 `desc` 对得上
- [ ] 不启动代理时点进去，能看到只读 schema 和「代理未启动」，不白屏
- [ ] 改一个 `switch`，`<plugins>/<id>/panel.json` 里立刻变成新值、`__rev` 加一
- [ ] 插件读到新值并生效（日志里能看到）
- [ ] 杀掉 App 重开，值还在（说明你持久化了，不是只存内存）
- [ ] 故意把端口占掉，App 给出可读的错误，不是转圈
- [ ] `secret` 控件在日志里是 `****`
- [ ] 写一个 App 不认识的 `type`，其余控件仍然正常

---

## 9. 完整示例

```json
{
  "entrypoint": "com.example.FarmBot",
  "id": "farmbot",
  "version": "2.1.0",
  "description": "自动种田 / 收割",
  "authors": ["someone"],
  "mcVersions": ["*"],

  "panel": {
    "spec": 1,
    "title": "自动种田",
    "desc": "范围、作物、开关",
    "stateFile": "panel.json",
    "api": {
      "base": "http://127.0.0.1:{port}",
      "port": 8099,
      "login": "/auth",
      "tokenCookie": "farm_token",
      "read": "/ui/state",
      "write": "/ui/set",
      "action": "/ui/action"
    },
    "schema": [
      { "type": "group", "key": "g1", "label": "基本" },
      { "type": "switch", "key": "enabled", "label": "启用", "default": false },
      { "type": "number", "key": "radius", "label": "半径", "min": 1, "max": 32, "default": 8 },
      { "type": "select", "key": "crop", "label": "作物", "default": "wheat",
        "options": [
          { "v": "wheat", "t": "小麦" },
          { "v": "carrot", "t": "胡萝卜" }
        ] },
      { "type": "stat", "key": "harvested", "label": "今日收割", "unit": "组" },
      { "type": "button", "key": "reload", "label": "重载配置", "confirm": true },
      { "type": "button", "key": "clear", "label": "清空统计", "tone": "danger" },
      { "type": "log", "key": "log", "label": "运行日志", "lines": 200 }
    ]
  }
}
```

对应最小实现（Java，插件内起一个 HttpServer 就够）：

```java
// GET /ui/state  → {"ok":true,"values":{...},"stats":{"harvested":12}}
// POST /ui/set   → body {"key":"radius","value":12}
// POST /ui/action→ body {"key":"reload"}
// 全部只绑 127.0.0.1
```

可跑的 L1 例子见 [`examples/hello-plugin/`](examples/hello-plugin/)，
L2 的 `ServerSocket` 骨架见 [`plugin-guide.md`](plugin-guide.md) 第 7.2 节。

---

## 10. 已知限制

1. 没有 `onUnload`：禁用/换 jar 都要重启代理才生效；
2. `icon` / `order` / `minApp` 已解析但未生效（见第 2 节）；
3. `stateFile` 只支持插件目录下的单个文件，不能跨目录；
4. 面板只认 `spec <= 1`，高版本规范需要 App 跟进；
5. 一个插件一个面板，不支持一个 jar 挂多个页面。
