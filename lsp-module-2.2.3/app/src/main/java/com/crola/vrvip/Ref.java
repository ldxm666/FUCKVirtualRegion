package com.crola.vrvip;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

public final class Ref {
    private Ref() {
    }

    public static Class<?> cls(String name, ClassLoader cl) throws ClassNotFoundException {
        return Class.forName(name, true, cl);
    }

    public static Class<?> clsNoInit(String name, ClassLoader cl) throws ClassNotFoundException {
        return Class.forName(name, false, cl);
    }

    public static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        try {
            return cls.getDeclaredMethod(name, params);
        } catch (Throwable ignored) {
        }
        try {
            return cls.getMethod(name, params);
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Find first method by name and parameter count (avoids Class object mismatches). */
    public static Method findMethodByCount(Class<?> cls, String name, int count) {
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().length == count) {
                m.setAccessible(true);
                return m;
            }
        }
        for (Method m : cls.getMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().length == count) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    public static List<Method> findAllByName(Class<?> cls, String name) {
        List<Method> out = new ArrayList<>();
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                m.setAccessible(true);
                out.add(m);
            }
        }
        return out;
    }

    public static Field field(Class<?> cls, String name) {
        Class<?> c = cls;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            }
        }
        return null;
    }

    public static Object get(Object obj, String name) throws Exception {
        if (obj == null) return null;
        Field f = field(obj instanceof Class ? (Class<?>) obj : obj.getClass(), name);
        if (f == null) throw new NoSuchFieldException(name);
        return f.get(obj instanceof Class ? null : obj);
    }

    public static void set(Object obj, String name, Object val) throws Exception {
        Field f = field(obj instanceof Class ? (Class<?>) obj : obj.getClass(), name);
        if (f == null) throw new NoSuchFieldException(name);
        f.set(obj instanceof Class ? null : obj, val);
    }

    public static Object invokeStatic(Class<?> cls, String name, Class<?>[] sig, Object... args) throws Exception {
        Method m = cls.getDeclaredMethod(name, sig);
        m.setAccessible(true);
        try {
            return m.invoke(null, args);
        } catch (InvocationTargetException e) {
            Throwable c = e.getCause();
            if (c instanceof Exception) throw (Exception) c;
            throw e;
        }
    }
}