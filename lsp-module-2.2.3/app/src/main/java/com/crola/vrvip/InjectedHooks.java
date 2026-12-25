package com.crola.vrvip;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

public final class InjectedHooks {
    private static final String NSG_CLASS = "io.github.zhou6514ctrl.virtualregion.auth.NativeSnapshotGate";
    private static final String MODULE_ENTRY = "io.github.zhou6514ctrl.virtualregion.hook.core.ModuleEntry";

    /** 已被我们接管的 VR 模块类加载器（每个进程通常 1 个，用 Set 兼容多加载器场景） */
    private static final Set<ClassLoader> sAttemptedLoaders = Collections.newSetFromMap(new ConcurrentHashMap<ClassLoader, Boolean>());
    private static final Set<ClassLoader> sHandledVrLoaders =
            Collections.newSetFromMap(new ConcurrentHashMap<ClassLoader, Boolean>());

    /** 已安装过 ClassLoader.loadClass 监听的 loader（key = identity hash + 引用，避免重复 Hook 导致 O(n^2)） */
    private static final List<ClassLoader> sWatchedLoaders = Collections.synchronizedList(new ArrayList<ClassLoader>());

    /** 按 VR ClassLoader 隔离的快照缓存（目标进程 VR 类由独立 ClassLoader 加载，对象类型必须与 VR 一致） */
    private static final ConcurrentHashMap<ClassLoader, GateCache> sCaches =
            new ConcurrentHashMap<ClassLoader, GateCache>();

    private static volatile XposedModule sModule;
    private static volatile boolean sBridgeHookInstalled = false;

    private static final class GateCache {
        volatile Object modSnapshot;       // ModuleSnapshot (slot 1)
        volatile Object targetSimSnapshot; // TargetSimSnapshot (slot 2)
        volatile Object regionalSnapshot;  // RegionalSnapshot (slot 3)
        volatile Object an0HiddenApps;     // an0 (hidden apps)
        volatile long ver1 = -1L;          // slot 1 version (== snapshot_config_version == ms.b)
        volatile long ver2 = -1L;          // slot 2 version (== target_sim_revision_v1 == ms.b)
        volatile long ver3 = -1L;          // slot 3 version (== regional_revision_v1 == ms.b)
        volatile long hiddenRev = -1L;
        volatile long ver4 = -1L;
        volatile Object mediaSnapshot;
        volatile String deviceId = "";
        volatile String keyId = "";
    }

    private InjectedHooks() {
    }

    private static GateCache cacheFor(ClassLoader vrCl) {
        GateCache c = sCaches.get(vrCl);
        if (c == null) {
            c = new GateCache();
            GateCache prev = sCaches.putIfAbsent(vrCl, c);
            if (prev != null) c = prev;
        }
        return c;
    }

    public static void ensureWatcher(XposedModule mod, ClassLoader seedCl) {
        if (mod == null) return;
        sModule = mod;
        installLoaderWatcher(mod);
        discoverViaFrameworkRegistry(mod);

        // 1. 直接探测 seedCl 能否加载 VR 类（在第三方 App 进程里 LSPosed 将 VR 模块 dex 挂进独立 loader，父加载器可能可见）
        if (seedCl != null) {
            tryAttachVrClassLoader(mod, seedCl);
            try {
                ClassLoader parent = seedCl.getParent();
                int hops = 0;
                while (parent != null && hops < 5) {
                    tryAttachVrClassLoader(mod, parent);
                    parent = parent.getParent();
                    hops++;
                }
            } catch (Throwable ignored) {
            }
        }

        // 2. 枚举系统内已知相关 ClassLoader（LoadedApk 路径查找也可，但 loadClass 钩子已能拦截所有后续加载）
        // 同时在 system_server 里主动用 Class.forName 走系统 boot classloader / 当前线程 context loader 尝试触发一次
        try {
            Thread t = Thread.currentThread();
            ClassLoader ctxCl = t.getContextClassLoader();
            if (ctxCl != null) {
                installLoaderWatcher(mod);
                tryAttachVrClassLoader(mod, ctxCl);
            }
        } catch (Throwable ignored) {
        }
        // 3. 兜底轮询：前 25 秒每 500ms 尝试常见加载器（防止 VR ModuleEntry 在我们模块之前已实例化完毕）
        try {
            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            final int[] ticks = {0};
            final ClassLoader seed = seedCl;
            final XposedModule mRef = mod;
            Runnable task = new Runnable() {
                @Override
                public void run() {
                    try {
                        ticks[0]++;
                        discoverViaFrameworkRegistry(mRef);
                        if (ticks[0] < 45) h.postDelayed(this, 1000L);
                    } catch (Throwable ignored) {
                    }
                }
            };
            h.postDelayed(task, 1000L);
        } catch (Throwable ignored) {
        }
    }

