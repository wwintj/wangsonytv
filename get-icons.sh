#!/bin/bash
# 可选：从 Apple 公开的查询接口取各应用 Apple TV 版的高清图标，自己编译时会打包进去。
# 图标版权归各公司所有，所以不放在仓库里；没有它们，桌面会用应用自带的图标。
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p assets/icons
while read -r id pkg; do
  art=$(curl -fsS -m 20 "https://itunes.apple.com/lookup?id=$id&country=us&entity=tvSoftware" \
    | grep -oE '"artworkUrl512": *"[^"]+"' | head -1 | sed -E 's/.*"(https[^"]+)"/\1/') || art=
  [ -n "$art" ] || { echo "没有找到 $pkg"; continue; }
  curl -fsS -m 30 -o "assets/icons/$pkg.png" "${art%/*}/960x576bb.png" && echo "$pkg"
done <<'L'
363590051 com.netflix.ninja
544007664 com.google.android.youtube.tv
1666653815 com.wbd.stream
545519333 com.amazon.amazonvideo.livingroom
1446075923 com.disney.disneyplus
376510438 com.hulu.livingroomplus
L

# 乐播投屏没有 Apple TV 版，取手机版的方形图标。
art=$(curl -fsS -m 20 "https://itunes.apple.com/lookup?id=1116038378&country=cn" \
  | grep -oE '"artworkUrl512": *"[^"]+"' | head -1 | sed -E 's/.*"(https[^"]+)"/\1/') || art=
[ -z "$art" ] || { curl -fsS -m 30 -o assets/icons/com.hpplay.happyplay.aw.icon.png "${art%/*}/512x512bb.png" && echo com.hpplay.happyplay.aw; }
