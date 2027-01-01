# wangsonytv

把索尼电视的桌面换成 Apple TV 的样子。**免费、没有广告、不用 root，一条命令就能换回原来的桌面。**

![主页](docs/home.jpg)

![全部应用](docs/apps.jpg)

> 只在国行 **索尼 XR-75X91L（安卓 10）** 上测试过，其他安卓电视没有验证。

## 三步装好（Mac）

不会写代码也能装，照着复制就行。用 Windows 的看[这里](#用-windows)。

### 1. 打开电视的调试

1. 设置 → 系统 → 关于，在“版本号”上连按 7 次确定键
2. 设置 → 系统 → 开发者选项，打开 **USB 调试**
3. 在网络设置里记下电视的 **IP 地址**，类似 `192.168.1.20`

不同型号的菜单名字会有点不一样。电脑和电视要连同一个网络。

### 2. 准备电脑

1. 点[下载这个项目](https://github.com/wwintj/wangsonytv/archive/refs/heads/main.zip)，双击解压
2. 打开“终端”，装连接电视用的小工具（没有 brew 的话，先到 [brew.sh](https://brew.sh/zh-cn/) 按首页说明装好）：

```bash
brew install android-platform-tools
```

### 3. 安装

在终端里输入 `cd` 和一个空格，把解压出来的文件夹拖进去，按回车。再运行下面这条，`电视IP` 换成你记下的地址：

```bash
bash install.sh 电视IP
```

电视上弹出授权框时选“允许”。如果提示连不上，再运行一次就好。

它会自动下载桌面、备份原来的桌面，再换成新的。**装完建议把电视的 USB 调试关掉。**

## 换回原来的桌面

```bash
bash restore.sh 电视IP
```

## 怎么用

| 遥控器 | 作用 |
|---|---|
| 左右 | 选应用，上方内容跟着变 |
| 上 | 进入上方的卡片，左右循环翻看，按确定打开 |
| 下 | 看全部应用 |
| 长按确定 | 移动、隐藏、卸载应用 |
| 主页键 | 回到第一个图标 |

紫色的“桌面选项”里可以换壁纸、选**天气城市**、开关预告片和声音。

按电源键关机，下次打开就是桌面。想接着显示关机前的应用，把“开机回到桌面”关掉。

如果进出应用时电视闪屏，把“画面清晰度”改成“普通”。

## 装 Netflix、YouTube 这些应用

国行电视没有谷歌商店，可以自己下载安装包再装进去。安装包的版权属于各家公司，**这里不提供下载**，但下面这些版本在我的电视上都能用：

| 应用 | 版本 | 到哪里找 | 搜这个名字最准 |
|---|---|---|---|
| Netflix | 8.3.11（build 12041） | [APKMirror](https://www.apkmirror.com) | `com.netflix.ninja` |
| Disney+ | 26.23.1 | [APKMirror](https://www.apkmirror.com) | `com.disney.disneyplus` |
| Apple TV | 15.0.0 | [APKMirror](https://www.apkmirror.com) | `com.apple.atve.androidtv.appletv` |
| YouTube | 8.07.302 | [APKPure](https://apkpure.com) | `com.google.android.youtube.tv` |
| HBO Max | 22.2.0.77 | [APKPure](https://apkpure.com) | `com.wbd.stream` |
| Prime Video | 6.24.15 | [APKPure](https://apkpure.com) | `com.amazon.amazonvideo.livingroom` |
| Hulu | 3.10.33 | [APKPure](https://apkpure.com) | `com.hulu.livingroomplus` |

要选**电视版**（Android TV），别下成手机版。下载好以后，一条命令装进电视，`.apk`、`.xapk`、`.apkm` 都可以：

```bash
bash install-app.sh 电视IP 下载的文件
```

它会先核对文件是不是和我用的完全一样，不一样会提醒你。看片要用自己的账号，网络也要能访问这些服务。

## 手机投屏

安卓手机可以直接投，iPhone 要多一步。看[手机投屏说明](docs/casting.md)。

## 常见问题

**会不会把电视弄坏？** 它只是一个普通应用，不改系统文件，原来的桌面一直都在。不过改动电视总有风险，请自己判断。

**图标为什么和截图不一样？** 截图用了高清图标，版权属于各家公司，所以下载版里没有，用的是应用自带的图标，会稍有不同。想要一样的效果，看下面的“自己编译”。

**想暂停预告片或静音？** 按“上”选中正在播放的卡片，再按一次“上”，右上角出现暂停和静音按钮，按“下”收起。

**上方没有内容？** 只有底栏的六个应用有。卡片和预告片来自 Netflix 官网、爱奇艺、YouTube 和 Apple，电视的网络要能访问它们。Netflix 不向桌面提供“继续观看”，所以显示的是它官网公布的本周热门，按电视所在地区取，在哪张上停 3 秒就播放哪张的预告片，最多 30 秒；别的应用没有提供内容时，显示它官方 YouTube 频道的视频。YouTube 只把个人推荐交给 Google TV 系统的电视，国行电视拿不到，它的网页播放器也要先登录才肯播放，所以这一行前面几张是近期热门电影的预告片（来自 Apple 影视商店，停 3 秒就播放，按确定在 YouTube 里搜索），后面是几个大频道的热门视频，只显示图片。

**奇异果TV 那一行怎么不播放预告片？** 爱奇艺只公开片单和剧照，没有公开预告片，所以这一行是会自己移动的图片：正在热播的电影和电视剧。按确定时，电影直接全屏播放；电视剧会接着上次看到的那一集播放。单独收费的影片不会出现。

**想在桌面看到自己的 YouTube 推荐？** 在“桌面选项”里打开“我的 YouTube 推荐”，再从桌面打开 YouTube，允许截取屏幕。之后一分钟内，桌面会从 YouTube 首页记下完整显示的推荐视频（在首页多翻几下就能多记几个），放到 YouTube 这一行（这时不再放预告片和热门视频），只有图片，按确定直接播放（这时才用标题去 YouTube 查是哪个视频，查不到就打开搜索）。点推荐看完视频、回到 YouTube 首页时也会更新：看视频时不截屏，只在声音停下或响起时看一眼是不是回到了首页。只认第一次看到的那个账号；识字在电视上离线完成，截图不保存也不上传，只留下封面和标题；关掉开关就全部删除。

**为什么要“显示在其他应用上层”权限？** 安卓 10 要有它，桌面才能在关机时回到前台。它不会在别的应用上面显示任何东西。不给也能用，只是开机会停在关机前的应用。

**会收集我的信息吗？** 不会，没有账号，也没有统计。它只联网取天气和空气质量（Open-Meteo）、影片内容（Netflix、爱奇艺、YouTube、Apple）。

## 用 Windows

下面的命令我没有在 Windows 上试过。先下载 [adb](https://developer.android.com/tools/releases/platform-tools?hl=zh-cn) 和 [tv-home.apk](https://github.com/wwintj/wangsonytv/releases/latest/download/tv-home.apk)，放在同一个文件夹，在那里打开命令行。

先连上电视，查出原来的桌面。**最后一行要记下来**，换回去时用：

```
adb connect 电视IP:5555
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

安装：

```
adb install -r tv-home.apk
adb shell pm grant com.home.tvlauncher android.permission.READ_TV_LISTINGS
adb shell appops set com.home.tvlauncher SYSTEM_ALERT_WINDOW allow
adb shell cmd package set-home-activity com.home.tvlauncher/.HomeActivity
```

换回去：

```
adb shell cmd package set-home-activity 刚才记下的那一行
adb uninstall com.home.tvlauncher
```

<details>
<summary><b>自己编译（给会写代码的人）</b></summary>

需要 JDK 17，以及 Android SDK 的 platform 34 和 build-tools 34.0.0。纯 Java，没有 Gradle。唯一的第三方库是谷歌的离线识字（ML Kit），第一次编译时从谷歌的仓库自动下载，约 25 MB。

```bash
bash get-icons.sh   # 可选：下载高清图标，只供自己使用
bash build.sh
bash install.sh 电视IP
```

第一次编译会生成 `signing.keystore`，请留好，以后更新要用同一个。如果电视上装的是下载版，要先运行 `restore.sh` 卸载。

城市列表里没有你住的地方，可以把“名字 纬度 经度”写成一行，存为 `place.txt`，放到电视的 `/sdcard/Android/data/com.home.tvlauncher/files/`。

| 文件 | 内容 |
|---|---|
| `HomeActivity.java` | 主界面、按键、菜单 |
| `HomeApp.java` | 待机时回到桌面 |
| `Hero.java` | 上方卡片和预告片 |
| `FilmButton.java` | 预告片上的暂停、静音按钮 |
| `Netflix.java` | Netflix 的本周热门、片名和预告片 |
| `Iqiyi.java` | 爱奇艺正在热播的内容 |
| `Weather.java` `Sky.java` `Divider.java` | 天气、空气质量和天气图标 |
| `Art.java` `Emblem.java` | 应用图标 |
| `Crisp.java` | 4K 绘制 |
| `Recs.java` `Find.java` | 读取自己的 YouTube 推荐，按标题找到视频 |
| `Squircle.java` `Glass.java` | 圆角、玻璃效果 |
| `Shelf.java` | 读取应用公开的推荐内容 |

</details>

---

个人兴趣项目，和 Apple、Sony 以及文中提到的公司都没有关系，相关名称和标志归各自所有。
