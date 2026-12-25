## VirtualRegion 2.2.3 永久授权解锁（外挂 LSPosed 模块版）

适配 **VirtualRegion 2.2.3 (versionCode 223)** 官方原版 APK，**无需重打包、无需替换官方 APK 签名**。
已在小米 13 / Android 16 (HyperOS) / KernelSU / LSPosed 2.2.1 (API 102) 实机验证通过。

### 下载与安装

1. 确保手机已安装 **官方原版 VirtualRegion 2.2.3** 与 LSPosed（Root 环境）。
2. 下载下方 Assets 中的 **`VrVipUnlock-lsp-v2.2.3.apk`**（包名 `com.crola.vrvip`），安装到手机。
3. 在 LSPosed 中启用 **VR VIP Unlock** 和官方 **VirtualRegion** 两个模块。
4. **作用域必须同时勾好两边**：
   - `VR VIP Unlock` 作用域勾上：`VirtualRegion`（自身包名，**最容易漏**）、`android`、`system`、`com.android.phone`、蓝牙、GMS、以及**所有需要虚拟环境的第三方目标 App**。
   - 官方 `VirtualRegion` 模块的作用域也勾上**所有需要虚拟环境的第三方目标 App**。
5. **重启手机**一次。
6. 打开 VirtualRegion → 左上角菜单 → 应显示「授权有效 · 有效期：永久有效」，可直接创建/选择环境应用到已勾 scope 的目标 App。

> 懒人一键方式：克隆仓库后执行
> `python tools/deploy.py --reboot --extra-scope 你的目标App包名1,你的目标App包名2`
> 脚本自动完成安装、LSPosed 启用、两边作用域写入与重启。

### 本版验证结果

- 卡密弹窗彻底拦截、强制永久授权状态，版本更新弹窗不再出现。
- `system_server`（79 个系统 Hook）、`com.android.phone`、蓝牙、GMS 进程全部正常装载快照（`state=ACTIVE` / `HOOK_SNAPSHOT_REFRESHED`）。
- 目标 App 实测 `gps` / `network` / `fused` / `passive` 定位全部返回虚拟坐标且 `isMock=false`；支持不重启目标 App 热切换坐标；关闭 VR 主界面后依然生效。

### 边界说明

云端功能（环境广场上传/下载、云端基站查询、卡密购买）由作者服务器验证租约签名，本地模块无法解锁；本地全部虚拟化与注入功能均可使用。

### 校验值

- 文件：`VrVipUnlock-lsp-v2.2.3.apk`
- 大小：`57717` bytes
- SHA-256：`b143a6718fe494f1e96022762939d9b7e06b0f46bc7d59df0f994d5c4c2de36e`

技术细节与完整源码见仓库内 `lsp-module-2.2.3/` 与 `docs/V2.2.3-TECHNICAL-REPORT.md`。
