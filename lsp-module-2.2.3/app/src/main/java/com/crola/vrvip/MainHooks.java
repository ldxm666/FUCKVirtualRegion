package com.crola.vrvip;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

public final class MainHooks {
    private static final String APP_CLASS = "io.github.zhou6514ctrl.virtualregion.VirtualRegionApplication";
    private static final AtomicBoolean sInstalled = new AtomicBoolean(false);

    private static volatile Object sFakeLease; // zz1
    private static volatile String sDeviceId = "";
    private static volatile long sLastKeepPublish = 0L;

    private MainHooks() {
    }

    private static Method mByCount(Class<?> c, String name, int count) {
        return Ref.findMethodByCount(c, name, count);
    }

    private static java.lang.reflect.Method findMethodExact(Class<?> c, String name, Class<?>... sig) {
        try {
            java.lang.reflect.Method m = c.getDeclaredMethod(name, sig);
            m.setAccessible(true);
            return m;
        } catch (Throwable t) {
            V.err("findMethodExact failed " + name, t);
            return null;
        }
    }

    private static void hookExec(XposedModule mod, java.lang.reflect.Executable ex, String id, XposedInterface.Hooker hooker) {
        if (ex == null) {
            V.warn("skip null executable for " + id);
            return;
        }
        try {
            mod.hook(ex)
                    .setId(id)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(hooker);
            V.log("hooked " + id + " -> " + ex);
        } catch (Throwable t) {
            V.err("failed to hook " + id, t);
        }
    }

    public static void install(XposedModule mod, ClassLoader cl) {
        if (!sInstalled.compareAndSet(false, true)) {
            V.log("MainHooks already installed, skipping");
            return;
        }
        try {
            V.log("MainHooks.install begin cl=" + cl);
            installWfHooks(mod, cl);
            installLl2Hooks(mod, cl);
            installDialogAndUpdateHooks(mod, cl);
            installVeAndAuthCoreHooks(mod, cl);
            installAppLifecycleHooks(mod, cl);
            V.log("MainHooks.install finished");
        } catch (Throwable t) {
            V.err("MainHooks.install fatal", t);
        }
    }

    private static Class<?> cNoInit(ClassLoader cl, String name) throws Exception {
        return Class.forName(name, false, cl);
    }

    private static Object xfAuthorized(ClassLoader cl) throws Exception {
        Class<?> xfCls = cNoInit(cl, "xf");
        Field f = xfCls.getField("c"); // AUTHORIZED_ONLINE
        return f.get(null);
    }

    private static Object makeNeOk(ClassLoader cl) throws Exception {
        Class<?> meCls = cNoInit(cl, "me");
        Object meOk = meCls.getField("b").get(null); // OK_ONLINE
        Class<?> neCls = cNoInit(cl, "ne");
        Constructor<?> ctor = neCls.getDeclaredConstructor(meCls, long.class, long.class, long.class, boolean.class);
        ctor.setAccessible(true);
        return ctor.newInstance(meOk, 0L, 0L, 0L, true);
    }