    private static boolean isWatched(ClassLoader cl) {
        synchronized (sWatchedLoaders) {
            for (ClassLoader c : sWatchedLoaders) {
                if (c == cl) return true;
            }
            return false;
        }
    }

    /**
     * 反射读取框架内部静态表 y0.k（ConcurrentHashMap 模块信息表，值含 e:KeySetView<XposedModule> 模块实例集合）。
     * 纯 Java 反射 Field.get 不受 LSPosed hook() 禁止 Hook 框架内部类的限制。
     */
    private static void discoverViaFrameworkRegistry(XposedModule mod) {
        try {
            ClassLoader[] candidates = new ClassLoader[]{
                    mod.getClass().getClassLoader(),
                    XposedModule.class.getClassLoader(),
                    ClassLoader.getSystemClassLoader(),
                    null
            };
            Class<?> y0Cls = null;
            for (ClassLoader c : candidates) {
                try {
                    y0Cls = c == null ? Class.forName("y0") : Class.forName("y0", false, c);
                    if (y0Cls != null) break;
                } catch (Throwable ignored) {
                }
            }
            if (y0Cls == null) return;
            Field fk = y0Cls.getDeclaredField("k");
            fk.setAccessible(true);
            Object mapObj = fk.get(null);
            if (!(mapObj instanceof java.util.Map)) return;
            int moduleCount = 0;
            for (Object val : ((java.util.Map<?, ?>) mapObj).values()) {
                if (val == null) continue;
                Field fe = val.getClass().getDeclaredField("e");
                fe.setAccessible(true);
                Object setObj = fe.get(val);
                if (!(setObj instanceof Iterable)) continue;
                for (Object inst : (Iterable<?>) setObj) {
                    if (inst == null) continue;
                    moduleCount++;
                    Class<?> cls = inst.getClass();
                    if (MODULE_ENTRY.equals(cls.getName())) {
                        ClassLoader vrCl = cls.getClassLoader();
                        if (vrCl != null) hookModuleEntryLifecycle(mod, cls, vrCl);
                    }
                }
            }
            // quiet: moduleCount logged on discovery
        } catch (Throwable t) {
            V.err("discoverViaFrameworkRegistry error", t);
        }
    }

    private static volatile boolean sLoaderWatcherInstalled = false;

