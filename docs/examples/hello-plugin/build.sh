#!/usr/bin/env bash
#
# 编译示例插件，产出 build/hello-zenith.jar
#
# 需要 JDK 21+（ZenithProxy 本身是 Java 21 字节码），
# 以及仓库里的 app/src/main/assets/ZenithProxy.jar（按 README「准备运行环境」放）。
#
# 用法：
#   ./build.sh
#   ./build.sh /path/to/ZenithProxy.jar
#
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROXY_JAR="${1:-$ROOT/../../../app/src/main/assets/ZenithProxy.jar}"
WORK="$ROOT/build"
OUT="$WORK/hello-zenith.jar"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAR="${JAVA_HOME:+$JAVA_HOME/bin/}jar"

if [ ! -f "$PROXY_JAR" ]; then
    echo "找不到 $PROXY_JAR" >&2
    echo "把 ZenithProxy.jar 放到 app/src/main/assets/ 下，或用第一个参数指定路径" >&2
    exit 1
fi

VER="$("$JAVAC" -version 2>&1 | sed -n 's/.* \([0-9][0-9]*\).*/\1/p' | head -1)"
if [ -n "$VER" ] && [ "$VER" -lt 21 ]; then
    echo "当前 javac 是 $VER，需要 21 或更高" >&2
    exit 1
fi

rm -rf "$WORK"
mkdir -p "$WORK/classes"

echo "编译 …"
# -proc:none：不用注解处理器，manifest 是手写的
"$JAVAC" --release 21 -proc:none -encoding UTF-8 \
    -cp "$PROXY_JAR" -d "$WORK/classes" \
    $(find "$ROOT/src" -name '*.java')

cp -r "$WORK/classes/." "$WORK/"
cp -r "$ROOT/res/." "$WORK/"
rm -rf "$WORK/classes"

( cd "$WORK" && "$JAR" --create --file "$OUT" . )

echo "完成：$OUT（$(wc -c < "$OUT") 字节）"
echo
echo "装到手机（App 插件页只收 URL，不收本地文件）："
echo "  本机试：cd \"$WORK\" && python -m http.server 8000"
echo "          App 里填 http://<电脑局域网 IP>:8000/hello-zenith.jar"
echo "  正式发：把 jar 传到 GitHub Release，App 里填 owner/repo"
