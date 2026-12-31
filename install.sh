#!/bin/bash
# 备份电视原来的桌面，然后安装新桌面并设为默认。
#   ./install.sh 电视IP [tv-home.apk]
set -euo pipefail
[ $# -ge 1 ] || { echo "用法：./install.sh 电视IP [tv-home.apk]"; exit 1; }
cd "$(dirname "$0")"
ADB="$(command -v adb || echo "${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb")"
T="$1:5555"; APK="${2:-}"; NEW=com.home.tvlauncher
if [ -z "$APK" ]; then for f in build/tv-home.apk tv-home.apk; do [ -f "$f" ] && APK="$f" && break; done; fi
if [ -z "$APK" ]; then
  echo "正在下载 tv-home.apk ..."
  curl -fL -o tv-home.part https://github.com/wwintj/wangsonytv/releases/latest/download/tv-home.apk && mv tv-home.part tv-home.apk && APK=tv-home.apk ||
    { echo "下载失败：请打开 https://github.com/wwintj/wangsonytv/releases/latest 手动下载 tv-home.apk，放进这个文件夹再运行"; exit 1; }
fi
[ -f "$APK" ] || { echo "找不到 $APK"; exit 1; }
"$ADB" connect "$T"
[ "$("$ADB" -s "$T" get-state 2>/dev/null)" = device ] || { echo "连不上电视：请打开 USB/网络调试，并在电视上点“允许”"; exit 1; }
sh() { "$ADB" -s "$T" shell "$@" </dev/null | tr -d '\r'; }
home() { sh cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1; }

old=$(home)
case "$old" in
  $NEW/*) echo "新桌面已经是默认，这次只更新，不重复备份";;
  */*ResolverActivity|"") echo "电视现在没有默认桌面，请先在电视上选好原来的桌面再运行"; exit 1;;
  */*)
    d="backup/$(date +%Y%m%d-%H%M%S)"; mkdir -p "$d"
    echo "$old" > "$d/home.txt"
    for s in system secure global; do sh settings list $s > "$d/settings-$s.txt"; done
    sh pm list packages -f > "$d/packages.txt"
    p=$(sh pm path "${old%%/*}" | head -1); "$ADB" -s "$T" pull "${p#package:}" "$d/original-home.apk" </dev/null >/dev/null || true
    echo "$d" > backup/LATEST
    echo "原桌面 $old 已备份到 $d";;
  *) echo "认不出原来的桌面：$old"; exit 1;;
esac

# 更新时先离开桌面，让正在播放的预告片停下来。播放中被强行结束，电视会一直占着解码器，
# 其他应用（比如 Netflix）就放不了片子，要重启电视才恢复。
sh am start -a android.settings.SETTINGS >/dev/null; sleep 3
"$ADB" -s "$T" install -r "$APK"
sh pm grant $NEW android.permission.READ_TV_LISTINGS || true   # 读取各应用公开的推荐内容
sh appops set $NEW SYSTEM_ALERT_WINDOW allow || true   # 让桌面能在待机时回到前台，开机就是桌面
sh cmd package set-home-activity $NEW/.HomeActivity
sh input keyevent KEYCODE_HOME
now=$(home); echo "当前默认桌面：$now"
case "$now" in $NEW/*) echo "完成。想换回去：./restore.sh $1";; *) echo "没有设置成功，请运行 ./restore.sh $1"; exit 1;; esac