    private static synchronized Object fakeLease(ClassLoader cl, String deviceId) throws Exception {
        if (sFakeLease != null) return sFakeLease;
        String dev = deviceId;
        if (dev == null || dev.isEmpty()) {
            dev = "vrf1_crola_unlocked_device";
        }
        sDeviceId = dev;
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(dev.getBytes("UTF-8"));
        String devHashB64 = android.util.Base64.encodeToString(hash, android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);

        long now = System.currentTimeMillis() / 1000L;
        Class<?> seCls = cNoInit(cl, "se");
        Constructor<?> seCtor = seCls.getDeclaredConstructor(
                int.class, String.class, String.class, String.class,
                long.class, long.class, long.class, long.class, Long.class);
        seCtor.setAccessible(true);
        Object se = seCtor.newInstance(
                2,                      // leaseVersion = 2
                "crola-permanent-v223", // leaseId
                "auth-ed25519-2026-01", // keyId
                devHashB64,              // deviceIdHash Base64URL(no padding) of 32 bytes
                88888888L,              // licenseId > 0
                now - 3600L,            // issuedAt
                now + 31536000L,        // refreshAfter
                Long.MAX_VALUE,         // expiresAt = Long.MAX_VALUE (no expiry scheduling)
                null                    // licenseValidUntil = null -> UI 永久有效
        );

        Class<?> teCls = cNoInit(cl, "te");
        Method teB = teCls.getDeclaredMethod("b", seCls);
        teB.setAccessible(true);
        byte[] canonical;
        try {
            canonical = (byte[]) teB.invoke(null, se);
        } catch (java.lang.reflect.InvocationTargetException ite) {
            Throwable c = ite.getCause();
            throw new IllegalStateException("te.b failed: " + (c != null ? c.toString() : String.valueOf(ite)), c != null ? c : ite);
        }

        byte[] sig = new byte[64];
        new java.security.SecureRandom().nextBytes(sig);
        Class<?> zz1Cls = cNoInit(cl, "zz1");
        Constructor<?> zz1Ctor = zz1Cls.getDeclaredConstructor(seCls, byte[].class, byte[].class);
        zz1Ctor.setAccessible(true);
        sFakeLease = zz1Ctor.newInstance(se, canonical, sig);
        V.log("fake lease built: canonicalLen=" + canonical.length + " deviceHashB64=" + devHashB64);
        return sFakeLease;
    }

    private static Object getWfFromApp(Object app) throws Exception {
        if (app == null) return null;
        Object yu0 = Ref.get(app, "m");
        return yu0 != null ? Ref.get(yu0, "a") : null;
    }

    private static void ensureWfAuthorized(Object wf, ClassLoader cl) {
        try {
            if (wf == null) return;
            Object fl = fakeLease(cl, sDeviceId);
            String dev = (String) Ref.get(wf, "a");
            if (dev != null && !dev.equals(sDeviceId)) {
                sDeviceId = dev;
                sFakeLease = null;
                fl = fakeLease(cl, dev);
            }
            Ref.set(wf, "v", fl);
            Ref.set(wf, "A", Boolean.TRUE);
            Ref.set(wf, "B", Boolean.TRUE);
            Object cur = Ref.get(wf, "w");
            Object target = xfAuthorized(cl);
            if (cur != target) {
                Method z = mByCount(wf.getClass(), "Z", 4);
                if (z != null) {
                    z.setAccessible(true);
                    z.invoke(wf, target, "AUTHORIZED", "AUTHORIZED", Boolean.FALSE);
                } else {
                    Ref.set(wf, "w", target);
                }
            }
        } catch (Throwable t) {
            V.err("ensureWfAuthorized error", t);
        }
    }

