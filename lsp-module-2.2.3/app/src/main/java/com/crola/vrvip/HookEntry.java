package com.crola.vrvip;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

public final class HookEntry extends XposedModule {
    public static final String TARGET_PACKAGE = "io.github.zhou6514ctrl.virtualregion";

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        V.bind(this);
        String proc = "unknown";
        try {
            proc = param.getProcessName();
        } catch (Throwable ignored) {
        }
        V.log("onModuleLoaded proc=" + proc + " sysServer=" + safeSys(param) + " fw=" + getFrameworkName() + "/" + getFrameworkVersion());
        if (safeSys(param) || "system".equals(proc) || "android".equals(proc)) {
            try {
                InjectedHooks.ensureWatcher(this, getClass().getClassLoader());
            } catch (Throwable t) {
                V.err("ensureWatcher in onModuleLoaded failed", t);
            }
        }
    }

    private static boolean safeSys(ModuleLoadedParam p) {
        try {
            return p.isSystemServer();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        dispatch(param == null ? null : param.getPackageName(), safeCl(param));
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (param == null) return;
        ClassLoader cl = null;
        try {
            cl = param.getClassLoader();
        } catch (Throwable ignored) {
        }
        dispatch(param.getPackageName(), cl);
    }

    private ClassLoader safeCl(PackageLoadedParam param) {
        try {
            ClassLoader cl = param.getDefaultClassLoader();
            if (cl != null) return cl;
        } catch (Throwable ignored) {
        }
        try {
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            if (cl != null) return cl;
        } catch (Throwable ignored) {
        }
        return getClass().getClassLoader();
    }

    private void dispatch(String pkg, ClassLoader cl) {
        if (pkg == null || cl == null) return;
        try {
            if (TARGET_PACKAGE.equals(pkg)) {
                V.log("main-process callback pkg=" + pkg + " cl=" + cl);
                MainHooks.install(this, cl);
            } else {
                // 注入进程（system_server / phone / 目标 App 等）：挂钩类加载以桥接 VR 快照门禁
                InjectedHooks.ensureWatcher(this, cl);
            }
        } catch (Throwable t) {
            V.err("dispatch failed pkg=" + pkg, t);
        }
    }

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        V.bind(this);
        try {
            V.log("onSystemServerStarting cl=" + (param != null ? param.getClassLoader() : null));
            InjectedHooks.ensureWatcher(this, param != null ? param.getClassLoader() : getClass().getClassLoader());
        } catch (Throwable t) {
            V.err("onSystemServerStarting failed", t);
        }
    }
}