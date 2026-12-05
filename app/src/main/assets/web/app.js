/* =====================================================================
   Zenith Mobile · WebView 前端逻辑
   ---------------------------------------------------------------------
   分层：
     1) NativeBridge  —— 生产环境由 Kotlin 的 @JavascriptInterface 注入；
                          本预览用 MockBridge 提供同签名实现。
     2) Store        —— 订阅式状态仓库，Kotlin 侧 pushState 整帧下发。
     3) Router       —— hash 路由，对应 Compose 的 subRoute state。
     4) Views        —— 纯渲染函数，只读 Store，不碰业务。

   ★ 与 Kotlin 侧的对应关系写在每节标题注释里。
   ===================================================================== */
(function () {
  "use strict";

  /* ================================================================
     1. NativeBridge —— 对应 ui/web/WebBridge.kt
     ================================================================
     生产环境：`window.Zenith` 由 addJavascriptInterface 注入，
     方法签名与 MockBridge 完全一致，因此 app.js 无需改动即可跑真机。
     ---------------------------------------------------------------- */

  /** 异步请求：返回 Promise（对应 Kotlin 侧 BridgeResult.Pending） */
  function call(method, args) {
    return new Promise(function (resolve, reject) {
      var raw = window.Zenith.call(method, JSON.stringify(args || {}));
      var parsed;
      try {
        parsed = JSON.parse(raw);
      } catch (e) {
        reject(new Error("bad bridge response"));
        return;
      }
      if (parsed.error) {
        reject(new Error(parsed.error));
        return;
      }
      if (parsed.pending) {
        // Kotlin 侧异步完成时会回调 window.__resolve(id, payload)
        Bridge.pending(parsed.pending, resolve);
        return;
      }
      resolve(parsed.data === undefined ? parsed : parsed.data);
    });
  }

  var Bridge = {
    pending: (function () {
      var map = {};
      return {
        set: function (id, fn) {
          map[id] = fn;
        },
        get: function (id) {
          return map[id];
        },
        del: function (id) {
          delete map[id];
        },
      };
    })(),

    /** 同步请求：不需要等待的读取 */
    callSync: function (method, args) {
      var raw = window.Zenith.call(method, JSON.stringify(args || {}));
      var parsed = JSON.parse(raw);
      if (parsed.error) throw new Error(parsed.error);
      return parsed.data === undefined ? parsed : parsed.data;
    },
  };

  /* Kotlin → JS 的异步回填入口 */
  window.__resolve = function (id, payload) {
    var fn = Bridge.pending.get(id);
    if (fn) {
      Bridge.pending.del(id);
      fn(payload);
    }
  };

  /* Kotlin → JS 的整帧状态推送入口 */
  window.__onState = function (payload) {
    Store.apply(payload);
  };

  /* ================================================================
     2. MockBridge —— 预览用的假实现
     ----------------------------------------------------------------
     数据取自 README 与 MainViewModel 的真实结构，保证预览里的
     数字、文案跟真机一致。
     ================================================================ */

  var MOCK_STATE = {
    pill: { text: "运行中", kind: "ok" },
    running: true,
    btnRunText: "停止代理",
    btnRunDanger: true,
    btnRunEnabled: true,
    installing: false,
    envDetail: "运行环境已就绪 · JAR 61 MB · 长按可重装",
    btnInstallVisible: false,
    address: "localhost:25565",
    lanAddress: "192.168.1.42:25565",
    lanKind: "WiFi · wlan0 · 当前线路",
    lanLabel: "电脑 / 平板连过来填这个：",
    route: "→ 2b2t.org:25565 · MC 1.21.4",
    footer:
      "同一 WiFi / 热点 / ZeroTier / Tailscale 的设备，都填上面那个地址。",
    queue: { big: "第 297 位", sub: "预计 12 分钟 · 全服 1842 人", kind: "accent" },
    player: {
      state: "已进服",
      stateKind: "ok",
      hp: 18,
      food: 17,
      hpText: "18.0 / 20",
      foodText: "17.0 / 20",
      coords: "-1204 / 64 / 3312",
      level: "Lv 42 · 1830 xp",
      hpColor: "text",
      hint: "每秒刷新 · 数据来自内置插件",
    },
    cpu: "12.4%",
    rss: "487 M",
    net: "3/1K",
    uptime: "运行 2 小时 14 分",
    threads: "58 线程",
    batt: "82% / 31°",
    cpuHistory: [8, 9, 11, 10, 13, 12, 14, 11, 9, 12, 15, 13, 12, 14, 16, 13, 11, 12, 10, 13, 12, 11, 14, 13, 12, 15, 17, 14, 12, 13, 11, 14, 12, 10, 12, 13, 15, 12, 11, 13],
    serverLine: "在线 842 / 2000 · 延迟 87 ms",
    serverMotd: "§c2b2t.org§r — 排队中",
    statusHint: "2b2t.org:25565 · 每 30 秒自动更新",
  };

  var MOCK_LOGS = [];
  (function seedLogs() {
    var seeds = [
      "[14:22:01] [INFO] 正在加载插件 zenithmobile-state v1.3.0",
      "[14:22:01] [INFO] 代理已就绪，监听 0.0.0.0:25565",
      "[14:22:03] [WARN] 目标服务器 2b2t.org 队列较长，预计等待 12 分钟",
      "[14:22:08] [INFO] 连接到服务器成功，正在请求登录",
      "[14:22:09] [INFO] 玩家已进服，坐标 -1204 / 64 / 3312",
      "[14:22:15] [INFO] 检测到附近玩家 Steve，距离 23 格",
      "[14:22:31] [INFO] 血量变化 20 → 18，坐标 -1204 / 64 / 3312",
      "[14:22:44] [INFO] 收到聊天消息 <Steve> hi",
      "[14:23:02] [INFO] 队列位置更新：第 297 位",
      "[14:23:18] [INFO] 心跳正常，代理运行中",
      "[14:23:40] [WARN] 内存使用较高：512 MB / 768 MB",
      "[14:24:02] [INFO] 插件心跳上报 CPU 12.4%",
      "[14:24:20] [INFO] 收到聊天消息 <Steve> 你的基地在哪",
      "[14:24:51] [INFO] 附近玩家 Alex，距离 41 格",
      "[14:25:07] [INFO] 队列位置更新：第 296 位",
      "[14:25:33] [INFO] 心跳正常，代理运行中",
      "[14:25:58] [WARN] 温度较高：41°C",
      "[14:26:14] [INFO] 收到聊天消息 <Alex> 一起玩吗",
    ];
    for (var i = 0; i < seeds.length; i++) MOCK_LOGS.push(seeds[i]);
  })();

  var MOCK_PLUGINS = [
    {
      id: "zenithmobile-state",
      name: "Zenith 状态桥",
      version: "1.3.0",
      size: "12 KB",
      enabled: true,
      desc: "每秒把 PlayerCache 的坐标 / 血量 / 饱食度写进 zn-state.json",
    },
    {
      id: "botctl-panel",
      name: "BotCtl 面板",
      version: "4.0.0",
      size: "45 KB",
      enabled: true,
      desc: "在代理进程内起 HTTP 服务，提供白名单 / 喊话 / 地图等 API",
    },
    {
      id: "auto-reply",
      name: "自动回复",
      version: "0.9.2",
      size: "8 KB",
      enabled: false,
      desc: "匹配聊天关键词后自动回复，可配置延迟",
    },
    {
      id: "backup-world",
      name: "世界备份",
      version: "2.1.0",
      size: "31 KB",
      enabled: false,
      desc: "定时把世界目录打包到备份目录",
    },
  ];

  var MOCK_BOTCTL = {
    connected: true,
    status: {
      players: 3,
      online: true,
      coord: "-1204 / 64 / 3312",
      hp: "18 / 20",
      food: "17 / 20",
      uptime: "2 小时 14 分",
      server: "2b2t.org",
    },
    whitelist: ["Steve", "Alex", "Notch", "Herobrine", "Dinnerbone"],
    tools: [
      { name: "KillAura", desc: "自动攻击附近实体", enabled: false },
      { name: "Raid", desc: "自动突袭目标", enabled: false },
      { name: "Drink", desc: "自动喝牛奶解除负面", enabled: true },
      { name: "Baritone", desc: "自动寻路", enabled: false },
    ],
    chat: { enabled: true, interval: 30, content: "服务器地址 2b2t.org" },
    maps: ["base-1.png", "spawn.png", "hub.png", "nether.png"],
  };

  var MOCK_PREF_KEYS = [
    { key: "themeMode", label: "主题", value: "跟随系统" },
    { key: "reduceMotion", label: "减少动效", value: "关闭" },
    { key: "targetVersion", label: "MC 版本", value: "1.21.4" },
    { key: "maxHeapMb", label: "JVM 最大堆", value: "512 MB" },
    { key: "autoConnect", label: "启动后自动连接", value: "开" },
    { key: "nearRadius", label: "靠近提醒半径", value: "48 格" },
    { key: "keepAwake", label: "保持唤醒", value: "开" },
    { key: "pluginsEnabled", label: "插件总开关", value: "开" },
  ];

  var MOCK_BRIDGE = {
    call: function (method, argsJson) {
      var args = argsJson ? JSON.parse(argsJson) : {};
      switch (method) {
        case "getState":
          return JSON.stringify({ data: MOCK_STATE });

        case "getLog":
          return JSON.stringify({ data: MOCK_LOGS });

        case "getPlugins":
          return JSON.stringify({ data: MOCK_PLUGINS });

        case "getBotctl":
          return JSON.stringify({ data: MOCK_BOTCTL });

        case "getPrefList":
          return JSON.stringify({ data: MOCK_PREF_KEYS });

        case "sendCommand":
          MOCK_LOGS.push(
            "[14:26:58] > " + (args.text || "") + "  (已下发到代理)"
          );
          return JSON.stringify({ data: { ok: true } });

        case "togglePlugin":
          MOCK_PLUGINS.forEach(function (p) {
            if (p.id === args.id) p.enabled = !!args.enabled;
          });
          return JSON.stringify({ data: { ok: true } });

        case "toggleRun":
          MOCK_STATE.running = !!args.running;
          MOCK_STATE.pill =
            MOCK_STATE.running
              ? { text: "运行中", kind: "ok" }
              : { text: "已就绪", kind: "accent" };
          MOCK_STATE.btnRunText = MOCK_STATE.running ? "停止代理" : "启动代理";
          MOCK_STATE.btnRunDanger = MOCK_STATE.running;
          return JSON.stringify({ data: MOCK_STATE });

        case "copyText":
          return JSON.stringify({ data: { ok: true } });

        case "toast":
          return JSON.stringify({ data: { ok: true } });

        default:
          return JSON.stringify({ error: "unknown method: " + method });
      }
    },
  };

  /* 预览态：注入 MockBridge。生产环境由 Kotlin 侧注入真实实现，
     这里做个存在性判断，真机上不覆盖。 */
  if (!window.Zenith) {
    window.Zenith = MOCK_BRIDGE;
    document.documentElement.setAttribute("data-mock", "1");
  }

  /* ================================================================
     3. Store —— 对应 MainViewModel 的 ui state
     ================================================================ */

  var Store = {
    state: {},
    listeners: [],
    subscribe: function (fn) {
      this.listeners.push(fn);
      return function () {
        var i = Store.listeners.indexOf(fn);
        if (i >= 0) Store.listeners.splice(i, 1);
      };
    },
    apply: function (patch) {
      var k;
      for (k in patch) {
        if (Object.prototype.hasOwnProperty.call(patch, k)) {
          Store.state[k] = patch[k];
        }
      }
      Store.listeners.forEach(function (fn) {
        fn(Store.state);
      });
    },
    get: function (k) {
      return Store.state[k];
    },
  };

  /* ================================================================
     3b. 可见性 —— 决定这一帧要不要真的改 DOM
     ----------------------------------------------------------------
     ★ 性能：Store.apply() 每 2.5 秒被 Kotlin 推一次，
     *   之前不管当前在看哪个页，都无条件把所有 DOM 节点更新一遍
     *   （几十次 textContent 赋值 + 一次 canvas 重绘）。
     *   在「关于」这类纯文档页上，这些更新全是白做的 ——
     *   节点在别的 page 里，用户根本看不见。
     *
     *   现在只在「对应的页面可见」时才更新。
     *   page-home 可见 → 更新主页；page-console 可见 → 更新日志。
     * ================================================================ */
  var Visibility = {
    /** 当前应该更新哪些视图 */
    active: function () {
      var set = {};
      if (Router.sub) {
        // 子页：只更新它自己需要的
        if (Router.sub === "botctl") set.botctl = true;
        // 文档类子页（about/notify/events/appearance）不需要实时状态
      } else {
        set[Router.tab] = true;
      }
      return set;
    },
  };

  /* ================================================================
     4. Router —— 对应 MainShell.kt 的 currentTab / subRoute
     ================================================================ */

  var TABS = ["home", "console", "plugins", "settings"];

  var Router = {
    tab: "home",
    sub: null,

    init: function () {
      var self = this;
      window.addEventListener("hashchange", function () {
        self.parse();
        self.render();
      });
      this.parse();
    },

    parse: function () {
      var raw = (location.hash || "#/home").replace(/^#\/?/, "");
      var parts = raw.split("/").filter(Boolean);
      if (!parts.length) {
        this.tab = "home";
        this.sub = null;
        return;
      }
      if (TABS.indexOf(parts[0]) >= 0) {
        this.tab = parts[0];
        this.sub = parts[1] || null;
      } else {
        this.tab = "home";
        this.sub = parts[0] || null;
      }
    },

    go: function (tab, sub) {
      location.hash = "#/" + tab + (sub ? "/" + sub : "");
    },

    back: function () {
      if (this.sub) {
        this.go(this.tab, null);
      } else {
        this.go("home", null);
      }
    },

    render: function () {
      var i, pages = document.querySelectorAll(".page");
      for (i = 0; i < pages.length; i++) {
        pages[i].classList.remove("page--active");
      }
      var target = this.sub
        ? document.getElementById("page-" + this.tab + "-" + this.sub)
        : document.getElementById("page-" + this.tab);
      if (target) {
        target.classList.add("page--active");
        // 入场动效：卡片错峰上浮
        Motion.stagger(target);
      }

      var navs = document.querySelectorAll(".nav__item");
      for (i = 0; i < navs.length; i++) {
        var on = !this.sub && navs[i].dataset.tab === this.tab;
        navs[i].setAttribute("aria-selected", on ? "true" : "false");
      }

      var tb = document.getElementById("topbar");
      tb.classList.toggle("topbar--sub", !!this.sub);

      document.getElementById("topbar-title").textContent = this.sub
        ? SUB_TITLES[this.sub] || this.sub
        : TAB_TITLES[this.tab];
      document.getElementById("topbar-sub").textContent = this.sub
        ? ""
        : TAB_SUBS[this.tab];
      document.getElementById("topbar-back").style.visibility = this.sub
        ? "visible"
        : "hidden";

      document.getElementById("nav").style.display = this.sub ? "none" : "flex";
    },
  };

  var TAB_TITLES = {
    home: "ZENITH MOBILE",
    console: "日志 / 控制台",
    plugins: "插件",
    settings: "设置",
  };

  var TAB_SUBS = {
    home: "MC 代理 · 手机上跑",
    console: "实时日志 · 可下命令",
    plugins: "内置与已装插件",
    settings: "MC 账号 / 通知 / 外观",
  };

  var SUB_TITLES = {
    about: "关于 / 使用说明",
    notify: "通知",
    events: "角色日记",
    appearance: "外观",
    botctl: "BotCtl 控制台",
    public: "公开信息",
  };

  /* ================================================================
     5. 工具函数
     ================================================================ */

  function h(tag, attrs, children) {
    var el = document.createElement(tag);
    if (attrs) {
      for (var k in attrs) {
        if (!Object.prototype.hasOwnProperty.call(attrs, k)) continue;
        if (k === "class") el.className = attrs[k];
        else if (k === "text") el.textContent = attrs[k];
        else if (k === "html") el.innerHTML = attrs[k];
        else if (k.slice(0, 2) === "on") el.addEventListener(k.slice(2), attrs[k]);
        else if (attrs[k] != null) el.setAttribute(k, attrs[k]);
      }
    }
    (children || []).forEach(function (c) {
      if (c == null) return;
      el.appendChild(typeof c === "string" ? document.createTextNode(c) : c);
    });
    return el;
  }

  function $(sel) {
    return document.querySelector(sel);
  }

  function $$(sel) {
    return Array.prototype.slice.call(document.querySelectorAll(sel));
  }

  var ICON = {
    home:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M3 10.2 12 3l9 7.2V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"/></svg>',
    console:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="4" width="18" height="16" rx="2"/><path d="m7 9 3 3-3 3M13 15h4"/></svg>',
    plugins:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M9 3v4M15 3v4M9 17v4M15 17v4M3 9h4M17 9h4M3 15h4M17 15h4"/><rect x="7" y="7" width="10" height="10" rx="2"/></svg>',
    settings:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.6 1.6 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.6 1.6 0 0 0-1.8-.3 1.6 1.6 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1A1.6 1.6 0 0 0 9 19.4a1.6 1.6 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.6 1.6 0 0 0 .3-1.8 1.6 1.6 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1A1.6 1.6 0 0 0 4.6 9a1.6 1.6 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.6 1.6 0 0 0 1.8.3H9a1.6 1.6 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.6 1.6 0 0 0 1 1.5 1.6 1.6 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.6 1.6 0 0 0-.3 1.8V9a1.6 1.6 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.6 1.6 0 0 0-1.5 1z"/></svg>',
    back: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m15 18-6-6 6-6"/></svg>',
    send: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M2 21 23 12 2 3v7l15 2-15 2z"/></svg>',
    heart:
      '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 21s-8-4.9-8-11a4.6 4.6 0 0 1 8-3 4.6 4.6 0 0 1 8 3c0 6.1-8 11-8 11z"/></svg>',
    food: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M7 3v7a3 3 0 0 0 3 3V3M7 3v6M13 3c-1.5 1-2 2.5-2 4.5S12 11 13 11v10M19 3c-1.5 1.5-2 3.5-2 6s.7 4 2 4v8"/></svg>',
    bell:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9M13.7 21a2 2 0 0 1-3.4 0"/></svg>',
    link: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7l-1.7 1.7"/><path d="M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.7-1.7"/></svg>',
  };

  /* ================================================================
     6. Toast / 弹窗 —— 对应 ZenithToastHost / ZenithDialogHost
     ================================================================ */

  var toastTimer = null;

  function toast(msg) {
    var el = $("#toast");
    el.textContent = msg;
    el.classList.add("toast--show");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      el.classList.remove("toast--show");
    }, 1900);
    call("toast", { message: msg }).catch(function () {});
  }

  function sheet(opts) {
    var mask = $("#sheet-mask");
    var body = $("#sheet-body");
    var title = $("#sheet-title");
    var actions = $("#sheet-actions");
    title.textContent = opts.title || "";
    body.textContent = opts.body || "";
    actions.innerHTML = "";
    (opts.actions || []).forEach(function (a) {
      var b = h("button", {
        class: "btn " + (a.style || "btn--ghost"),
        text: a.label,
        onclick: function () {
          hideSheet();
          if (a.onClick) a.onClick();
        },
      });
      actions.appendChild(b);
    });
    mask.classList.add("sheet-mask--show");
  }

  function hideSheet() {
    $("#sheet-mask").classList.remove("sheet-mask--show");
  }

  /* ================================================================
     7. Sparkline —— 对应 HomeScreen.kt 的 Canvas Sparkline
     ================================================================ */

  function drawSpark(canvas, data, color) {
    if (!canvas || !data || data.length < 2) return;
    var dpr = window.devicePixelRatio || 1;
    var w = canvas.clientWidth || 300;
    var hgt = canvas.clientHeight || 38;
    canvas.width = w * dpr;
    canvas.height = hgt * dpr;
    var ctx = canvas.getContext("2d");
    ctx.scale(dpr, dpr);
    ctx.clearRect(0, 0, w, hgt);

    var track = getComputedStyle(document.documentElement)
      .getPropertyValue("--surface-variant")
      .trim();
    ctx.strokeStyle = track;
    ctx.lineWidth = 1;
    for (var i = 1; i <= 3; i++) {
      var y = (hgt * i) / 4;
      ctx.beginPath();
      ctx.moveTo(0, y);
      ctx.lineTo(w, y);
      ctx.stroke();
    }

    var step = w / 59;
    var offset = (60 - data.length) * step;

    ctx.beginPath();
    data.forEach(function (v, idx) {
      var x = offset + idx * step;
      var y = hgt - (v / 100) * hgt;
      if (idx === 0) ctx.moveTo(x, y);
      else ctx.lineTo(x, y);
    });
    ctx.strokeStyle = color;
    ctx.lineWidth = 2.5;
    ctx.lineCap = "round";
    ctx.lineJoin = "round";
    ctx.stroke();

    ctx.lineTo(offset + (data.length - 1) * step, hgt);
    ctx.lineTo(offset, hgt);
    ctx.closePath();
    var grad = ctx.createLinearGradient(0, 0, 0, hgt);
    grad.addColorStop(0, color + "55");
    grad.addColorStop(1, color + "00");
    ctx.fillStyle = grad;
    ctx.fill();
  }

  /* ================================================================
     8. 日志虚拟滚动 —— 方案里点名的雷区
     ----------------------------------------------------------------
     ★ 关键：DOM 里的行数恒定（VISIBLE + BUFFER），不管缓冲区里
       攒了 2000 行还是 2 万行。只滚动时替换窗口内容。
       这正是 Compose LazyColumn 的等价物。
     ================================================================ */

  var LogView = {
    buffer: [],
    lineH: 16,
    visible: 0,
    bufferSize: 30,
    viewport: null,
    rows: null,
    spacer: null,
    follow: true,

    init: function () {
      this.viewport = $("#log-viewport");
      this.rows = $("#log-rows");
      this.spacer = $("#log-spacer");

      var self = this;

      this.viewport.addEventListener(
        "scroll",
        function () {
          self.onScroll();
        },
        { passive: true }
      );

      // 跟随底部：用户手动上滚就暂停跟随
      this.viewport.addEventListener(
        "touchmove",
        function () {
          self.follow = false;
        },
        { passive: true }
      );

      this.resize();
      window.addEventListener("resize", function () {
        self.resize();
      });
    },

    resize: function () {
      var hgt = this.viewport.clientHeight;
      this.visible = Math.max(8, Math.floor(hgt / this.lineH));
      this.render(true);
    },

    setBuffer: function (lines) {
      this.buffer = lines.slice();
      this.render(true);
    },

    append: function (line) {
      this.buffer.push(line);
      if (this.buffer.length > 2000) this.buffer.shift();
      this.render(this.follow);
      this.updateCount();
    },

    updateCount: function () {
      var el = document.getElementById("log-count");
      if (el) {
        el.textContent =
          this.buffer.length + " 行 · DOM " +
          (this.rows ? this.rows.children.length : 0) + " 行";
      }
    },

    onScroll: function () {
      var self = this;
      var st = this.viewport.scrollTop;
      var max = this.viewport.scrollHeight - this.viewport.clientHeight;
      this.follow = max - st < this.lineH * 2;
      this.render(false);
      void self;
    },

    render: function (toBottom) {
      if (!this.rows) return;
      var total = this.buffer.length;
      var count = Math.min(this.visible + this.bufferSize, total);

      var start;
      if (toBottom) {
        start = Math.max(0, total - count);
      } else {
        var first = Math.floor(this.viewport.scrollTop / this.lineH);
        start = Math.max(0, Math.min(first - this.bufferSize / 2, total - count));
        if (start < 0) start = 0;
      }
      if (count <= 0) {
        this.rows.innerHTML = "";
        this.spacer.style.height = "0px";
        return;
      }

      var frag = document.createDocumentFragment();
      for (var i = start; i < start + count; i++) {
        var line = this.buffer[i] || "";
        var cls = "log-line";
        if (line.indexOf("[ERROR]") >= 0 || line.indexOf("[WARN]") >= 0)
          cls += " log-line--warn";
        frag.appendChild(h("div", { class: cls, text: line }));
      }
      this.rows.innerHTML = "";
      this.rows.appendChild(frag);

      this.spacer.style.height = total * this.lineH + "px";
      this.rows.style.transform = "translateY(" + start * this.lineH + "px)";

      if (toBottom) {
        this.viewport.scrollTop = total * this.lineH;
      }
      this.updateCount();
    },

    clear: function () {
      this.buffer = [];
      this.render(true);
    },
  };

  /* ================================================================
     9. 各页渲染
     ================================================================ */

  var Views = {};

  /* ---- 主页 ---- */
  Views.home = function (s) {
    var root = $("#home-root");
    var p = s.player || {};

    $("#home-pill").className = "pill pill--" + (s.pill ? s.pill.kind : "dim");
    $("#home-pill").textContent = s.pill ? s.pill.text : "--";

    $("#home-addr").textContent = s.address || "--";
    $("#home-lanaddr").textContent = s.lanAddress || "--";
    $("#home-lankind").textContent = s.lanKind || "";
    $("#home-lanlabel").textContent = s.lanLabel || "";
    $("#home-route").textContent = s.route || "";
    $("#home-footer").textContent = s.footer || "";
    $("#home-env").textContent = s.envDetail || "";

    var btn = $("#home-run");
    btn.textContent = s.btnRunText || "启动代理";
    btn.classList.toggle("btn--danger", !!s.btnRunDanger);

    $("#home-state").textContent = p.state || "--";
    $("#home-state").className =
      "pill pill--" + (p.stateKind === "ok" ? "ok" : p.stateKind === "warn" ? "warn" : "dim");

    $("#home-hp-fill").style.width = Math.max(0, Math.min(1, (p.hp || 0) / 20)) * 100 + "%";
    $("#home-hp-value").textContent = p.hpText || "--";
    $("#home-food-fill").style.width = Math.max(0, Math.min(1, (p.food || 0) / 20)) * 100 + "%";
    $("#home-food-value").textContent = p.foodText || "--";
    $("#home-coord").textContent = p.coords || "-- / -- / --";
    $("#home-level").textContent = p.level || "Lv --";
    $("#home-hint").textContent = p.hint || "";

    var q = s.queue || {};
    var qBig = $("#home-queue-big");
    if (qBig.textContent !== q.big) {
      qBig.textContent = q.big || "--";
      qBig.classList.remove("queue-big--pulse");
      void qBig.offsetWidth;
      qBig.classList.add("queue-big--pulse");
    }
    $("#home-queue-sub").textContent = q.sub || "";
    $("#home-queue-big").style.color =
      q.kind === "accent" ? "var(--primary)" : "var(--on-surface-variant)";

    $("#home-status").textContent = s.statusHint || "";
    $("#home-serverline").textContent = s.serverLine || "";
    $("#home-motd").textContent = s.serverMotd || "";

    $("#home-cpu").textContent = s.cpu || "--";
    $("#home-rss").textContent = s.rss || "--";
    $("#home-net").textContent = s.net || "--";
    $("#home-batt").textContent = s.batt || "--";
    $("#home-threads").textContent = s.threads || "--";
    $("#home-uptime").textContent = s.uptime || "--";

    drawSpark($("#home-spark"), s.cpuHistory || [], "#415f91");
    void root;
  };

  /* ---- 插件页 ---- */
  Views.plugins = function (list) {
    var root = $("#plugins-root");
    root.innerHTML = "";
    (list || []).forEach(function (p) {
      var sw = h("button", {
        class: "switch",
        "aria-checked": p.enabled ? "true" : "false",
        onclick: function () {
          var next = !p.enabled;
          p.enabled = next;
          sw.setAttribute("aria-checked", next ? "true" : "false");
          call("togglePlugin", { id: p.id, enabled: next }).catch(function () {});
          toast(next ? "已启用 " + p.name : "已禁用 " + p.name + " · 重启代理后生效");
        },
      });

      root.appendChild(
        h("div", { class: "card" }, [
          h("div", { class: "switch-row" }, [
            h("div", { class: "switch-row__text" }, [
              h("div", { class: "switch-row__title", text: p.name }),
              h("div", { class: "switch-row__sub", text: p.id + " · v" + p.version + " · " + p.size }),
            ]),
            sw,
          ]),
          h("div", { class: "dim", text: p.desc }),
        ])
      );
    });
  };

  /* ---- 设置页 ---- */
  Views.settings = function (rows) {
    var root = $("#settings-root");
    root.innerHTML = "";
    (rows || []).forEach(function (r) {
      root.appendChild(
        h("div", { class: "card" }, [
          h("div", { class: "switch-row" }, [
            h("div", { class: "switch-row__text" }, [
              h("div", { class: "switch-row__title", text: r.label }),
              h("div", { class: "switch-row__sub", text: r.key }),
            ]),
            h("div", { class: "dim", text: r.value }),
          ]),
        ])
      );
    });
  };

  /* ---- BotCtl ---- */
  Views.botctl = function (b) {
    var st = $("#botctl-status");
    if (!st) return;

    st.innerHTML = "";
    var s = b.status || {};
    [
      ["在线玩家", String(s.players)],
      ["服务器", s.server || "--"],
      ["坐标", s.coord || "--"],
      ["血量", s.hp || "--"],
      ["饱食度", s.food || "--"],
      ["在线时长", s.uptime || "--"],
    ].forEach(function (kv) {
      st.appendChild(
        h("div", { class: "stat-col" }, [
          h("div", { class: "stat-col__label", text: kv[0] }),
          h("div", { class: "stat-col__value mono", text: kv[1] }),
        ])
      );
    });

    var wl = $("#botctl-wl");
    wl.innerHTML = "";
    (b.whitelist || []).forEach(function (n) {
      wl.appendChild(h("div", { class: "chip", text: n }));
    });

    var tl = $("#botctl-tools");
    tl.innerHTML = "";
    (b.tools || []).forEach(function (t) {
      var sw = h("button", {
        class: "switch",
        "aria-checked": t.enabled ? "true" : "false",
        onclick: function () {
          t.enabled = !t.enabled;
          sw.setAttribute("aria-checked", t.enabled ? "true" : "false");
          toast((t.enabled ? "已开启 " : "已关闭 ") + t.name);
        },
      });
      tl.appendChild(
        h("div", { class: "switch-row" }, [
          h("div", { class: "switch-row__text" }, [
            h("div", { class: "switch-row__title", text: t.name }),
            h("div", { class: "switch-row__sub", text: t.desc }),
          ]),
          sw,
        ])
      );
    });

    var mp = $("#botctl-maps");
    mp.innerHTML = "";
    (b.maps || []).forEach(function (m) {
      mp.appendChild(
        h("div", { class: "doc-link", onclick: function () { toast("打开地图 " + m); } }, [
          h("span", { html: ICON.link }),
          h("span", { text: m }),
        ])
      );
    });
  };

  /* ================================================================
     10. 事件绑定
     ================================================================ */

  function bindEvents() {
    $$(".nav__item").forEach(function (btn) {
      btn.addEventListener("click", function () {
        Router.go(btn.dataset.tab);
      });
    });

    $("#topbar-back").addEventListener("click", function () {
      Router.back();
    });

    $("#sheet-mask").addEventListener("click", function (e) {
      if (e.target.id === "sheet-mask") hideSheet();
    });

    // 复制
    $$("[data-copy]").forEach(function (el) {
      el.addEventListener("click", function () {
        var t = el.getAttribute("data-copy");
        call("copyText", { text: t }).catch(function () {});
        toast("已复制 " + t);
      });
    });

    // 启动/停止
    $("#home-run").addEventListener("click", function () {
      var next = !(Store.get("running") || false);
      call("toggleRun", { running: next })
        .then(function (s) {
          Store.apply(s);
          toast(next ? "代理已启动" : "代理已停止");
        })
        .catch(function (e) {
          toast("操作失败：" + e.message);
        });
    });

    // 长按重装
    $("#home-env").addEventListener("click", function () {
      sheet({
        title: "重新安装运行环境",
        body: "将删除旧的 JRE 并重新解压（约 1 分钟）。\n\n会先停止代理。",
        actions: [
          { label: "取消", style: "btn--ghost" },
          {
            label: "开始",
            style: "btn",
            onClick: function () {
              toast("已开始重装");
            },
          },
        ],
      });
    });

    // 控制台
    $("#log-clear").addEventListener("click", function () {
      LogView.clear();
      toast("已清空");
    });

    $("#log-export").addEventListener("click", function () {
      toast("已导出到下载目录");
    });

    $("#log-send").addEventListener("click", function () {
      sendCommand();
    });

    $("#log-input").addEventListener("keydown", function (e) {
      if (e.key === "Enter") sendCommand();
    });

    $$("#log-chips .chip").forEach(function (c) {
      c.addEventListener("click", function () {
        $("#log-input").value = c.textContent;
      });
    });

    $$("#log-seg .segmented__btn").forEach(function (b) {
      b.addEventListener("click", function () {
        $$("#log-seg .segmented__btn").forEach(function (x) {
          x.setAttribute("aria-pressed", "false");
        });
        b.setAttribute("aria-pressed", "true");
        var toServer = b.dataset.target === "server";
        $("#log-hint").textContent = toServer ? "给游戏内发聊天" : "给代理下命令";
        var chips = toServer
          ? ["/register", "/home", "/spawn", "/tpa"]
          : ["connect", "disconnect", "status", "help"];
        $("#log-chips").innerHTML = "";
        chips.forEach(function (c) {
          var el = h("button", { class: "chip", text: c });
          el.addEventListener("click", function () {
            $("#log-input").value = c;
          });
          $("#log-chips").appendChild(el);
        });
      });
    });

    // 设置页子入口
    $$("[data-route]").forEach(function (el) {
      el.addEventListener("click", function () {
        var r = el.getAttribute("data-route");
        var parts = r.split("/");
        Router.go(parts[0], parts[1] || null);
      });
    });

    // 文档页里的行内跳转
    $$("[data-href]").forEach(function (el) {
      el.addEventListener("click", function (e) {
        e.stopPropagation();
        Router.go(el.getAttribute("data-href"));
      });
    });

    // BotCtl 极简 Tab
    $$("#botctl-tabs .botctl-tab").forEach(function (btn) {
      btn.addEventListener("click", function () {
        $$("#botctl-tabs .botctl-tab").forEach(function (x) {
          x.setAttribute("aria-selected", x === btn ? "true" : "false");
        });
        $$(".botctl-panel").forEach(function (p) {
          p.hidden = p.id !== "botctl-panel-" + btn.dataset.btab;
        });
      });
    });
  }

  function sendCommand() {
    var input = $("#log-input");
    var text = (input.value || "").trim();
    if (!text) return;
    call("sendCommand", { text: text })
      .then(function () {
        input.value = "";
        LogView.append("[14:26:58] > " + text);
        toast("已下发");
      })
      .catch(function (e) {
        toast("发送失败：" + e.message);
      });
  }

  /* ================================================================
     11. 主题同步 —— 对应 Kotlin 侧 syncTheme(vars)
     ================================================================ */

  function hex(c) {
    var m = /^#?([a-f\d]{2})([a-f\d]{2})([a-f\d]{2})$/i.exec(c);
    return m ? "#" + m[1] + m[2] + m[3] : "#000000";
  }

  /** 生产环境由 Kotlin 调用：把 colorScheme 写进 CSS 变量 */
  window.__syncTheme = function (vars) {
    var root = document.documentElement;
    Object.keys(vars || {}).forEach(function (k) {
      // --theme 不是颜色，是深浅模式标识，单独处理
      if (k === "--theme") {
        root.setAttribute("data-theme", vars[k]);
        return;
      }
      root.style.setProperty(k, hex(vars[k]));
    });
  };

  function applyTheme(mode) {
    var resolved =
      mode === "system"
        ? window.matchMedia("(prefers-color-scheme: dark)").matches
          ? "dark"
          : "light"
        : mode;
    document.documentElement.setAttribute("data-theme", resolved);
    // 通知宿主（预览器）当前主题
    try {
      window.parent.postMessage({ type: "theme", value: resolved }, "*");
    } catch (e) {}
    Store.apply({});
  }

  /* ================================================================
     12. 与预览器通信
     ================================================================
     真机上不需要这一段（主题由 Kotlin 下发）；预览器用它来切主题
     和切换「方案分层标记」。真机上 window.parent === window，
     消息不会来自外部。
     ================================================================ */

  window.addEventListener("message", function (e) {
    var d = e.data || {};
    if (d.type === "theme") {
      document.documentElement.setAttribute("data-mode", "manual");
      applyTheme(d.value);
    } else if (d.type === "tags") {
      document.body.classList.toggle("show-tags", !!d.value);
    }
  });

  /* ================================================================
     13. 动效 —— 对应 Compose 侧的动画
     ================================================================ */

  var Motion = {
    reduce: false,

    init: function () {
      var mq = window.matchMedia("(prefers-reduced-motion: reduce)");
      this.reduce = mq.matches;
      var self = this;
      mq.addEventListener("change", function () {
        self.reduce = mq.matches;
      });
    },

    /** 卡片入场：错峰上浮，对应 README 里的「四个区块同时从下方依次升起」 */
    stagger: function (root) {
      if (this.reduce) return;
      var cards = root.querySelectorAll(".card, .doc-link, .doc h1, .doc h2");
      cards.forEach(function (c, i) {
        c.style.animation = "none";
        void c.offsetWidth; // 强制重排以重启动画
        c.style.animation =
          "rise-in 0.42s cubic-bezier(0.2, 0, 0, 1) both";
        c.style.animationDelay = Math.min(i * 55, 420) + "ms";
      });
    },
  };

  /* ================================================================
     14. 启动
     ================================================================ */

  function boot() {
    Router.init();
    LogView.init();
    bindEvents();
    Motion.init();

    Store.subscribe(function (s) {
      // 只在主页可见时才改主页 DOM（见 Visibility 的说明）
      if (Visibility.active().home) Views.home(s);
    });

    // 首次拉取
    call("getState")
      .then(function (s) {
        Store.apply(s);
      })
      .catch(function () {});

    call("getLog")
      .then(function (lines) {
        LogView.setBuffer(lines || []);
      })
      .catch(function () {});

    call("getPlugins")
      .then(function (p) {
        Views.plugins(p);
      })
      .catch(function () {});

    call("getPrefList")
      .then(function (r) {
        Views.settings(r);
      })
      .catch(function () {});

    call("getBotctl")
      .then(function (b) {
        Views.botctl(b);
      })
      .catch(function () {});

    // 主题：跟随系统
    applyTheme("system");
    window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change", function () {
      if (document.documentElement.getAttribute("data-mode") !== "manual") {
        applyTheme("system");
      }
    });

    // 模拟 ticker：2.5s 一次，对齐 MainViewModel 的节奏
    setInterval(function () {
      if (Router.sub) return; // 子页不写 ui，等价于 homeVisible 判断
      var s = Store.state;
      if (!s.cpuHistory) return;
      var hist = s.cpuHistory.slice();
      var last = hist[hist.length - 1] || 12;
      var next = Math.max(2, Math.min(60, last + (Math.random() * 6 - 3)));
      hist.push(next);
      if (hist.length > 60) hist.shift();
      Store.apply({ cpuHistory: hist, cpu: next.toFixed(1) + "%" });
    }, 2500);

    // 模拟日志流入
    setInterval(function () {
      if (Router.tab !== "console") return;
      var t = new Date();
      var hh = String(t.getHours()).padStart(2, "0");
      var mm = String(t.getMinutes()).padStart(2, "0");
      var ss = String(t.getSeconds()).padStart(2, "0");
      var pool = [
        "[INFO] 心跳正常，代理运行中",
        "[INFO] 收到聊天消息 <Steve> 在哪",
        "[INFO] 插件心跳上报 CPU " + (10 + Math.floor(Math.random() * 8)) + "%",
        "[WARN] 内存使用较高：" + (480 + Math.floor(Math.random() * 60)) + " MB",
        "[INFO] 附近玩家 Alex，距离 " + (20 + Math.floor(Math.random() * 40)) + " 格",
      ];
      LogView.append(
        "[" + hh + ":" + mm + ":" + ss + "] " + pool[Math.floor(Math.random() * pool.length)]
      );
    }, 3200);

    Router.render();
    window.__zenithReady = true;
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", boot);
  } else {
    boot();
  }
})();
