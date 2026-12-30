# wangsonytv

把索尼电视的桌面换成 Apple TV 的样子。不用 root，原来的桌面一直留着，一条命令就能换回去。

![主页](docs/home.jpg)

| 全部应用 | 长按图标 |
|---|---|
| ![全部应用](docs/apps.jpg) | ![长按菜单](docs/menu.jpg) |

**有什么：**

- 玻璃底栏放六个常用应用，选中时放大发光
- 移到哪个应用，上方就出现它的内容卡片，部分应用会自动播放预告片
- 按“上”进入卡片，按确定直接打开
- 图标、文字和卡片用真 4K 画（多数电视的系统界面只有 1080p）
- 没有广告，没有账号，不收集数据

> 只在国行 **索尼 XR-75X91L（安卓 10）** 上测试过。其他安卓电视可能能用，但没有验证。

## 三步装好

### 1. 电视上打开调试

1. 设置 → 系统 → 关于，在“版本号”上连按 7 次确定键，直到提示已进入开发者模式
2. 设置 → 系统 → 开发者选项，打开 **USB 调试**
3. 在网络设置里记下电视的 IP 地址

不同型号的菜单名字会有些不同。

### 2. 电脑上准备

电脑和电视要在同一个网络里。Mac 用 [Homebrew](https://brew.sh) 装 adb：

```bash
brew install android-platform-tools
```

下载这个项目：

```bash
git clone https://github.com/wwintj/wangsonytv.git && cd wangsonytv
```

再从 [Releases](https://github.com/wwintj/wangsonytv/releases/latest) 下载 `tv-home.apk`，放进这个文件夹。

### 3. 安装

把 `电视IP` 换成你记下的地址。电视上会弹出授权框，选“允许”，如果脚本提示连不上就再运行一次。

```bash
./install.sh 电视IP
```

脚本会先把原桌面和系统设置备份到 `backup/`，再安装并设为默认桌面。

<details>
<summary>用 Windows，或者想自己一条条执行</summary>

先查出原来的桌面，**把输出的最后一行记下来**，恢复时要用：

```
adb connect 电视IP:5555
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

安装并设为默认：

```
adb install -r tv-home.apk
adb shell pm grant com.home.tvlauncher android.permission.READ_TV_LISTINGS
adb shell cmd package set-home-activity com.home.tvlauncher/.HomeActivity
```

恢复原桌面：

```
adb shell cmd package set-home-activity 刚才记下的那一行
adb uninstall com.home.tvlauncher
```

</details>

## 换回原来的桌面

```bash
./restore.sh 电视IP
```

只想先换回去、不卸载新桌面：

```bash
KEEP=1 ./restore.sh 电视IP
```

装好以后不再需要调试，建议在电视上把 USB 调试关掉。

## 怎么用

| 按键 | 作用 |
|---|---|
| 左右 | 选应用，上方内容跟着变 |
| 上 | 从底栏进入卡片 |
| 下 | 看全部应用 |
| 长按确定 | 移动位置、隐藏、卸载 |
| 主页键 | 回到第一个图标 |

壁纸、预告片开关、声音和 4K 都在“桌面选项”（紫色图标）里。如果进出应用时电视闪屏，把“画面清晰度”改成“普通”。

## 装 YouTube、Netflix 这些应用

这里**不提供**第三方应用的安装包，版权属于各家公司，请自己从正规渠道获取，并用自己的账号登录。

国行电视没有谷歌商店。如果你另有一台装了这些应用的谷歌电视或电视棒，可以从自己的设备上复制。以 Netflix 为例，先看它由哪几个文件组成：

```bash
adb -s 电视棒地址 shell pm path com.netflix.ninja
```

把列出的每个文件用 `adb -s 电视棒地址 pull 文件路径` 取下来，再一起装到电视上：

```bash
adb -s 电视IP:5555 install-multiple *.apk
```

- 应用要求的安卓版本不能高于你的电视。我这台是安卓 10，电视棒上的 Netflix 可以装，有些应用就不行，要另找支持安卓 10 的版本。
- 不管从哪里拿到安装包，装之前先核对签名，确认没被改过：`apksigner verify --print-certs 文件.apk`

## 自己编译

截图里的版本带有这些高清图标。需要 JDK 17，以及 Android SDK 的 platform 34 和 build-tools 34.0.0。没有用 Gradle，也没有第三方库。

```bash
./get-icons.sh
```

```bash
./build.sh
```

第一条可以不运行。它会下载几个应用的高清图标，只供你自己使用；不运行就用应用自带的图标，Releases 里的版本也是这样。

第一次编译会生成 `signing.keystore`，请留好，以后更新要用同一个。如果电视上已经装了 Releases 版，要先运行 `./restore.sh` 卸载，才能装自己编译的版本。

| 文件 | 内容 |
|---|---|
| `HomeActivity.java` | 主界面、按键、菜单 |
| `Hero.java` | 上方卡片和预告片 |
| `Crisp.java` | 4K 绘制 |
| `Squircle.java` `Glass.java` | 连续圆角、玻璃效果 |
| `Shelf.java` | 读取应用公开的推荐内容 |

## 已知限制

- “继续观看”只有应用自己向安卓公开时才会出现，Netflix、HBO Max、Disney+ 目前都没有公开。这时显示的是它们官方 YouTube 频道的视频，点开会进 YouTube。
- 只有底栏的六个应用有上方内容。
- 预告片来自 Apple 的公开榜单，是标清，和选中的应用不一定完全对应。卡片和预告片需要能访问 YouTube 和 Apple 的网络。

## 说明

个人兴趣项目，和 Apple、Sony 以及文中提到的公司都没有关系，相关名称和标志归各自所有。改动电视有风险，请自行判断。
