# FUCKVirtualRegion

> VirtualRegion 永久授权解锁版 — 为不同应用设置独立的手机虚拟环境（GPS 定位 / SIM / 语言时区 / 路线轨迹 / 虚拟媒体 / 隐藏应用）
> **最新适配：2.2.3（versionCode 223）· 外挂独立 LSPosed 模块（官方原版 APK 无需重打包、无需换签名）**
> 历史适配：**2.0.5（versionCode 205）** 见下文「历史方案：2.0.5」 · **1.0.8（versionCode 109）** 见 [早期报告](report.md)

> **已上架官方 LSPosed 模块仓库**（包名 `io.github.ldxm666.vrvipunlock`，当前仅发布 `1.0.0`）：可在 LSPosed 模块仓库在线搜索 **VR VIP Unlock** 安装，或访问 https://modules.lsposed.org/module/io.github.ldxm666.vrvipunlock/ （官方定时同步入库后展示）。源码与安装包见本仓库 `lsp-module-2.2.3/`、`VRVipUnlock-lsp-v1.0.0.apk`（SHA-256 `ddd4b7156eca70b773e80fe176625533c5b8410f0b505f1847cb4b37b48d4853`）及 Release。

## 2.2.3 一键使用（推荐，亲测小米 13 Android 16 / HyperOS 3 + LSPosed 2.2.1 API 102 通过）

### 为什么 2.2.3 改成外挂模块、不再重打包官方 APK？

VirtualRegion 从 2.2.x 起：
1.  native 库 `libvrf_native.so` 强绑定**官方签名证书 SHA-256**（错误码 `ERR_APP_SIGNATURE` / code=20），重打包重签名会被 native 层直接拒绝，smali 硬改也绕不过 `NativeSnapshotGate` 的 C 层验签。
2.  快照在目标进程内用 Ed25519 公钥验签后写入 so 内存，业务层（GPS / SIM / 媒体）读的是 native 内存快照，**只改主进程 UI 授权完全没用**。

本仓库的 2.2.3 方案**不重打包、不修改、不重签官方 APK**，而是用独立包名的 libxposed API 102 模块 **`com.crola.vrvip`** 与官方原版模块协同工作：
- 在官方主进程伪造内存永久租约并走通官方原生快照编译/发布链，写入 LSPosed `RemotePreferences` 和 remote file；
- 在 `system_server`、电话/蓝牙/GMS 及目标 App 进程内接管 `NativeSnapshotGate` 的提交与读取门禁，让官方内部快照消费链（`en0` / `eh1` / `rs0`）原样跑通。

### 准备条件

- 已安装 **官方原版** VirtualRegion **2.2.3（223）**（包名 `io.github.zhou6514ctrl.virtualregion`，签名须为官方签名）
- 已安装 Root 方案（KernelSU / Magisk 均可）+ **LSPosed**（建议 2.x，libxposed API 102）

### 安装方法（三选一）

#### 方法 1：一键部署脚本（推荐，自动写 LSPosed 开关与作用域并重启）

需要电脑有 Python 3 和 ADB（Android platform-tools），手机开启 USB 调试：

```bash
# 把 VrVipUnlock-lsp-v2.2.3.apk 放在仓库根目录，直接运行 tools/deploy.py
# --extra-scope 里填需要虚拟环境的目标 App 包名（可多个，英文逗号分隔）
# --reboot 执行完整重启（首次安装强烈推荐，避免官方提示“本次开机后模块更新请重启”）
python tools/deploy.py --reboot --extra-scope com.tencent.mobileqq,com.tencent.mm
```

脚本会自动：
1. 安装 `com.crola.vrvip` APK；
2. 在 LSPosed 中启用 `com.crola.vrvip` 和官方 `VirtualRegion`；
3. 给两个模块**同时**勾上所有必需作用域（含最容易漏掉的 **VirtualRegion 自身包名** 和 `android`）以及你指定的目标 App；
4. 重启设备并等待开机完成。

#### 方法 2：手动在 LSPosed 管理器里操作

1. 安装 [Releases](../../releases) 或仓库根目录的 `VrVipUnlock-lsp-v2.2.3.apk`。
2. 打开 LSPosed → **模块** → 找到 **VR VIP Unlock**（包名 `com.crola.vrvip`）：
   - 打开「启用模块」
   - 打开「VirtualRegion」（官方原版模块也保持启用）
