#!/usr/bin/env bash
#
# 编译内置插件 zn-state-bridge.jar。
#
# 产物直接写到 app/src/main/assets/plugins/，Gradle 打包时会一起塞进 APK，
# App 首次启动时释放到私有目录的 plugins/ 下，由 ZenithProxy 的 ServiceLoader 加载。
#
# 需要 JDK 21 或更高（ZenithProxy 是 Java 21 字节码，javac 17 读不了），
# 以及 app/src/main/assets/ZenithProxy.jar（按 README「准备运行环境」先放好）。
#
# 用法：
#   tools/build-plugin.sh                    # 用 PATH 里的 javac
#   JAVA_HOME=/path/to/jdk-21 tools/build-plugin.sh
#
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/tools/state-plugin/src"
RES="$ROOT/tools/state-plugin/res"
# 可用 ZENITH_JAR 指定别处的 jar，就不用临时放进 assets（忘了删会被打进 APK）
API="${ZENITH_JAR:-$ROOT/app/src/main/assets/ZenithProxy.jar}"
OUT="$ROOT/app/src/main/assets/plugins/zn-state-bridge.jar"
WORK="$ROOT/tools/state-plugin/build"

JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAR="${JAVA_HOME:+$JAVA_HOME/bin/}jar"

if ! command -v "$JAVAC" >/dev/null 2>&1; then
    echo "找不到 javac，请装 JDK 21+ 或设置 JAVA_HOME" >&2
    exit 1
fi

if [ ! -f "$API" ]; then
    echo "缺少 $API" >&2
    echo "先按 README 的「准备运行环境」把 ZenithProxy.jar 放到 assets/ 下" >&2
    exit 1
fi

# javac 17 会在读 ZenithProxy 的 class 时报 "wrong version 65.0"，提前挡掉，
# 免得报错信息看起来像代码写错了
VER="$("$JAVAC" -version 2>&1 | sed -n 's/.* \([0-9][0-9]*\).*/\1/p' | head -1)"
if [ -n "$VER" ] && [ "$VER" -lt 21 ]; then
    echo "当前 javac 是 $VER，需要 21 或更高（ZenithProxy 是 Java 21 字节码）" >&2
    exit 1
fi

rm -rf "$WORK"
mkdir -p "$WORK/classes" "$(dirname "$OUT")"

echo "编译 zenithmobile/bridge/*.java"
# -proc:none：ZenithProxy 自带注解处理器是 Java 21 编译的，用不上，跳过更省事
"$JAVAC" --release 21 -proc:none -encoding UTF-8 \
    -cp "$API" -d "$WORK/classes" \
    "$SRC"/zenithmobile/bridge/*.java

echo "打包 META-INF / plugin.json"
cp -r "$WORK/classes/." "$WORK/"
cp -r "$RES/." "$WORK/"
rm -rf "$WORK/classes"

( cd "$WORK" && "$JAR" --create --file "$OUT" . )

echo "完成：$OUT（$(wc -c < "$OUT") 字节）"
echo "记得跑 ./gradlew assembleRelease 重新出包"