    private static void installLoaderWatcher(final XposedModule mod) {
        synchronized (InjectedHooks.class) {
            if (sLoaderWatcherInstalled) return;
            sLoaderWatcherInstalled = true;
        }
        try {
            for (Method m : ClassLoader.class.getDeclaredMethods()) {
                if (!m.getName().equals("loadClass")) continue;
                if (m.getParameterTypes().length < 1 || m.getParameterTypes().length > 2) continue;
                if (m.getParameterTypes()[0] != String.class) continue;
                m.setAccessible(true);
                try {
                    mod.hook(m)
                            .setId("crola_cl_loadClass_" + m.getParameterTypes().length)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object r = chain.proceed();
                                try {
                                    Object a0 = chain.getArg(0);
                                    if (a0 instanceof String && r instanceof Class) {
                                        String name = (String) a0;
                                        if (NSG_CLASS.equals(name) || MODULE_ENTRY.equals(name)) {
                                            ClassLoader realCl = ((Class<?>) r).getClassLoader();
                                            if (realCl != null) tryAttachVrClassLoader(mod, realCl);
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                                return r;
                            });
                } catch (Throwable t) {
                    V.err("hook ClassLoader.loadClass failed", t);
                }
            }
            V.log("ClassLoader.loadClass watcher installed");
        } catch (Throwable t) {
            V.err("installLoaderWatcher loadClass failed", t);
        }

        try {
            Class<?> bdc = Class.forName("dalvik.system.BaseDexClassLoader", false, null);
            Method fc = bdc.getDeclaredMethod("findClass", String.class);
            fc.setAccessible(true);
            mod.hook(fc)
                    .setId("crola_basedex_findClass")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object r = chain.proceed();
                        try {
                            Object a0 = chain.getArg(0);
                            if (a0 instanceof String && r instanceof Class) {
                                String name = (String) a0;
                                if (NSG_CLASS.equals(name) || MODULE_ENTRY.equals(name)) {
                                    ClassLoader realCl = ((Class<?>) r).getClassLoader();
                                    if (realCl != null) tryAttachVrClassLoader(mod, realCl);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        return r;
                    });
            V.log("BaseDexClassLoader.findClass watcher installed");
        } catch (Throwable t) {
            V.err("hook BaseDexClassLoader.findClass failed", t);
        }
    }

    private static final Set<Class<?>> sHookedEntryClasses =
            Collections.newSetFromMap(new ConcurrentHashMap<Class<?>, Boolean>());

    private static void hookModuleEntryLifecycle(XposedModule mod, Class<?> entryCls, ClassLoader vrCl) {
        if (entryCls == null || vrCl == null) return;
        // 只对 VR 模块独立 ClassLoader 生效（跳过主 App 的 PathClassLoader 以防干扰主进程自身流程）
        if (!(vrCl instanceof dalvik.system.BaseDexClassLoader) || vrCl instanceof dalvik.system.PathClassLoader) {
            String cln = vrCl.getClass().getName();
            if (cln.contains("PathClassLoader") && !cln.contains("Lsp")) return;
        }
        if (sHookedEntryClasses.add(entryCls)) {
            V.log("hooking VR ModuleEntry lifecycle on cl=" + vrCl.getClass().getName());
            String[] cbNames = {"onModuleLoaded", "onPackageLoaded", "onPackageReady", "onSystemServerStarting"};
            for (String cbn : cbNames) {
                for (Method m : entryCls.getDeclaredMethods()) {
                    if (!m.getName().equals(cbn) || m.getParameterTypes().length != 1) continue;
                    try {
                        m.setAccessible(true);
                        mod.hook(m)
                                .setId("crola_vr_entry_" + cbn + "_" + vrCl.hashCode())
                                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    try {
                                        ClassLoader c = entryCls.getClassLoader();
                                        tryAttachVrClassLoader(mod, c);
                                    } catch (Throwable t) {
                                        V.err("entry callback pre-attach error", t);
                                    }
                                    return chain.proceed();
                                });
                    } catch (Throwable t) {
                        V.err("hook ModuleEntry." + cbn + " failed", t);
                    }
                }
            }
            // 对于 onSystemServerStarting 已提前跑完的进程（如 system_server 在重启 lspd 后），直接立刻尝试 attach 一次
            tryAttachVrClassLoader(mod, vrCl);
        } else {
            if (!sHandledVrLoaders.contains(vrCl)) {
                tryAttachVrClassLoader(mod, vrCl);
            }
        }
    }

    private static void tryAttachVrClassLoader(XposedModule mod, ClassLoader cl) {
        if (cl == null) return;
        if (cl == mod.getClass().getClassLoader()) return;
        // 主 App PathClassLoader 跳过（不污染主进程 ll2/h6）
        String clSimple = cl.getClass().getName();
        if (cl instanceof dalvik.system.PathClassLoader && !clSimple.contains("Lsp")) {
            return;
        }
        if (cl.getClass().getName().contains("BootClassLoader")) return;
        if (sHandledVrLoaders.contains(cl) || sAttemptedLoaders.contains(cl)) return;
        sAttemptedLoaders.add(cl);
        // 同步加锁防并发重复进入导致 NSG Hook 注册多次
        synchronized (sHandledVrLoaders) {
            if (sHandledVrLoaders.contains(cl)) return;
            try {
                Class<?> test = Class.forName(NSG_CLASS, false, cl);
                if (test == null) {
                    V.warn("Class.forName(NSG) returned null on cl=" + clSimple);
                    return;
                }
                ClassLoader actualCl = test.getClassLoader();
                V.log("NSG class found on loader=" + (actualCl != null ? actualCl.getClass().getName() : "bootstrap") + " (requested " + clSimple + ")");
                sHandledVrLoaders.add(cl);
                if (actualCl != null) sHandledVrLoaders.add(actualCl);
                installNsgHooks(mod, test.getClassLoader() != null ? test.getClassLoader() : cl);
                installVrClassBridgeHooks(mod, test.getClassLoader() != null ? test.getClassLoader() : cl);
            } catch (ClassNotFoundException cnf) {
                V.warn("NSG ClassNotFoundException on cl=" + clSimple + " msg=" + cnf.getMessage());
            } catch (Throwable t) {
                V.err("tryAttachVrClassLoader error cl=" + clSimple, t);
            }
        }
    }