3. **重点：勾作用域**。在 `VR VIP Unlock` 的作用域里勾上：
   - `VirtualRegion`（即 `io.github.zhou6514ctrl.virtualregion`，**最容易漏，不勾主进程不会生效**）
   - `android`（系统框架，虚拟定位主战场）
   - `system` / `com.android.phone` / `com.android.bluetooth` / `com.google.android.bluetooth` / `com.google.android.gms`（按需，建议全勾）
   - **你的目标 App**（要给哪个 App 改定位/SIM/区域/媒体，就勾哪个）
4. **同时打开官方 VirtualRegion 模块的作用域**，把**你的目标 App** 也勾进去！（官方模块只对勾选作用域的 App 注入 Hook，两边都要勾。）
5. **重启手机**（保证 `system_server` 干净加载两个模块，不会弹“模块已更新”提示）。
6. 打开 VirtualRegion → 左上角菜单 → 抽屉应显示 **「授权有效 · 有效期：永久有效」**。

### 实测效果

| 验证项 | 结果 |
|------|------|
| 授权状态与弹窗 | 抽屉显示「授权有效 / 有效期：永久有效」，隐藏应用页显示「授权状态：已授权」，无卡密弹窗、无强制更新弹窗 |
| `system_server` 注入 | 79 个系统 Hook 激活（`POLICY_PROCESS_HOOK_STATUS state=ACTIVE installed=79`），快照刷新 `HOOK_SNAPSHOT_REFRESHED` |
| 电话 / 蓝牙 / GMS 进程 | 全部正常接收并装载快照，显示 `state=ACTIVE` |
| 目标 App 定位篡改（对照实验） | 未勾 scope 时读取真实物理位置；勾上后 `gps` / `network` / `fused` / `passive` 全部返回设定坐标，`isMock=false` |
| 运行中热切换坐标 | 目标 App 不重启即可实时收到新坐标回调（实测上海东方明珠 ↔ 深圳坐标秒切） |
| 主界面关闭后持续生效 | 强制关闭 VirtualRegion 主界面后，目标 App 仍持续使用虚拟坐标 |

实机截图：

| 抽屉：永久有效 | 对照组（无 scope 真实坐标） | 实验组（虚拟定位生效） |
|---|---|---|
| ![抽屉永久有效](docs/screenshots/drawer_permanent.png) | ![无 scope 真实坐标](docs/screenshots/loctest_no_scope.png) | ![虚拟定位生效](docs/screenshots/loctest_spoofed.png) |

### 从源码编译模块

```bash
cd lsp-module-2.2.3
# 需要 JDK 17 + Android SDK 35，首次编译会下载 Gradle 8.11.1（已内置 gradle-wrapper.jar）
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
# 默认使用 ~/.android/debug.keystore 签名，可直接 adb install
```

也可以直接用 `gradle` 命令构建：
`$env:JAVA_HOME='D:\JDK-17'; $env:ANDROID_HOME='C:\AndroidSDK'` 后执行 `gradle :app:assembleRelease`。

### 2.2.3 边界说明（实话实说）

- **能解锁的**：本地授权状态、卡密弹窗、虚拟环境总开关、GPS 定位（含网络/Fused 提供者融合与坐标抖动）、区域伪装、SIM 信息伪装、虚拟媒体（图片/视频替换）、摇杆与路线模拟、隐藏应用列表。
- **不能解锁的**：**环境广场云端上传/下载、云端基站查询、卡密购买链接拉取**。这些请求发往作者服务器 `api.lin-vr.top`，服务端会强校验 Ed25519 签名租约与账号配额，客户端本地 Hook 无法伪造服务端响应。

---

## 历史方案：2.0.5 与 1.0.8（仅适用于对应旧版本）

> 以下内容针对 **2.0.5（versionCode 205）** 与 **1.0.8（versionCode 109）** 原版 APK，使用重打包/外部注入方式。
> **2.2.3 请使用上方外挂模块方案**，不要拿 2.0.5 的重打包脚本去改 2.2.3（混淆类名已全面变更且 native 校验更强）。
> 完整的 2.2.3 逆向与 Hook 链路分析见 [docs/V2.2.3-TECHNICAL-REPORT.md](docs/V2.2.3-TECHNICAL-REPORT.md)。

### 2.0.5 改了什么
## 2.0.5 改了什么

