#!/bin/bash
# 把下载好的应用装到电视上，支持 .apk、.xapk、.apkm。
#   ./install-app.sh 电视IP 下载的文件
set -euo pipefail
[ $# -eq 2 ] || { echo "用法：./install-app.sh 电视IP 下载的文件"; exit 1; }
[ -f "$2" ] || { echo "找不到文件：$2"; exit 1; }
ADB="$(command -v adb || echo "${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb")"
T="$1:5555"; TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT

# 作者在自己电视上用过的版本：主安装包的 SHA-256、应用、版本。
KNOWN='
10c37016a0e91420e7f6cece104506e5250becf29e5657116bb4a0581f7fc411 com.hulu.livingroomplus C59F39CFP3.10.33
ab66596a190b0204d001391e56e87a32e21d3eb1bf879013d85ecf4bd2071a28 com.disney.disneyplus 26.23.1+rc1-2026.12.17
f435642a49527b5b943e3cfe12393ffe8e0fdfa194173eb57dd9f43317fc7384 com.wbd.stream 22.2.0.77
e361c55a84c9cc41427ef7704ec590fecca42df9cad8e25b4fc9ebfde306aba3 com.amazon.amazonvideo.livingroom 6.24.15+v16.0.1.422-allAbis
1539c0a525a0dd53fbe95a0f269c2051a68e2938e887b19273427dd9d7e9c03a com.apple.atve.androidtv.appletv 15.0.0
904703f77ac373e79e80012c38a871c3614c753f066e30ae4629afc66d605a03 com.netflix.ninja 8.3.11 build 12041
4e054845710aae17d1d46e8c00bc095237ab928d7cdfc17a819f0c6166ce4f86 com.google.android.youtube.tv 8.07.302
'
case "$2" in
  *.xapk|*.apkm) unzip -qo "$2" '*.apk' -d "$TMP" || { echo "文件打不开，可能没下载完整，请重新下载"; exit 1; };;
  *.apk) cp "$2" "$TMP/base.apk";;
  *) echo "只支持 .apk、.xapk、.apkm"; exit 1;;
esac

base=; for f in "$TMP"/*.apk; do case "${f##*/}" in config.*|split_config.*) ;; *) base=$f;; esac; done
[ -n "$base" ] || { echo "文件里没有找到主安装包"; exit 1; }
sum=$({ shasum -a 256 "$base" 2>/dev/null || sha256sum "$base"; } | cut -d' ' -f1)
if hit=$(echo "$KNOWN" | grep "^$sum "); then
  echo "核对通过，和作者用的完全一样：${hit#* }"
else
  echo "注意：这个文件不在核对过的名单里，可能是版本不同，也可能被人改过。"
  read -r -p "仍然要装请输入 y：" a || a=
  [ "$a" = y ] || { echo "没有安装"; exit 1; }
fi

"$ADB" connect "$T"
[ "$("$ADB" -s "$T" get-state 2>/dev/null)" = device ] || { echo "连不上电视：请打开 USB 调试，并在电视上点“允许”"; exit 1; }
abi=$("$ADB" -s "$T" shell getprop ro.product.cpu.abi </dev/null | tr -d '\r' | tr - _)
set --
for f in "$TMP"/*.apk; do
  case "$f" in *config.arm64_v8a.apk|*config.armeabi_v7a.apk|*config.armeabi.apk|*config.x86.apk|*config.x86_64.apk)
    case "$f" in *config."$abi".apk) ;; *) continue;; esac;; # 别的芯片用的，跳过
  esac
  set -- "$@" "$f"
done
echo "正在安装，大的应用要等一两分钟 ..."
if [ $# -eq 1 ]; then "$ADB" -s "$T" install -r "$1"; else "$ADB" -s "$T" install-multiple -r "$@"; fi
echo "装好了，回到桌面就能看到。"