    private static Class<?> cNoInit(ClassLoader cl, String name) throws Exception {
        return Class.forName(name, false, cl);
    }

    private static Object makeNeOk(ClassLoader cl) throws Exception {
        Class<?> meCls = cNoInit(cl, "me");
        Object meOk = meCls.getField("b").get(null); // OK_ONLINE
        Class<?> neCls = cNoInit(cl, "ne");
        Constructor<?> ctor = neCls.getDeclaredConstructor(meCls, long.class, long.class, long.class, boolean.class);
        ctor.setAccessible(true);
        return ctor.newInstance(meOk, 0L, 0L, 0L, true);
    }

    private static Object makeK81Ok(ClassLoader cl, long version) throws Exception {
        Class<?> neCls = cNoInit(cl, "ne");
        Object neOk = makeNeOk(cl);
        Class<?> k81Cls = cNoInit(cl, "k81");
        Constructor<?> ctor = k81Cls.getDeclaredConstructor(neCls, long.class);
        ctor.setAccessible(true);
        long v = version > 0L ? version : System.currentTimeMillis();
        return ctor.newInstance(neOk, v);
    }

    private static void hookExec(XposedModule mod, Executable ex, String id, XposedInterface.Hooker hooker) {
        if (ex == null) {
            V.warn("NSG skip null executable for " + id);
            return;
        }
        try {
            mod.hook(ex)
                    .setId(id)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(hooker);
            V.log("NSG hooked " + id + " -> " + ex);
        } catch (Throwable t) {
            V.err("NSG failed hook " + id, t);
        }
    }

    private static Method findNamedCount(Class<?> cls, String name, int count) {
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().length == count) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static long extractLong(Object o) {
        return o instanceof Long ? ((Long) o) : 0L;
    }