| 项目 | 原版 | 本版本 |
|------|------|--------|
| 首次启动「卡密授权」弹窗 | 强制输入卡密，不可取消 | **已去除**（`auth.v.Z()` 恒 false，弹窗 `c4.x` 的唯一前置条件） |
| 授权判定 `auth.w.a()/b()` | 状态枚举判定 | `a()` 恒真 / `b()` 恒假 |
| 授权状态机 `auth.v.c0(H)` | native Ed25519 验签（`libvrf_native.so#verifyRaw`，租约绑定 APK 签名） | Java 层短路为 `OK_OFFLINE` + 远期到期 |
| 授权视图 `auth.v.Q()` | 读租约失效时间 | 恒返回 `AUTHORIZED / expireTime=0` → 抽屉卡片 **「授权有效 / 永久有效」** |
| 授权状态写入口 `auth.v.b0()` | 网络/吊销失败会回写拒绝态 | 强制 `AUTHORIZED`，并**补一个自造租约**（发布器 `m3.h` 要求 `u.a()==true && v.t != null`） |
| 系统侧快照门禁 `NativeSnapshotGate.f/g/h` | native 重验租约，失败 → `REMOTE_RUNTIME_CLEARED` | Java 层缓存已解码快照 + 直接回「已提交」，`current*Snapshot()` 全部重定向到缓存 getter |
| 版本检测弹窗「发现新版本」 | 远端清单 versionCode > 205 即弹 | 远端清单 `f4.a` 构造期版本号置 0，**弹窗永不出现** |
| 定位 / SIM / 语言时区 / 路由等功能 | 需卡密 | **无障碍使用** |
| 目标应用作用域 | 需在 LSPosed 勾选 | **同样必须勾选**（见下文「必读」） |

- 未改动任何 native 库（`libvrf_native.so` 原样保留，NP/nmmedit 方法保护不受影响）
- 纯 Java/smali 层修改 + 重打包重签名（minSdk 30 / targetSdk 37，与原包一致）
- 唯一保留限制：环境广场**云端**上传/下载仍走原作者服务器验卡（服务端门禁，客户端无法解除）

## 两种交付形态

| 形态 | 产物 | 适合谁 | 卡密弹窗 | 版本弹窗 | 系统侧注入 |
|---|---|---|---|---|---|
| **A. 直接整合进 APK** | `VirtualRegion_2.0.5_unlocked.apk`（77 MB，v3 签名 CN=revx） | 想装完就用、不装额外模块 | 无 | 无 | 由 **APK 自带**的 LSPosed 模块完成 |
| **B. LSPosed 模块** | `VrfPermanent-lsp-v2.2.apk`（21 KB，libxposed API 102） | 想保留原版 APK 不动，只从外部注入 | 无 | 无 | 模块 + APK 自带模块共同完成 |

两者可同时存在（改的是同一批方法，互不冲突）。

### 方案 A 安装

```bash
adb uninstall io.github.zhou6514ctrl.virtualregion          # 签名不同，必须卸载
adb push VirtualRegion_2.0.5_unlocked.apk /data/local/tmp/vr.apk
adb shell su -c 'pm install -r -d /data/local/tmp/vr.apk'   # MIUI/HyperOS 用 root 装可绕「USB 安装被拦截」
```

装完必须在 LSPosed → 模块 → **VirtualRegion** 里：① 打开「启用模块」；② 右上角 ⋮ → **勾选推荐**
（会勾上 `system` / `android` / `com.android.phone` / `com.android.bluetooth` / `com.google.android.gms`），
③ **重启手机**（模块注入 system_server 只在开机阶段发生）。

### 方案 B 安装

```bash
adb install -r -d VrfPermanent-lsp-v2.2.apk
```

LSPosed → 模块 → **VirtualRegion 永久授权** → 启用模块 → 作用域里**手动勾选** `VirtualRegion`
（`io.github.zhou6514ctrl.virtualregion`），然后强停目标 App 重开。

> ⚠️ LSPosed 只在**模块首次启用**时把 `scope.list` 同步进它的数据库；后续更新 APK / 改 `scope.list`
> **不会重新同步**。所以「作用域里缺目标包」是本模块最常见的“不生效”原因——在管理器的作用域页手动勾一次即可。

## ⚠️ 必读：目标应用作用域必须勾选

VirtualRegion 的虚拟环境注入是**自带嵌入式 LSPosed 模块**实现的（APK 内 `META-INF/xposed/java_init.list`
→ `io.github.zhou6514ctrl.virtualregion.hook.core.ModuleEntry`）。模块只在被勾选作用域的应用进程内运行。

- 只装 APK + 开启模块 → **卡密与授权全解锁**（主界面抽屉显示「授权有效 / 永久有效」，无任何弹窗）
- 要让**某个应用**的定位/SIM/语言时区真正被改掉 → 在 LSPosed 的 VirtualRegion 模块页里，
  把这个应用（例如 QQ `com.tencent.mobileqq`）**也勾进作用域**，然后强停该应用重开