    private static void installWfHooks(final XposedModule mod, final ClassLoader cl) throws Exception {
        final Class<?> wfCls = cNoInit(cl, "wf");

        // N() -> true
        hookExec(mod, mByCount(wfCls, "N", 0), "wf.N", chain -> Boolean.TRUE);

        // c0(zz1, boolean) -> ne OK_ONLINE
        hookExec(mod, mByCount(wfCls, "c0", 2), "wf.c0", chain -> makeNeOk(cl));

        // X() -> false (never force activation dialog)
        hookExec(mod, mByCount(wfCls, "X", 0), "wf.X", chain -> Boolean.FALSE);

        // b0(Consumer) -> consumer.accept(TRUE) directly
        hookExec(mod, mByCount(wfCls, "b0", 1), "wf.b0", chain -> {
            Object arg = chain.getArg(0);
            if (arg instanceof Consumer) {
                try {
                    ((Consumer<Object>) arg).accept(Boolean.TRUE);
                } catch (Throwable t) {
                    V.err("wf.b0 consumer callback error", t);
                }
            }
            return null;
        });

        // Z(xf, String, String, boolean) -> force AUTHORIZED_ONLINE
        hookExec(mod, mByCount(wfCls, "Z", 4), "wf.Z", chain -> {
            Object target = xfAuthorized(cl);
            return chain.proceed(new Object[]{target, "AUTHORIZED", "AUTHORIZED", Boolean.TRUE});
        });

        // I() -> zz1 fake lease
        hookExec(mod, mByCount(wfCls, "I", 0), "wf.I", chain -> {
            Object self = chain.getThisObject();
            String dev = (String) Ref.get(self, "a");
            if (dev != null && !dev.isEmpty()) sDeviceId = dev;
            return fakeLease(cl, sDeviceId);
        });

        // L() -> AuthInfo(AUTHORIZED_ONLINE, 0, nowSec, "AUTHORIZED") -> UI shows 已授权 / 永久有效
        hookExec(mod, mByCount(wfCls, "L", 0), "wf.L", chain -> {
            Class<?> authInfoCls = cNoInit(cl, "io.github.zhou6514ctrl.virtualregion.auth.AuthInfo");
            Constructor<?> ctor = authInfoCls.getConstructor(cNoInit(cl, "xf"), long.class, long.class, String.class);
            long now = System.currentTimeMillis() / 1000L;
            return ctor.newInstance(xfAuthorized(cl), 0L, now, "AUTHORIZED");
        });

        // wf.<init> AFTER: keep initial fields consistent from the very first construction
        Constructor<?> wfCtor = wfCls.getDeclaredConstructor(cNoInit(cl, APP_CLASS));
        wfCtor.setAccessible(true);
        hookExec(mod, wfCtor, "wf.<init>", chain -> {
            Object r = chain.proceed();
            Object self = chain.getThisObject();
            try {
                String dev = (String) Ref.get(self, "a");
                if (dev != null && !dev.isEmpty()) {
                    if (!dev.equals(sDeviceId)) sFakeLease = null;
                    sDeviceId = dev;
                }
                Ref.set(self, "v", fakeLease(cl, sDeviceId));
                Ref.set(self, "w", xfAuthorized(cl));
                Ref.set(self, "A", Boolean.TRUE);
                Ref.set(self, "B", Boolean.TRUE);
            } catch (Throwable t) {
                V.err("wf.<init> post-init error", t);
            }
            return r;
        });
        V.log("wf hooks installed");
    }