    private static void installNsgHooks(final XposedModule mod, final ClassLoader vrCl) {
        try {
            final Class<?> nsgCls = Class.forName(NSG_CLASS, false, vrCl);
            final GateCache cache = cacheFor(vrCl);

            // 保证 NSG.a == true（native 库加载标志；VR 自身加载 libvrf_native 成功时会置 true）
            try {
                Field fa = nsgCls.getDeclaredField("a");
                fa.setAccessible(true);
                fa.setBoolean(null, true);
            } catch (Throwable ignored) {
            }

            // commit(int domain, byte[] keyOrPayload, Object snapshot, int mode, long version, String deviceId, String keyId, byte[] lease, byte[] sig) : native private
            hookExec(mod, findNamedCount(nsgCls, "commit", 9), "NSG.commit(9)", chain -> {
                int domain = ((Integer) chain.getArg(0));
                Object snapObj = chain.getArg(2);
                long ver = extractLong(chain.getArg(4));
                String dev = (String) chain.getArg(5);
                String kid = (String) chain.getArg(6);
                if (ver <= 0L) ver = System.currentTimeMillis();
                if (dev != null && !dev.isEmpty()) cache.deviceId = dev;
                if (kid != null && !kid.isEmpty()) cache.keyId = kid;

                if (domain == 1) {
                    cache.modSnapshot = snapObj;
                    cache.ver1 = ver;
                    // 与 ro1/f72 相同，ll2.A 令所有 revision 都等于 snapshot_config_version（即 ms.b == ver）
                    cache.ver2 = ver;
                    cache.ver3 = ver;
                } else if (domain == 2) {
                    cache.targetSimSnapshot = snapObj;
                    cache.ver2 = ver;
                } else if (domain == 3) {
                    cache.regionalSnapshot = snapObj;
                    cache.ver3 = ver;
                }
                try {
                    // 同步全局开关 sv1.a(true)
                    Class<?> sv1 = cNoInit(vrCl, "sv1");
                    Method a = sv1.getDeclaredMethod("a", boolean.class);
                    a.setAccessible(true);
                    a.invoke(null, Boolean.TRUE);
                } catch (Throwable ignored) {
                }
                V.log("NSG.commit intercepted OK: domain=" + domain + " ver=" + Long.toHexString(ver)
                        + " snap=" + (snapObj != null ? snapObj.getClass().getSimpleName() : "null")
                        + " procCl=" + Integer.toHexString(System.identityHashCode(vrCl)));
                return makeK81Ok(vrCl, ver);
            });

            // Java wrapper f([B, ModuleSnapshot, J, String, String, [B, [B) -> k81
            hookExec(mod, findNamedCount(nsgCls, "f", 7), "NSG.f(module)", chain -> {
                Object snap = chain.getArg(1);
                long ver = extractLong(chain.getArg(2));
                if (ver <= 0L) ver = System.currentTimeMillis();
                cache.modSnapshot = snap;
                cache.ver1 = ver;
                cache.ver2 = ver;
                cache.ver3 = ver;
                V.log("NSG.f intercepted OK: ver=" + Long.toHexString(ver) + " snap=" + (snap != null));
                return makeK81Ok(vrCl, ver);
            });

            // Java wrapper h(String, TargetSimSnapshot, J, String, String, [B, [B) -> k81
            hookExec(mod, findNamedCount(nsgCls, "h", 7), "NSG.h(sim)", chain -> {
                Object snap = chain.getArg(1);
                long ver = extractLong(chain.getArg(2));
                if (ver <= 0L) ver = System.currentTimeMillis();
                cache.targetSimSnapshot = snap;
                cache.ver2 = ver;
                return makeK81Ok(vrCl, ver);
            });

            // native g([B, RegionalSnapshot, J, String, String, [B, [B) -> k81
            hookExec(mod, findNamedCount(nsgCls, "g", 7), "NSG.g(regional)", chain -> {
                Object snap = chain.getArg(1);
                long ver = extractLong(chain.getArg(2));
                if (ver <= 0L) ver = System.currentTimeMillis();
                cache.regionalSnapshot = snap;
                cache.ver3 = ver;
                V.log("NSG.g intercepted OK: ver=" + Long.toHexString(ver) + " snap=" + (snap != null));
                return makeK81Ok(vrCl, ver);
            });

            // e([B, an0, String, String, [B, [B) -> k81 (hidden apps)
            hookExec(mod, findNamedCount(nsgCls, "e", 6), "NSG.e(hiddenApps)", chain -> {
                Object an0 = chain.getArg(1);
                cache.an0HiddenApps = an0;
                long rev = System.currentTimeMillis();
                try {
                    Object b = Ref.get(an0, "b");
                    if (b instanceof Long && ((Long) b) > 0) rev = (Long) b;
                } catch (Throwable ignored) {
                }
                cache.hiddenRev = rev;
                V.log("NSG.e(hiddenApps) intercepted OK rev=" + rev);
                return makeK81Ok(vrCl, rev);
            });

            // native current*Snapshot() (VMP native Java method declarations)
            hookExec(mod, Ref.findMethod(nsgCls, "currentModuleSnapshot"), "NSG.currentModuleSnapshot", chain -> {
                if (cache.modSnapshot != null) return cache.modSnapshot;
                return chain.proceed();
            });
            hookExec(mod, Ref.findMethod(nsgCls, "currentTargetSimSnapshot"), "NSG.currentTargetSimSnapshot", chain -> {
                if (cache.targetSimSnapshot != null) return cache.targetSimSnapshot;
                return chain.proceed();
            });
            hookExec(mod, Ref.findMethod(nsgCls, "currentRegionalSnapshot"), "NSG.currentRegionalSnapshot", chain -> {
                if (cache.regionalSnapshot != null) return cache.regionalSnapshot;
                return chain.proceed();
            });

            // native nativeCurrentSnapshot(I)Ljava/lang/Object;
            Method ncs = Ref.findMethod(nsgCls, "nativeCurrentSnapshot", int.class);
            hookExec(mod, ncs, "NSG.nativeCurrentSnapshot", chain -> {
                int slot = (Integer) chain.getArg(0);
                Object v = null;
                if (slot == 1) v = cache.modSnapshot;
                else if (slot == 2) v = cache.targetSimSnapshot;
                else if (slot == 3) v = cache.regionalSnapshot;
                else if (slot == 4) v = cache.mediaSnapshot;
                if (v != null) return v;
                return chain.proceed();
            });

            // Java c(I)J + native nativeCurrentVersion(I)J
            hookExec(mod, findNamedCount(nsgCls, "c", 1), "NSG.c(slot)", chain -> {
                int slot = (Integer) chain.getArg(0);
                long v;
                if (slot == 1) v = cache.ver1;
                else if (slot == 2) v = cache.ver2;
                else if (slot == 3) v = cache.ver3;
                else if (slot == 4) v = cache.ver4;
                else v = -1L;
                if (v > 0L) return v;
                return chain.proceed();
            });
            hookExec(mod, Ref.findMethod(nsgCls, "nativeCurrentVersion", int.class), "NSG.nativeCurrentVersion", chain -> {
                int slot = (Integer) chain.getArg(0);
                long v;
                if (slot == 1) v = cache.ver1;
                else if (slot == 2) v = cache.ver2;
                else if (slot == 3) v = cache.ver3;
                else if (slot == 4) v = cache.ver4;
                else v = -1L;
                if (v > 0L) return v;
                return chain.proceed();
            });

            // 底层 nativeVerifyAndCommitSnapshot(int domain, byte[] key, Object snap, int mode, long ver, byte[] lease, byte[] sig, String dev, String kid, String s10, boolean z) -> long[6]
            // 媒体快照 (domain=4) 与部分 VMP 调用直接走此方法而不走 Java commit 包装。
            hookExec(mod, Ref.findMethod(nsgCls, "nativeVerifyAndCommitSnapshot"), "NSG.nativeVerifyAndCommitSnapshot", chain -> {
                int domain = (Integer) chain.getArg(0);
                Object snap = chain.getArg(2);
                long ver = extractLong(chain.getArg(4));
                if (ver <= 0L) ver = System.currentTimeMillis();
                String dev = (String) chain.getArg(7);
                String kid = (String) chain.getArg(8);
                if (dev != null && !dev.isEmpty()) cache.deviceId = dev;
                if (kid != null && !kid.isEmpty()) cache.keyId = kid;

                if (domain == 1) {
                    cache.modSnapshot = snap;
                    cache.ver1 = ver; cache.ver2 = ver; cache.ver3 = ver;
                } else if (domain == 2) {
                    cache.targetSimSnapshot = snap;
                    cache.ver2 = ver;
                } else if (domain == 3) {
                    cache.regionalSnapshot = snap;
                    cache.ver3 = ver;
                } else if (domain == 4) {
                    cache.mediaSnapshot = snap;
                    cache.ver4 = ver;
                }
                try {
                    Class<?> sv1 = cNoInit(vrCl, "sv1");
                    Method a = sv1.getDeclaredMethod("a", boolean.class);
                    a.setAccessible(true);
                    a.invoke(null, Boolean.TRUE);
                } catch (Throwable ignored) {
                }
                // k81.P(long[6]): arr[0]=me.a (OK_ONLINE -> me.b.a == 0), arr[5]=version (非0)
                return new long[]{0L, 0L, 0L, 1L, ver, ver};
            });

            hookExec(mod, Ref.findMethod(nsgCls, "nativeVerifyAndCommitHiddenApps"), "NSG.nativeVerifyAndCommitHiddenApps", chain -> {
                long rev = System.currentTimeMillis();
                if (cache.modSnapshot != null) {
                    try {
                        Object r = Ref.get(cache.modSnapshot, "h");
                        // hidden apps revision 跟随主快照版本以避免版本陈旧
                        long mv = extractLong(Ref.get(cache.modSnapshot, "b"));
                        if (mv > 0L) rev = mv;
                    } catch (Throwable ignored) {
                    }
                }
                cache.hiddenRev = rev;
                return new long[]{0L, 0L, 0L, 1L, rev, rev};
            });

            // hidden apps version methods
            Method b0 = findNamedCount(nsgCls, "b", 0);
            if (b0 != null) {
                hookExec(mod, b0, "NSG.b(hiddenRev)", chain ->
                        cache.hiddenRev > 0L ? cache.hiddenRev : chain.proceed());
            }
            Method nchr = Ref.findMethod(nsgCls, "nativeCurrentHiddenAppsRevision");
            hookExec(mod, nchr, "NSG.nativeCurrentHiddenAppsRevision", chain ->
                    cache.hiddenRev > 0L ? cache.hiddenRev : chain.proceed());

            // Java d(JI[Ljava/lang/String;)[Z + native nativeHiddenPackageMask
            Method maskM = Ref.findMethod(nsgCls, "nativeHiddenPackageMask", long.class, int.class, String[].class);
            hookExec(mod, maskM, "NSG.nativeHiddenPackageMask", chain -> {
                String[] pkgs = (String[]) chain.getArg(2);
                return new boolean[pkgs != null ? pkgs.length : 0];
            });
            hookExec(mod, findNamedCount(nsgCls, "d", 3), "NSG.d(hiddenMask)", chain -> {
                String[] pkgs = (String[]) chain.getArg(2);
                return new boolean[pkgs != null ? pkgs.length : 0];
            });

            // Clear/fence guards: 不清空我们的缓存
            hookExec(mod, Ref.findMethod(nsgCls, "nativeClearSnapshot", int.class, long.class), "NSG.nativeClearSnapshot", chain -> Boolean.TRUE);
            hookExec(mod, findNamedCount(nsgCls, "a", 2), "NSG.a(clear)", chain -> Boolean.TRUE);
            hookExec(mod, Ref.findMethod(nsgCls, "nativeHasSnapshotFence", int.class), "NSG.nativeHasSnapshotFence", chain -> Boolean.TRUE);

            V.log("NativeSnapshotGate hooks complete on cl=" + vrCl);
        } catch (Throwable t) {
            V.err("installNsgHooks failed", t);
        }
    }

