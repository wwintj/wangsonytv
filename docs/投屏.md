# 手机投屏

在国行索尼 XR-75X91L（安卓 10）上试过，其他型号可能不同。

## 安卓手机：直接投

索尼自带的投屏还在，只是被藏起来了。

1. 在新桌面上打开绿色的“屏幕镜像”
2. 手机打开“无线投屏”或“投射屏幕”，选电视的名字

打开这个画面时，电视的 Wi-Fi 会暂时断开，退出后几秒就恢复。

## iPhone：两种办法

国行电视没有自带的 AirPlay，要靠一个接收应用。

### 办法一：装 LiteCast（轻投）

[LiteCast](https://github.com/Jaqennn/LiteCast) 免费、开源，就是为国行索尼做的。我看过它的源代码，没有发现可疑的地方，但**还没有在自己的电视上装过**。安装方法看它的首页。

### 办法二：让自带的乐播退回原厂版

**这是我现在用的办法**，iPhone 能镜像，目前没有弹收费。步骤多一些，而且需要能屏蔽域名的路由器（我用的是 OpenWrt 加 PassWall）。

**1. 路由器屏蔽乐播的域名。** PassWall → 规则列表 → 屏蔽列表，每行一个：

```
hpplay.cn
hpplay.com.cn
lebo.cn
lebo.com.cn
hpplay.cdn.cibn.cc
cp66.ott.cibntv.net
cp666.ott.cibntv.net
lebotob.oss-cn-shenzhen.aliyuncs.com
```

下面的 IP 框里再加一个，这是它的更新服务器：

```
120.77.74.81
```

**2. 关掉电视的“私人 DNS”。** 不关的话，电视会绕过路由器，屏蔽不起作用：

```bash
adb connect 电视IP:5555
```

```bash
adb shell settings put global private_dns_mode off
```

检查一下，看到 `unknown host` 就说明屏蔽成功：

```bash
adb shell ping -c 1 hpplay.cn
```

**3. 停用“应用中心”。** 不停用的话，它几秒钟就会把新版乐播装回来：

```bash
adb shell pm disable-user --user 0 com.sony.dangbeimarket
```

**4. 乐播退回原厂版：**

```bash
adb shell pm uninstall com.hpplay.happyplay.aw
```

我这台退回的是 8.15.88。在电视上打开一次乐播，再用 iPhone 的“屏幕镜像”连接。看到升级提示不要点。

**要知道的：**

- 停用应用中心以后，不能再用它安装和更新应用
- 乐播的程序里还写了别的 IP，仍然会连自家服务器，所以以后收不收费不能保证

**全部改回去：**

```bash
adb shell pm enable com.sony.dangbeimarket
```

```bash
adb shell settings delete global private_dns_mode
```

再把路由器里的屏蔽删掉。

## 投不了的

Netflix、Disney+ 这类有版权保护的影片，用手机投会黑屏，请直接用电视上的应用看。
