# 版本记录

版本规则：**MAJOR.MINOR.PATCH** 语义化版本

| 位 | 什么时候 +1 | 例子 |
|---|---|---|
| **MAJOR** | 重大改版 / 架构变化（不兼容旧用法） | 1.x → 2.x |
| **MINOR** | 加新功能（向下兼容） | 2.1.x → 2.2.0 |
| **PATCH** | 修 Bug / 优化体验 | 2.2.0 → 2.2.1 |

`versionCode = MAJOR*10000 + MINOR*100 + PATCH`，单调递增，可直接覆盖安装。

---

## 1.3.1（对外版本号 / 内部 3.3.1）
**类型：新功能**

- **后台保活**：`:guard` 独立进程 + 无障碍 / 通知使用权托底，心跳 20 秒、断 75 秒拉起；
  划掉任务 1 秒自愈、崩溃 3 秒自愈（10 分钟 3 次熔断）、开机恢复、JobScheduler 15 分钟兜底。
  入口在「设置 → 更多 → 后台保活 / 防杀」，四项授权逐条跳转。
- **插件面板 Panel Spec v1**：插件在 manifest 里写 `panel` 段，App 按 schema 渲染原生控件；
  L1 走 `plugins/<id>/panel.json`，L2 走插件自己的 `/ui/state`、`/ui/set`、`/ui/action`。
- **在线安装运行时**：安装包 12 MB，首次启动从 Gitee 拉 JRE + jar（约 180 MB），不再内置。

> 版本号对照：内部开发号 3.3.1，对外发布号 1.3.1，versionCode 107。

---

## 3.3.1
**类型：修 Bug**

- 设置页快捷指令按钮改成 3 列网格铺满，最后一行不再留大片空白
- 目标服务器、构建通道芯片同样改为等宽铺满
- 版本选择列表改 4 列网格，末尾补位保持整齐
- MC 账号类型芯片保持原有自动换行样式

## 3.3.0
**类型：新功能**

- 顶部导航改为极简 Tab：无胶囊背景，未选中浅灰、选中主色，下方 3dp 圆角指示线（宽度=文字宽度），弹簧动画
- 面板凭据**自动获取**：直接读取插件生成的 `plugins/botctl/config.json`，不再手动填地址和密码
- 面板页改为「设置」页：自动凭据为主，手动指定折叠备用

## 3.2.1
**类型：优化**

- BotCtl 控制台 UI 全面云析化（圆形图标 + 标题、圆角卡片、胶囊 Tab、AnimatedContent 弹簧切换）
- 去重：移除「版本」Tab（Zenith 设置页已有）、「日志」Tab（Zenith 日志页已有）、状态页的血量/饱食条（主页已有）、游戏账号管理（设置页已有）
- 数量从 8 Tab 精简到 6 Tab

## 3.2.0
**类型：新功能**

- 移植 BotCtl 控制台（link-cle/zenith-botctl）：状态、白名单、日志、功能、版本、喊话、地图、账号
- 含 killAura 生物白名单、袭击助手两个浮层
- 插件页新增「botctl-panel 专项」：自动检测安装状态 + 一键安装 + 打开控制台
- 内置编译好的 botctl-panel.jar（45KB，1.21.4 通道）

## 3.1.0
**类型：新功能**

- 版本选择改为折叠式：点按钮展开名单再选，选完自动收起
- 展开动画用 expandVertically + fadeIn，从按钮下方长出
- 箭头 spring 弹簧旋转 180°

## 3.0.3
**类型：优化**

- 「让外网的朋友连进来」改名为「内网穿透」

## 3.0.2
**类型：优化**

- 子页面（内网穿透、使用说明等）改为云析风格：大标题 + 圆角卡片 + 圆形图标 + 圆点条目
- 修复内网穿透页蓝色按钮文字溢出

## 3.0.1
**类型：优化**

- 防掉帧：`ConfigRepo.dir()` 迁移逻辑只跑一次（减少 FUSE stat）、jar 大小 10 秒缓存、刷新频率 1.5s→2.5s、切 Tab 时冻结 ui 写入

## 3.0.0
**类型：重大改版**

- **分发方式重构**：JRE(59M) 和 jar(61M) 不再内置，改为首次安装时从 Gitee 分片下载
- APK 从 223M 降到 **23M**
- 16 个分片逐片 MD5 校验 + 整体校验 + 断点续传 + 坏片重试

## 2.2.2
**类型：优化**

- 瘦身：JRE 裁剪（删 jmods/demo/ct.sym/开发工具）省 87M
- 移除未用依赖 navigation-compose / appcompat / constraintlayout
- material-icons-extended → material-icons-core，DEX 从 66M 降到 34M

## 2.2.1
**类型：修 Bug**

- 安装失败弹窗显示真实错误，不再一律提示"确认存储空间够"

## 2.2.0
**类型：新功能**

- 日志页支持导出（系统文件选择器保存为 txt）
- 「清空」同时清掉底层缓冲

## 2.1.1
**类型：修 Bug**

- 补回 APK 里缺失的内置 JRE 打包和 ZenithProxy.jar（修复"空间够也安装失败"）
- 补齐 8 个 JRE 依赖库，ELF 依赖闭环检查通过

## 2.1.0
**类型：新功能**

- 数据目录迁移到应用专属外部目录 `/sdcard/Android/data/com.zenithmobile.app/files/zenith`
- config.json / ZenithProxy.jar / 插件 / 日志 用户在文件管理器可直接查看
- 首次启动自动从旧私有目录迁移

## 2.0.2
**类型：修 Bug**

- 修复设置在窄屏下芯片被挤成竖条的问题（改用 FlowRow 自动换行）

## 2.0.1
**类型：优化**

- 导航切换改用 spring 弹簧 + AnimatedContent，移除 NavHost 的开销
- 子页用 overlay state 管理，不压导航栈

## 2.0.0
**类型：重大改版**

- **完全重写为 Jetpack Compose** 单 Activity 多 Tab 架构
- 底部导航改成云析同款 ShortNavigationBar（Material 3 Expressive）
- 移除全部旧 View 系统 Activity / Fragment / 布局文件