    private static void installVrClassBridgeHooks(final XposedModule mod, final ClassLoader vrCl) {
        // 1. pn0.c(String reason) 内存清场函数直接拦截（noop），阻止伪造租约被任何残留检查清掉
        try {
            Class<?> pn0Cls = cNoInit(vrCl, "pn0");
            Method pc = findNamedCount(pn0Cls, "c", 1);
            hookExec(mod, pc, "pn0.c(clear)", chain -> {
                V.log("suppressed pn0.c clear reason=" + chain.getArg(0));
                try {
                    Class<?> sv1 = cNoInit(vrCl, "sv1");
                    Method a = sv1.getDeclaredMethod("a", boolean.class);
                    a.setAccessible(true);
                    a.invoke(null, Boolean.TRUE);
                } catch (Throwable ignored) {
                }
                return null;
            });
        } catch (Throwable t) {
            V.err("hook pn0.c failed", t);
        }

        // 2. m41.c(long j1, long j2) VMP 校验：原逻辑要求 j1==j2==NSG.c(2) 返回 true（我们已保证 NSG.c(2) 一致），
        //    额外 Hook m41.c 兜底（仅做纯比较，无副作用）
        try {
            Class<?> m41Cls = cNoInit(vrCl, "m41");
            Method mc = findNamedCount(m41Cls, "c", 2);
            hookExec(mod, mc, "m41.c(mediaVer)", chain -> {
                long j1 = extractLong(chain.getArg(0));
                long j2 = extractLong(chain.getArg(1));
                GateCache c = cacheFor(vrCl);
                return j1 > 0L && j1 == j2 && (c.ver2 <= 0L || c.ver2 == j2);
            });
        } catch (Throwable t) {
            V.err("hook m41.c failed", t);
        }

        // 3. 摇杆门禁 rs0.b(ms, ns0)：放行身份/时效门禁，让原版 rs0.a 正常把摇杆坐标写进内存
        try {
            Class<?> rs0Cls = cNoInit(vrCl, "rs0");
            Method rb = findNamedCount(rs0Cls, "b", 2);
            if (rb != null) {
                hookExec(mod, rb, "rs0.b(joystickGate)", chain -> Boolean.TRUE);
            }
        } catch (Throwable t) {
            V.err("hook rs0.b failed", t);
        }

        // 3.5 抑制 f72/ro1 因早期预加载尝试留下的 ERR_ 失败清理回调
        try {
            Class<?> f72Cls = cNoInit(vrCl, "f72");
            Method f72c = findNamedCount(f72Cls, "c", 1);
            if (f72c != null) {
                hookExec(mod, f72c, "f72.c(deniedGuard)", chain -> {
                    String reason = (String) chain.getArg(0);
                    if (reason != null && reason.startsWith("ERR_") && cacheFor(vrCl).targetSimSnapshot != null) {
                        V.log("ignored f72 denied ERR_ reason=" + reason);
                        return null;
                    }
                    return chain.proceed();
                });
            }
        } catch (Throwable ignored) {
        }

        // 4. s24.c(String token) capability token 校验：主进程和注入进程各自独立，跨进程比对可能不一致。
        //    on0 / ro1 / f72 用它决定是否在 s24.d 就绪后重载快照/调 w83.E 通知 provider。
        //    策略：若 token 非空且长度 >= 32 则接受并设置 s24.d（与原逻辑一致），避免因主/客进程随机 token 不同导致刷新不触发。
        try {
            Class<?> s24Cls = cNoInit(vrCl, "s24");
            Method sc = findNamedCount(s24Cls, "c", 1);
            if (sc != null) {
                hookExec(mod, sc, "s24.c(token)", chain -> {
                    String token = (String) chain.getArg(0);
                    if (token == null || token.length() < 32) return Boolean.FALSE;
                    Ref.set(s24Cls, "d", token);
                    return Boolean.TRUE;
                });
            }
        } catch (Throwable t) {
            V.err("hook s24.c failed", t);
        }

        // 5. 观测日志：定位策略查询入口（确认模拟定位真正在工作）
        try {
            final Class<?> eh1Cls = cNoInit(vrCl, "eh1");
            Method bPolicy = findNamedCount(eh1Cls, "b", 2);
            if (bPolicy != null) {
                hookExec(mod, bPolicy, "eh1.b(policyLookup)", chain -> {
                    Object r = chain.proceed();
                    GateCache c = cacheFor(vrCl);
                    if (c.modSnapshot != null) {
                        // 节流：每 5 秒打一次采样日志
                        long now = System.currentTimeMillis();
                        if (now - sLastPolicyLog > 5000L) {
                            sLastPolicyLog = now;
                            V.log("eh1.b(uid=" + chain.getArg(0) + ", pkg=" + chain.getArg(1) + ") -> "
                                    + (r != null ? "POLICY_ACTIVE" : "null(no policy for pkg)") + " msLoaded=true");
                        }
                    }
                    return r;
                });
            }
        } catch (Throwable t) {
            V.err("hook eh1.b observer failed", t);
        }

        // 6. 保险：en0.c(ms) 若因任何原因返回 false，记录并兜底返回 true 配合手动同步 en0.a/eh1.a/rs0.a
        try {
            final Class<?> en0Cls = cNoInit(vrCl, "en0");
            Method ec = findNamedCount(en0Cls, "c", 1);
            hookExec(mod, ec, "en0.c(applySnapshot)", chain -> {
                Object ms = chain.getArg(0);
                Object r;
                try {
                    r = chain.proceed();
                } catch (Throwable t) {
                    V.err("en0.c threw", t);
                    r = Boolean.FALSE;
                }
                V.log("en0.c(ms=" + (ms != null) + ") native returned " + r);
                if (Boolean.TRUE.equals(r)) return r;
                // 手动兜底填充 en0.a / en0.b / sv1.a
                try {
                    Object self = chain.getThisObject();
                    GateCache c = cacheFor(vrCl);
                    if (ms != null) {
                        long ver = extractLong(Ref.get(ms, "b"));
                        ((AtomicReference) Ref.get(self, "a")).set(ms);
                        ((AtomicLong) Ref.get(self, "b")).set(ver);
                    }
                    Class<?> sv1 = cNoInit(vrCl, "sv1");
                    Method a = sv1.getDeclaredMethod("a", boolean.class);
                    a.setAccessible(true);
                    a.invoke(null, Boolean.TRUE);
                    V.log("en0.c fallback applied snapshot into en0.a/b manually");
                    return Boolean.TRUE;
                } catch (Throwable t) {
                    V.err("en0.c fallback failed", t);
                    return r;
                }
            });
        } catch (Throwable t) {
            V.err("hook en0.c failed", t);
        }
    }

    private static volatile long sLastPolicyLog = 0L;
}