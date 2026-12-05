# hello-plugin — 最小示例

一个能编译、能装、能在 App 里长出面板的插件。只做三件事：

1. 读 `<plugins>/hello-zenith/panel.json`（App 写进去的开关和间隔）；
2. 每 `interval` 秒往同目录写一次 `hello.json`；
3. 在代理日志里打印每次配置变化。

## 编译

```bash
./build.sh                    # 用仓库里的 app/src/main/assets/ZenithProxy.jar
./build.sh /path/to/ZenithProxy.jar
# Windows: build.bat
```

需要 JDK 21+。产物：`build/hello-zenith.jar`。

## 安装

App 的插件页只接受 jar 直链或 GitHub `owner/repo`，不读本地文件。本地调试：

```bash
cd build && python -m http.server 8000
```

手机浏览器能打开 `http://<电脑 IP>:8000/hello-zenith.jar` 后，在 App 里填这个地址。
装完**重启代理**。

## 看效果

- 插件页出现 `● hello-zenith v1.0.0`，底部有「面板」按钮；
- 打开面板，改「写入间隔」为 3 秒；
- 日志里出现 `[hello] 配置更新 rev=… interval=3s`；
- `adb shell run-as com.zenithmobile.app cat files/zenith/plugins/hello-zenith/hello.json`
  能看到 `seq` 每 3 秒加一。

改造成自己的插件时，记得把 `HelloPlugin.ID` 和 `res/zenithproxy.plugin.json` 里的 `id`
一起换掉（id 规则：小写字母开头，只含 `a-z0-9-_`）。