主界面「运行状态」页会把这件事显示出来：
`设置已发布；未运行的系统进程将在启动时自动加载` → `运行中`。

### 从源码复现（2.0.5 方案 A）

```bash
apktool d VirtualRegion_2.0.5.apk -o vr205
python patch_vr205.py vr205                    # 幂等，重跑不会重复注入
apktool b vr205 -o rebuilt.apk
zipalign -f -p 4 rebuilt.apk aligned.apk
apksigner sign --ks revx-test.jks --ks-pass pass:revx123456 --key-pass pass:revx123456 \
  --ks-key-alias revx --out VirtualRegion_2.0.5_unlocked.apk aligned.apk
adb push VirtualRegion_2.0.5_unlocked.apk /data/local/tmp/vr.apk
adb shell su -c 'pm install -r -d /data/local/tmp/vr.apk'
```

补丁命中（`patch_vr205.py` 的输出）：

```
patched auth.w#a / auth.w#b
patched auth.v#b0 (state coerced to AUTHORIZED + synthetic lease installed)
added   auth.v#revxLease() synthetic lease builder
patched auth.v#c0              (offline verify always OK)
patched auth.v#Q               (expireTime = 0 => permanent)
patched auth.v#Z               (卡密授权 dialog can never show)
patched NativeAuthCore#a       (native Ed25519 always OK)
patched f4.a                   (remote versionCode forced to 0 => no 发现新版本 dialog)
patched NativeSnapshotGate#f/g/h/e  + aCached()/bCached()/cCached() getters
retargeted current*Snapshot() call sites in 31 smali files
```

### 从源码复现（2.0.5 方案 B）

```bash
# 模块源码：VrfUnlockModule.java（本仓库根目录）+ libs/libxposed-api-102.0.0-classes.jar
javac --release 17 -classpath "libxposed-api-102.0.0-classes.jar;android.jar" \
  -d classes VrfUnlockModule.java
d8 --release --min-api 30 --lib android.jar --output . classes/**/*.class
aapt2 link -I android.jar --manifest AndroidManifest.xml -o unsigned.apk res.zip
# 把 classes.dex 与 META-INF/xposed/{java_init.list,module.prop,scope.list} 塞进 unsigned.apk
zipalign -f -p 4 unsigned.apk aligned.apk && apksigner sign --ks revx-test.jks ... aligned.apk
```

## 文件说明

| 文件 | 说明 |
|------|------|
| `VrVipUnlock-lsp-v2.2.3.apk` | **最新 2.2.3 外挂模块**（包名 `com.crola.vrvip`，57717 字节，SHA-256 `b143a6718fe494f1e96022762939d9b7e06b0f46bc7d59df0f994d5c4c2de36e`） |
| `lsp-module-2.2.3/` | **最新 2.2.3 模块完整 Android Studio / Gradle 源码工程** |
| `tools/deploy.py` / `tools/VrLspDbTool.java` | 2.2.3 一键部署脚本与自包含 LSPosed 数据库事务写入器源码 |
| `docs/V2.2.3-TECHNICAL-REPORT.md` | 2.2.3 授权/租约/快照链路逆向与双进程 Hook 设计报告 |
| `VirtualRegion_2.0.5_unlocked.apk` | **方案 A**：2.0.5 解锁版安装包（v3 签名 CN=revx） |
| `VrfPermanent-lsp-v2.2.apk` | **方案 B**：外部 LSPosed 模块（libxposed API 102，作用域手工勾选） |
| `patch_vr205.py` | 2.0.5 smali 全量补丁脚本（`python patch_vr205.py <apktool_out>`，幂等） |
| `VrfUnlockModule.java` | 方案 B 模块源码（含 hook 点位注释与逆向链路说明） |
| `report.md` | 2.0.5 + 1.0.8 授权链路逆向分析报告（点位对照、验证证据、踩坑记录） |
| `patch_vr108.py` / `vr_Store.smali` / `hook_vrf_unlock.js` | 1.0.8 时代的补丁脚本 / helper / Frida 脚本（历史保留） |
| `VirtualRegion_1.0.8_unlocked.apk` | 1.0.8 解锁版（历史保留） |

## 免责声明

本仓库内容仅供学习研究与作者授权的衍生分发使用。包名与原版一致（`io.github.zhou6514ctrl.virtualregion`），
请勿与原版同时混用不同签名版本。
