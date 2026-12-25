#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
deploy.py — VirtualRegion 2.2.3 永久授权 LSPosed 模块一键部署工具

功能：
  1. 安装模块 APK（默认安装脚本同目录上级/Release 下载的 APK，可用 --apk 指定）。
  2. 启用破解模块 `com.crola.vrvip` 与官方 VR `io.github.zhou6514ctrl.virtualregion`，开启 developer_mode。
  3. 给两个模块都勾上必需的 scope（尤其容易漏掉的 VR 自身包名 `io.github.zhou6514ctrl.virtualregion` 和 `android`），
     并可通过 `--extra-scope 包1,包2` 把目标 App 同时加进两个模块的 scope。
  4. 可选重启使 system_server 干净加载新模块（`--reboot` 完整重启，或默认 `--soft-reboot` 软重启 zygote/system_server）。

优先使用 LSPosed 官方 `lspctl`（LSPosed >= 2.x 自带）；若设备无 `lspctl` 或 developer_mode 尚未生效，
自动回退到内置预编译的 `lsp_db_tool.jar`（通过 Android 原生 SQLiteDatabase 事务写入原库 WAL，不替换 inode）。

依赖：Python 3.8+、Android platform-tools（`adb` 在 PATH 中，或用 `--adb` 指定）。
"""
import argparse
import base64
import os
import shutil
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
CRACK_PKG = "com.crola.vrvip"
OFFICIAL_PKG = "io.github.zhou6514ctrl.virtualregion"

# 两个模块都必须勾的系统作用域（VR 主包是破解模块的 Scope 重点！）
COMMON_SCOPES = [
    OFFICIAL_PKG,
    "android",
    "system",
    "com.android.phone",
    "com.android.bluetooth",
    "com.google.android.bluetooth",
    "com.google.android.gms",
]

# developer_mode=true 的 Java 序列化 Boolean.TRUE 字节（hex）
DEV_MODE_HEX = "ACED0005737200116A6176612E6C616E672E426F6F6C65616ECD207280D59CFAEE0200015A000576616C7565787001"


def run(cmd, timeout=60, check=False):
    r = subprocess.run(cmd, capture_output=True, timeout=timeout)
    out = r.stdout.decode("utf-8", errors="replace")
    err = r.stderr.decode("utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"命令失败: {cmd}\n{out}\n{err}")
    return r.returncode, out, err


class Device:
    def __init__(self, adb, serial=None):
        self.adb = adb
        self.serial = serial

    def _base(self):
        args = [self.adb]
        if self.serial:
            args += ["-s", self.serial]
        return args

    def adb_cmd(self, args, timeout=60):
        return run(self._base() + args, timeout=timeout)

    def shell(self, cmd, root=True, timeout=45):
        if root:
            b64 = base64.b64encode(cmd.encode("utf-8")).decode("ascii")
            inner = f"echo '{b64}' | base64 -d > /data/local/tmp/.vr_d.sh; sh /data/local/tmp/.vr_d.sh; rm -f /data/local/tmp/.vr_d.sh"
            return self.adb_cmd(["shell", f"su -c '{inner}'"], timeout=timeout)
        return self.adb_cmd(["shell", cmd], timeout=timeout)


def find_lspctl(dev):
    rc, out, _ = dev.shell("ls -1 /data/adb/modules/zygisk_lsposed/lspctl /data/adb/modules/zygisksu*/lspctl /data/adb/modules/*/lspctl 2>/dev/null | head -1")
    path = out.strip().splitlines()[0].strip() if out.strip() else ""
    if not path:
        return None
    rc, out, _ = dev.shell(f"{path} status 2>&1")
    return path if "LSPosed" in out else None


def lspctl_supports_enable(lspctl, dev):
    rc, out, _ = dev.shell(f"{lspctl} module enable --help 2>&1")
    return "Usage:" in out or "PACKAGE" in out


def apply_via_lspctl(dev, lspctl, extra_scopes):
    scopes = list(COMMON_SCOPES)
    for s in extra_scopes:
        if s not in scopes:
            scopes.append(s)

    if lspctl_supports_enable(lspctl, dev):
        for pkg in (CRACK_PKG, OFFICIAL_PKG):
            print(f"[lspctl] module enable {pkg}")
            dev.shell(f"{lspctl} module enable --user 0 {pkg} 2>&1")

    # 确保官方 VR 自身模块在 lspd 中已启用（LSPosed UI 首次启用时会同步 scope.list，我们补关键 scope）
    for mod in (CRACK_PKG, OFFICIAL_PKG):
        for s in scopes:
            _, out, _ = dev.shell(f"{lspctl} scope add {mod} {s} --user 0 2>&1")
            if "not installed" in out.lower():
                print(f"  [skip] {s} 未安装")
            else:
                print(f"  [scope] {mod} += {s}")


def apply_via_db_tool(dev, extra_scopes, dev_mode_hex):
    mod_scopes = list(COMMON_SCOPES) + [s for s in extra_scopes if s not in COMMON_SCOPES]
    # lsp_db_tool 默认只给官方补非主包的系统 scope（官方无需 hook 自身主包）
    off_scopes = [s for s in COMMON_SCOPES if s != OFFICIAL_PKG] + [s for s in extra_scopes if s not in COMMON_SCOPES]
    remote_jar = "/data/local/tmp/vr_lsp_db_tool_deploy.jar"
    local_jar = os.path.join(HERE, "lsp_db_tool.jar")
    dev.adb_cmd(["push", local_jar, remote_jar], timeout=60)
    try:
        cmd = (
            f"pm path {CRACK_PKG} | head -1 > /dev/null; "
            f"MOD_APK=$(pm path {CRACK_PKG} | head -1 | cut -d: -f2); "
            f"OFF_APK=$(pm path {OFFICIAL_PKG} | head -1 | cut -d: -f2); "
            f"DB=/data/adb/lspd/config/modules_config.db; "
            f"BAK=/data/adb/lspd/config/modules_config.db.vr_unlock_bak_$(date +%s); "
            f"CLASSPATH={remote_jar} app_process /system/bin VrLspDbTool "
            f"\"$DB\" \"{dev_mode_hex}\" 1 \"{CRACK_PKG}\" \"$MOD_APK\" \"{OFFICIAL_PKG}\" \"$OFF_APK\" "
            f"\"{','.join(mod_scopes)}\" \"{','.join(off_scopes)}\" 0 \"$BAK\" 1"
        )
        rc, out, err = dev.shell(cmd, timeout=60)
        print(out)
        if rc != 0 or "APPLY_SUCCESS" not in out:
            raise RuntimeError(f"写入 LSPosed 数据库失败:\n{err}")
    finally:
        dev.shell(f"rm -f {remote_jar}")


def soft_reboot_and_wait(dev):
    print("[soft-reboot] 重启 zygote/system_server 使配置生效（不重启内核）...")
    # 后台分离执行，防止杀掉 system_server 连带中断 adb shell 等待
    dev.shell("(sleep 1; killall zygote64; sleep 1; killall zygote) >/dev/null 2>&1 &")
    time.sleep(5)
    dev.adb_cmd(["wait-for-device"], timeout=180)
    for _ in range(90):
        _, out, _ = dev.shell("getprop sys.boot_completed", root=False, timeout=10)
        if out.strip() == "1":
            break
        time.sleep(2)
    dev.shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; input keyevent 82", root=False)
    print("[soft-reboot] 开机完成")


def full_reboot_and_wait(dev):
    print("[reboot] 完整重启设备...")
    dev.adb_cmd(["reboot"], timeout=15)
    time.sleep(6)
    dev.adb_cmd(["wait-for-device"], timeout=180)
    for _ in range(90):
        _, out, _ = dev.shell("getprop sys.boot_completed", root=False, timeout=10)
        if out.strip() == "1":
            break
        time.sleep(2)
    dev.shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; input keyevent 82", root=False)
    print("[reboot] 开机完成")


def main():
    ap = argparse.ArgumentParser(description="VirtualRegion 2.2.3 VIP Unlock LSPosed 模块一键部署")
    ap.add_argument("--apk", default=None, help="破解模块 APK 路径（默认自动找仓库根目录的 VrVipUnlock-lsp-*.apk）")
    ap.add_argument("--extra-scope", default="", help="需要虚拟环境的目标 App 包名（逗号分隔），会同时加入两个模块的 scope")
    ap.add_argument("--serial", "-s", default=None, help="ADB 设备序列号（多设备时必填）")
    ap.add_argument("--adb", default=None, help="adb 可执行文件路径（默认自动查找 PATH / ANDROID_HOME）")
    g = ap.add_mutually_exclusive_group()
    g.add_argument("--reboot", action="store_true", help="部署后完整重启手机（最干净彻底）")
    g.add_argument("--no-reboot", action="store_true", help="只安装写库，不重启（需之后自行重启手机）")
    args = ap.parse_args()

    adb = args.adb or shutil.which("adb")
    if not adb and os.environ.get("ANDROID_HOME"):
        cand = os.path.join(os.environ["ANDROID_HOME"], "platform-tools", "adb.exe" if os.name == "nt" else "adb")
        if os.path.exists(cand):
            adb = cand
    if not adb:
        sys.exit("未找到 adb，请安装 Android platform-tools 并加入 PATH，或用 --adb 指定路径")

    apk = args.apk
    if not apk:
        root_dir = os.path.dirname(HERE)
        cands = sorted(f for f in os.listdir(root_dir) if f.startswith("VrVipUnlock-lsp-") and f.endswith(".apk"))
        if cands:
            apk = os.path.join(root_dir, cands[-1])
    if not apk or not os.path.exists(apk):
        sys.exit("未找到模块 APK，请用 --apk 指定 VrVipUnlock-lsp-v2.2.3.apk 的路径")

    extra = [x.strip() for x in args.extra_scope.split(",") if x.strip()]
    dev = Device(adb, args.serial)

    rc, out, _ = dev.adb_cmd(["get-state"])
    if "device" not in out:
        sys.exit("未检测到已连接的 ADB 设备（请开启 USB 调试或网络调试）")

    print(f"[1/4] 安装模块 APK: {apk}")
    rc, out, err = dev.adb_cmd(["install", "-r", "-g", os.path.abspath(apk)], timeout=120)
    print(out.strip())
    if "Success" not in out:
        sys.exit(f"安装失败: {out}\n{err}")

    rc, off_path, _ = dev.adb_cmd(["shell", "pm", "path", OFFICIAL_PKG])
    if "package:" not in off_path:
        print(f"[警告] 未检测到官方 VirtualRegion ({OFFICIAL_PKG})，请先安装官方 2.2.3 原版 APK！")

    print("[2/4] 配置 LSPosed 模块开关与作用域")
    lspctl = find_lspctl(dev)
    if lspctl and lspctl_supports_enable(lspctl, dev):
        print(f"[lspctl] 使用 LSPosed 官方管理接口: {lspctl}")
        try:
            apply_via_lspctl(dev, lspctl, extra)
            print("[lspctl] 完成")
        except Exception as e:
            print(f"[lspctl] 部分操作失败，回退到直接事务写库: {e}")
            apply_via_db_tool(dev, extra, DEV_MODE_HEX)
    else:
        print("[db-tool] 未检测到可用的 lspctl（或首次部署），使用内置 Android 原生 SQLite 事务工具写库")
        apply_via_db_tool(dev, extra, DEV_MODE_HEX)

    print("[3/4] 授予官方 VirtualRegion 定位等运行时权限")
    dev.shell(
        f"pm grant {OFFICIAL_PKG} android.permission.ACCESS_FINE_LOCATION 2>/dev/null; "
        f"pm grant {OFFICIAL_PKG} android.permission.ACCESS_COARSE_LOCATION 2>/dev/null; "
        f"pm grant {OFFICIAL_PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null"
    )

    print("[4/4] 重启生效")
    if args.no_reboot:
        print("按 --no-reboot 要求跳过重启。请务必手动重启一次手机后再打开 VirtualRegion！")
    elif args.reboot:
        full_reboot_and_wait(dev)
        print("部署完成！打开 VirtualRegion，左上角抽屉查看「授权有效 / 永久有效」。")
    else:
        # 若模块是本次首次启用，完整重启可确保官方不弹“本次开机后更新”提示；否则软重启
        soft_reboot_and_wait(dev)
        print("软重启完成。若打开 VR 提示『检测到模块在本次开机后更新，请重启手机』，请手动重启手机一次即可消除。")


if __name__ == "__main__":
    main()
