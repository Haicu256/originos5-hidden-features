package com.haicu256.originos5.companion;

import android.content.ContentResolver;
import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.lang.reflect.Method;

/**
 * Zero-SELinux cross-process configuration reader.
 * Reads live feature flags & app lists synced by feature_ctl.sh into Settings.Global
 * (with /data/system/o5hf.conf early-boot fallback for system_server).
 */
public final class ConfigStore {
    public static final String GLOBAL_CFG_KEY = "o5hf_cfg_v3";
    public static final String GLOBAL_LIST_PREFIX = "o5hf_list_";
    private static final String SYSTEM_CONF_FALLBACK = "/data/system/o5hf.conf";
    private static final long CACHE_TTL_MS = 3000L;

    private static volatile long sLastFetchMs = 0L;
    private static volatile Map<String, String> sFlagMap = Collections.emptyMap();
    private static final Map<String, CachedList> sListCache = new HashMap<String, CachedList>();

    private static final class CachedList {
        final long ts;
        final Set<String> pkgs;
        CachedList(long ts, Set<String> pkgs) {
            this.ts = ts;
            this.pkgs = pkgs;
        }
    }

    private ConfigStore() {}

    public static void invalidateCache() {
        sLastFetchMs = 0L;
    }

    public static ContentResolver getResolver() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method curApp = at.getDeclaredMethod("currentApplication");
            Object app = curApp.invoke(null);
            if (app instanceof Context) {
                ContentResolver cr = ((Context) app).getContentResolver();
                if (cr != null) return cr;
            }
            Method curAt = at.getDeclaredMethod("currentActivityThread");
            Object thread = curAt.invoke(null);
            if (thread != null) {
                Method getSysCtx = at.getDeclaredMethod("getSystemContext");
                Object sysCtx = getSysCtx.invoke(thread);
                if (sysCtx instanceof Context) {
                    return ((Context) sysCtx).getContentResolver();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void refreshIfNeeded() {
        long now = SystemClock.uptimeMillis();
        if (now - sLastFetchMs < CACHE_TTL_MS && !sFlagMap.isEmpty()) {
            return;
        }
        String raw = null;
        ContentResolver cr = getResolver();
        if (cr != null) {
            try {
                raw = Settings.Global.getString(cr, GLOBAL_CFG_KEY);
            } catch (Throwable ignored) {
            }
        }
        if (raw == null || raw.isEmpty()) {
            raw = readFileQuietly(SYSTEM_CONF_FALLBACK);
        }
        if (raw != null && !raw.isEmpty()) {
            Map<String, String> parsed = new HashMap<String, String>();
            String[] lines = raw.split("[\r\n;]+");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq > 0) {
                    parsed.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                }
            }
            if (!parsed.isEmpty()) {
                sFlagMap = parsed;
            }
        }
        sLastFetchMs = now;
    }

    private static String readFileQuietly(String path) {
        File f = new File(path);
        if (!f.exists() || !f.canRead()) return null;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(f));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
    }

    public static boolean isEnabled(String key, boolean defaultVal) {
        refreshIfNeeded();
        String v = sFlagMap.get(key);
        if (v == null) return defaultVal;
        return "1".equals(v) || "true".equalsIgnoreCase(v);
    }

    public static String getString(String key, String defaultVal) {
        refreshIfNeeded();
        String v = sFlagMap.get(key);
        if (v == null) {
            v = sFlagMap.get("opt_" + key);
        }
        if (v == null || "-".equals(v)) return defaultVal;
        return v;
    }

    public static int getInt(String key, int defaultVal) {
        String v = getString(key, null);
        if (v == null || v.isEmpty()) return defaultVal;
        try {
            return Integer.parseInt(v.trim());
        } catch (Throwable ignored) {
            return defaultVal;
        }
    }

    public static Set<String> getPkgList(String listKey, String[] defaults) {
        long now = SystemClock.uptimeMillis();
        synchronized (sListCache) {
            CachedList c = sListCache.get(listKey);
            if (c != null && now - c.ts < CACHE_TTL_MS) {
                return c.pkgs;
            }
        }
        String raw = null;
        ContentResolver cr = getResolver();
        if (cr != null) {
            try {
                raw = Settings.Global.getString(cr, GLOBAL_LIST_PREFIX + listKey);
            } catch (Throwable ignored) {
            }
        }
        if (raw == null || raw.trim().isEmpty()) {
            refreshIfNeeded();
            String fb = sFlagMap.get("list_" + listKey);
            if (fb != null && !fb.trim().isEmpty()) {
                raw = fb;
            }
        }
        Set<String> result = new HashSet<String>();
        if (raw != null && !raw.trim().isEmpty()) {
            String trimmed = raw.trim();
            if (!"-".equals(trimmed)) {
                String[] parts = trimmed.split("[,\\s]+");
                for (int i = 0; i < parts.length; i++) {
                    String p = parts[i].trim();
                    if (!p.isEmpty()) result.add(p);
                }
            }
        } else if (defaults != null) {
            for (int i = 0; i < defaults.length; i++) {
                result.add(defaults[i]);
            }
        }
        Set<String> unmod = Collections.unmodifiableSet(result);
        if (cr != null || !sFlagMap.isEmpty()) {
            synchronized (sListCache) {
                sListCache.put(listKey, new CachedList(now, unmod));
            }
        }
        return unmod;
    }
}