    private static void installLl2Hooks(final XposedModule mod, final ClassLoader cl) throws Exception {
        final Class<?> ll2Cls = cNoInit(cl, "ll2");

        hookExec(mod, mByCount(ll2Cls, "n", 0), "ll2.n", chain -> Boolean.TRUE);
        hookExec(mod, mByCount(ll2Cls, "p", 1), "ll2.p", chain -> Boolean.TRUE);

        // w(String deviceId, zz1 lease) native -> build yk2 into ll2.k and trigger ll2.E()
        hookExec(mod, mByCount(ll2Cls, "w", 2), "ll2.w", chain -> {
            Object self = chain.getThisObject();
            String dev = (String) chain.getArg(0);
            Object lease = chain.getArg(1);
            if (lease == null) lease = fakeLease(cl, dev != null ? dev : sDeviceId);
            if (dev == null || dev.isEmpty()) dev = sDeviceId;
            setLl2LeaseAndSchedule(cl, self, dev, lease);
            return null;
        });

        // C(yk2) native -> set ll2.k AtomicReference and clear ll2.l clear-marker
        hookExec(mod, mByCount(ll2Cls, "C", 1), "ll2.C", chain -> {
            Object self = chain.getThisObject();
            Object yk2 = chain.getArg(0);
            AtomicReference k = (AtomicReference) Ref.get(self, "k");
            if (k != null && yk2 != null) k.set(yk2);
            AtomicReference l = (AtomicReference) Ref.get(self, "l");
            if (l != null) l.set(null);
            return null;
        });

        // x(ml2, al2) -> 执行 CLEAR_RUNTIME 清空远程快照与租约的终极落点：直接拦截阻止清场！
        hookExec(mod, findMethodExact(ll2Cls, "x", cNoInit(cl, "ml2"), cNoInit(cl, "al2")), "ll2.x(clearRuntime)", chain -> {
            V.warn("blocked ll2.x CLEAR_RUNTIME execution");
            return null;
        });

        // A(ml2, ModuleSnapshot, yk2) AFTER -> log real publication outcome
        hookExec(mod, mByCount(ll2Cls, "A", 3), "ll2.A", chain -> {
            Object r = chain.proceed();
            try {
                Object ms = chain.getArg(1);
                Object ver = ms != null ? Ref.get(ms, "b") : null;
                V.log("ll2.A remote publish result=" + r + " configVersion=" + ver);
            } catch (Throwable ignored) {
            }
            return r;
        });
        try {
            Class<?> ph1Cls = cNoInit(cl, "ph1");
            hookExec(mod, mByCount(ph1Cls, "k", 1), "ph1.k(diag)", chain -> {
                Object th = chain.getArg(0);
                if (th instanceof Throwable) {
                    V.err("ph1.k caught publish failure", (Throwable) th);
                }
                return chain.proceed();
            });
            hookExec(mod, mByCount(ph1Cls, "l", 1), "ph1.l(versionReport)", chain -> {
                Object self = chain.getThisObject();
                long ver = (Long) chain.getArg(0);
                try {
                    Object spObj = Ref.get(self, "d");
                    if (spObj instanceof SharedPreferences) {
                        ((SharedPreferences) spObj).edit().putLong("published_version", ver).apply();
                    }
                } catch (Throwable ignored) {
                }
                // 不 proceed：阻断 ph1.l 通过 yl 回调触发 app.i(true,...) 造成的无限重编译正反馈环
                return null;
            });
        } catch (Throwable t) {
            V.err("hook ph1.l failed", t);
        }

        V.log("ll2 hooks installed");
    }

    private static void setLl2LeaseAndSchedule(ClassLoader cl, Object ll2, String dev, Object lease) {
        try {
            if (ll2 == null) return;
            Class<?> yk2Cls = cNoInit(cl, "yk2");
            Constructor<?> ctor = yk2Cls.getDeclaredConstructor(String.class, cNoInit(cl, "zz1"));
            ctor.setAccessible(true);
            Object yk2 = ctor.newInstance(dev != null ? dev : sDeviceId, lease);
            synchronized (ll2.getClass().getDeclaredField("r").getType().cast(Ref.get(ll2, "r"))) {
                AtomicReference k = (AtomicReference) Ref.get(ll2, "k");
                if (k != null) k.set(yk2);
                AtomicReference l = (AtomicReference) Ref.get(ll2, "l");
                if (l != null) l.set(null);
            }
            Method e = mByCount(ll2.getClass(), "E", 0);
            if (e != null) {
                e.setAccessible(true);
                e.invoke(ll2);
            }
        } catch (Throwable t) {
            V.err("setLl2LeaseAndSchedule error", t);
        }
    }

    private static void installDialogAndUpdateHooks(final XposedModule mod, final ClassLoader cl) throws Exception {
        // re.a() builds & shows forced activation AlertDialog -> block completely
        Class<?> reCls = cNoInit(cl, "re");
        hookExec(mod, mByCount(reCls, "a", 0), "re.a", chain -> null);
        V.log("re dialog hooks installed");

        // Block online update checks cleanly (avoids 10s SSL timeouts & update popups through FlClash)
        try {
            Class<?> ts2Cls = cNoInit(cl, "ts2");
            Class<?> v61Cls = cNoInit(cl, "v61");
            Constructor<?> v61Ctor = v61Cls.getConstructor(
                    int.class, String.class, String.class, String.class,
                    String.class, String.class, String.class);
            hookExec(mod, mByCount(ts2Cls, "q", 0), "ts2.q", chain ->
                    v61Ctor.newInstance(223, "2.2.3", "", "", "", "", ""));
        } catch (Throwable t) {
            V.err("hook ts2.q failed", t);
        }
    }

