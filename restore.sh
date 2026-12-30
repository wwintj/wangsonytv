#!/bin/bash
# 恢复电视原来的桌面，并卸载新桌面。
#   ./restore.sh 电视IP            恢复并卸载
#   KEEP=1 ./restore.sh 电视IP     只恢复默认，新桌面留着
set -uo pipefail
[ $# -ge 1 ] || { echo "用法：./restore.sh 电视IP"; exit 1; }
cd "$(dirname "$0")"
ADB="$(command -v adb || echo "${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb")"
T="$1:5555"
# 优先用安装时的备份；没有备份就用国行索尼自带的桌面。
ACT=$(cat "$(cat backup/LATEST 2>/dev/null)/home.txt" 2>/dev/null)
ACT="${ACT:-com.dangbei.TVHomeLauncher/com.dangbei.leard.leradlauncher.ui.sony.main.MainActivity}"
OLD="${ACT%%/*}"
"$ADB" connect "$T"
[ "$("$ADB" -s "$T" get-state 2>/dev/null)" = device ] || { echo "连不上电视：请确认调试已打开"; exit 1; }
sh() { "$ADB" -s "$T" shell "$@" </dev/null | tr -d '\r'; }
sh pm enable "$OLD"
sh cmd package set-home-activity "$ACT"
sh input keyevent KEYCODE_HOME
now=$(sh cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)
echo "当前默认桌面：$now"
case "$now" in "$OLD"/*) ;; *) echo "没有恢复成功，新桌面先不卸载"; exit 1;; esac
if [ -z "${KEEP:-}" ] && sh pm list packages com.home.tvlauncher | grep -q .; then sh pm uninstall com.home.tvlauncher; fi
echo "已恢复原桌面"
