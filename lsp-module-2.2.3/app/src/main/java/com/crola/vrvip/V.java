package com.crola.vrvip;

import android.util.Log;
import io.github.libxposed.api.XposedModule;

public final class V {
    public static final String TAG = "VRVIP";
    private static volatile XposedModule sModule;

    private V() {
    }

    public static void bind(XposedModule m) {
        if (m != null) sModule = m;
    }

    public static void log(String msg) {
        if (msg == null) msg = "null";
        try {
            Log.i(TAG, msg);
        } catch (Throwable ignored) {
        }
        try {
            XposedModule m = sModule;
            if (m != null) m.log(Log.INFO, TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    public static void warn(String msg) {
        try {
            Log.w(TAG, msg);
        } catch (Throwable ignored) {
        }
        try {
            XposedModule m = sModule;
            if (m != null) m.log(Log.WARN, TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    public static void err(String msg, Throwable t) {
        try {
            Log.e(TAG, msg + (t != null ? " -> " + t : ""), t);
        } catch (Throwable ignored) {
        }
        try {
            XposedModule m = sModule;
            if (m != null) {
                if (t != null) m.log(Log.ERROR, TAG, msg, t);
                else m.log(Log.ERROR, TAG, msg);
            }
        } catch (Throwable ignored) {
        }
    }
}