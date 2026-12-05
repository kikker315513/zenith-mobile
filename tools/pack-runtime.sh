#!/usr/bin/env bash
# 重新生成 app/src/main/assets/runtime/jre-arm64.pack
#
# 运行环境来源：Termux 官方 aarch64 OpenJDK 25（bionic 编译，能在 Android 上直接跑）
#   https://packages.termux.dev/apt/termux-main/pool/main/o/openjdk-25/
# 依赖库：libandroid-spawn / libandroid-support / libc++_shared / libz / libiconv / openssl / libjpeg
#   注意 libc++_shared.so 是 libandroid-spawn.so 的硬依赖，漏了会在真机上 dlopen 失败：
#   library "libc++_shared.so" not found → java 自检 exit=6
#   （来源：Termux 的 libc++ 包，pool/main/libc/libc++/）
# 信任库：任意 JDK 25 的 lib/security/cacerts（JKS 与平台无关）
#
# 用法： ./tools/pack-runtime.sh /path/to/zenith-assets-workdir
set -euo pipefail

WORK="${1:-./build-assets}"
OUT="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/runtime"
mkdir -p "$OUT"

if [ ! -d "$WORK/jre-final" ]; then
  echo "缺少 $WORK/jre-final，请先按 README 的「运行环境来源」一节解包并组装" >&2
  exit 1
fi

echo "==> 统计未压缩体积"
python - "$WORK/jre-final" <<'PY'
import os,sys
root=sys.argv[1]; total=0
for dp,_,fn in os.walk(root):
    for n in fn: total+=os.path.getsize(os.path.join(dp,n))
open(os.path.join(root,'..','jre-size.txt'),'w').write(str(total))
print('uncompressed bytes:', total)
PY
cp "$WORK/jre-size.txt" "$OUT/jre-size.txt"

echo "==> 打包 tar.gz"
python - "$WORK/jre-final" "$OUT/jre-arm64.pack" <<'PY'
import os,sys,tarfile
src,out=sys.argv[1],sys.argv[2]
with tarfile.open(out,'w:gz',compresslevel=6) as t:
    for name in sorted(os.listdir(src)):
        t.add(os.path.join(src,name), arcname=name)
print('written', out)
PY

ls -lh "$OUT"