    private static void installVeAndAuthCoreHooks(final XposedModule mod, final ClassLoader cl) throws Exception {
        try {
            Class<?> veCls = cNoInit(cl, "ve");
            Class<?> ueCls = cNoInit(cl, "ue");
            Constructor<?> ueCtor = ueCls.getDeclaredConstructor(cNoInit(cl, "zz1"), cNoInit(cl, "ne"), boolean.class);
            ueCtor.setAccessible(true);
            // ve.b(String) -> ue(local persisted lease check) always returns valid lease bundle
            hookExec(mod, mByCount(veCls, "b", 1), "ve.b", chain ->
                    ueCtor.newInstance(fakeLease(cl, sDeviceId), makeNeOk(cl), Boolean.TRUE));
        } catch (Throwable t) {
            V.err("hook ve.b failed", t);
        }

        try {
            Class<?> nacCls = cNoInit(cl, "io.github.zhou6514ctrl.virtualregion.auth.NativeAuthCore");
            hookExec(mod, mByCount(nacCls, "verifyRaw", 6), "nac.verifyRaw", chain -> makeNeOk(cl));
            // nativeVerify([B[BLjava/lang/String;Ljava/lang/String;Ljava/lang/String;ZZ)[J -> raw long[5] OK_ONLINE
            Method nv = Ref.findMethod(nacCls, "nativeVerify",
                    byte[].class, byte[].class, String.class, String.class, String.class, boolean.class, boolean.class);
            hookExec(mod, nv, "nac.nativeVerify", chain -> new long[]{0L, 0L, 0L, 0L, 1L});
        } catch (Throwable t) {
            V.err("hook NativeAuthCore failed", t);
        }
    }

    private static void installAppLifecycleHooks(final XposedModule mod, final ClassLoader cl) throws Exception {
        Class<?> appCls = cNoInit(cl, APP_CLASS);
        Method onCreate = appCls.getDeclaredMethod("onCreate");
        onCreate.setAccessible(true);

        hookExec(mod, onCreate, "App.onCreate", chain -> {
            Object app = chain.getThisObject();
            // Ensure UI flags & publication_suppressed=false before original onCreate runs wf.R() etc.
            try {
                Context ctx = (Context) app;
                ctx.getSharedPreferences("authorization_ui_v1", 0).edit()
                        .putBoolean("authorization_completed_once", true).commit();
            } catch (Throwable t) {
                V.err("set authorization_completed_once failed", t);
            }

            Object r = chain.proceed();

            try {
                Object wf = getWfFromApp(app);
                String dev = wf != null ? (String) Ref.get(wf, "a") : null;
                if (dev != null && !dev.isEmpty()) {
                    if (!dev.equals(sDeviceId)) sFakeLease = null;
                    sDeviceId = dev;
                }
                ensureWfAuthorized(wf, cl);

                Object ll2 = Ref.get(app, "h");
                setLl2LeaseAndSchedule(cl, ll2, sDeviceId, fakeLease(cl, sDeviceId));

                Context ctx = (Context) app;
                // clear publication_suppressed in config SPs
                String[] spNames = {"application_virtualization_settings", "config", "vrf_config", "virtual_region_settings"};
                for (String sp : spNames) {
                    try {
                        ctx.getSharedPreferences(sp, 0).edit().putBoolean("publication_suppressed", false).apply();
                    } catch (Throwable ignored) {
                    }
                }
                Object jObj = Ref.get(app, "j");
                if (jObj != null) {
                    Object spObj = Ref.get(jObj, "b");
                    if (spObj instanceof SharedPreferences) {
                        ((SharedPreferences) spObj).edit().putBoolean("publication_suppressed", false).commit();
                    }
                }

                // Initial snapshot compile+publish via native app.i(false, null) (goes through our hooked wf.b0)
                triggerPublish(app, ll2, cl);

                final Handler mainH = new Handler(Looper.getMainLooper());
                long[] delays = {800L, 2000L, 4500L, 8000L, 15000L};
                for (long d : delays) {
                    mainH.postDelayed(() -> {
                        try {
                            ensureWfAuthorized(getWfFromApp(app), cl);
                            Object ll2Now = Ref.get(app, "h");
                            triggerPublish(app, ll2Now, cl);
                        } catch (Throwable t) {
                            V.err("delayed publish tick error", t);
                        }
                    }, d);
                }

                // Persistent keeper every 4s
                final Runnable keeper = new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Object wfNow = getWfFromApp(app);
                            ensureWfAuthorized(wfNow, cl);
                            try {
                                Class<?> sv1 = cNoInit(cl, "sv1");
                                Method a = sv1.getDeclaredMethod("a", boolean.class);
                                a.setAccessible(true);
                                a.invoke(null, Boolean.TRUE);
                            } catch (Throwable ignored) {
                            }
                            Object ll2Now = Ref.get(app, "h");
                            long now = System.currentTimeMillis();
                            if (now - sLastKeepPublish >= 20000L) {
                                sLastKeepPublish = now;
                                if (ll2Now != null) {
                                    Method e = mByCount(ll2Now.getClass(), "E", 0);
                                    if (e != null) {
                                        e.setAccessible(true);
                                        e.invoke(ll2Now);
                                    }
                                }
                            }
                        } catch (Throwable t) {
                            V.err("keeper error", t);
                        }
                        mainH.postDelayed(this, 4000L);
                    }
                };
                mainH.postDelayed(keeper, 4000L);
                V.log("App.onCreate post hooks applied; deviceId=" + sDeviceId);
            } catch (Throwable t) {
                V.err("App.onCreate post hook failed", t);
            }
            return r;
        });
        // dh2.i(xf, String): 任何授权状态通知都强制以 AUTHORIZED_ONLINE 进入分支，且确保 wf.B=true、wf.v 非空
        try {
            Class<?> dh2Cls = cNoInit(cl, "dh2");
            Class<?> xfCls = cNoInit(cl, "xf");
            hookExec(mod, findMethodExact(dh2Cls, "i", xfCls, String.class), "dh2.i(forceAuth)", chain -> {
                Object app = Ref.get(chain.getThisObject(), "a");
                Object wf = getWfFromApp(app);
                ensureWfAuthorized(wf, cl);
                return chain.proceed(new Object[]{xfAuthorized(cl), "AUTHORIZED"});
            });
        } catch (Throwable t) {
            V.err("hook dh2.i failed", t);
        }

        V.log("Application.onCreate hook installed");
    }

    private static volatile long sLastFullPublishMs = 0L;

    private static void triggerPublish(Object app, Object ll2, ClassLoader cl) {
        try {
            long now = System.currentTimeMillis();
            if (now - sLastFullPublishMs < 12000L && sLastFullPublishMs != 0L) {
                // 节流期只做租约重绑与 E() 重推，不重新编译
                setLl2LeaseAndSchedule(cl, ll2, sDeviceId, fakeLease(cl, sDeviceId));
                return;
            }
            sLastFullPublishMs = now;
            // Also push yk2 directly to ll2.k in case ll2.w wasn't invoked by listener yet
            setLl2LeaseAndSchedule(cl, ll2, sDeviceId, fakeLease(cl, sDeviceId));
            Method i = mByCount(app.getClass(), "i", 2);
            if (i != null) {
                i.setAccessible(true);
                i.invoke(app, Boolean.FALSE, null);
            } else {
                Method b = mByCount(app.getClass(), "b", 2);
                if (b != null) {
                    b.setAccessible(true);
                    b.invoke(app, Boolean.TRUE, null);
                }
            }
        } catch (Throwable t) {
            V.err("triggerPublish error", t);
        }
    }
}