package com.haicu256.originos5.companion.hooks;

import android.content.ComponentName;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keep Accessibility Services permanently enabled (package: android, OriginOS 5):
 * - Prevents AccessibilityManagerService#onPackagesForceStoppedLocked from stripping protected
 *   accessibility services when swiped away in Recents or force-stopped.
 * - Auto-rebinds protected services after binder death with crash-loop throttling.
 * - Snapshots enabled protected services in Settings.Global and restores any lost while unrooted
 *   (TempRoot cold-boot recovery).
 */
public final class KeepAccessibilityHooks {
    private static final String CLS_AMS = "com.android.server.accessibility.AccessibilityManagerService";
    private static final String CLS_CONN = "com.android.server.accessibility.AccessibilityServiceConnection";
    private static final String SETTING_SNAPSHOT = "o5hf_keep_a11y_snapshot";
    private static final long REBIND_DELAY_MS = 1500L;
    private static final long THROTTLE_WINDOW_MS = 60000L;
    private static final int MAX_REBINDS_PER_WINDOW = 5;

    private static volatile WeakReference<Object> sAmsRef;
    private static volatile boolean sBootRestoreDone = false;
    private static volatile boolean sObserverRegistered = false;

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final ConcurrentHashMap<String, long[]> sRebindThrottle = new ConcurrentHashMap<String, long[]>();
    private static final Set<String> sPendingRebinds = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private static final Runnable sSaveSnapshotTask = new Runnable() {
        @Override
        public void run() {
            if (sBootRestoreDone && ConfigStore.isEnabled("keep_accessibility", false)) {
                saveProtectedSnapshot(null);
            }
        }
    };

    private static final ContentObserver sSettingsObserver = new ContentObserver(sMainHandler) {
        @Override
        public void onChange(boolean selfChange) {
            if (!sBootRestoreDone || !ConfigStore.isEnabled("keep_accessibility", false)) return;
            sMainHandler.postDelayed(sSaveSnapshotTask, 400L);
        }
    };

    private KeepAccessibilityHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;
        Class<?> amsCls = XposedHelpers.findClassIfExists(CLS_AMS, cl);
        if (amsCls != null) {
            try {
                XposedBridge.hookAllConstructors(amsCls, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.thisObject != null) {
                            sAmsRef = new WeakReference<Object>(param.thisObject);
                        }
                    }
                });
                count++;
            } catch (Throwable ignored) {}

            try {
                Method[] methods = amsCls.getDeclaredMethods();
                OnForceStoppedHook fsHook = new OnForceStoppedHook();
                for (int i = 0; i < methods.length; i++) {
                    if ("onPackagesForceStoppedLocked".equals(methods[i].getName())
                            && methods[i].getParameterTypes().length >= 2) {
                        XposedBridge.hookMethod(methods[i], fsHook);
                        count++;
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log(HookEntry.TAG + "ERR KeepA11y forceStop: " + t);
            }
        }

        Class<?> connCls = XposedHelpers.findClassIfExists(CLS_CONN, cl);
        if (connCls != null) {
            try {
                Method bd = connCls.getDeclaredMethod("binderDied");
                XposedBridge.hookMethod(bd, new BinderDiedHook());
                count++;
            } catch (Throwable ignored) {}
        }

        scheduleBootRestore(0, 14000L);
        return count;
    }

    private static boolean shouldProtect(String pkg) {
        if (!ConfigStore.isEnabled("keep_accessibility", false) || pkg == null || pkg.isEmpty()) {
            return false;
        }
        Set<String> list = ConfigStore.getPkgList("keep_a11y_pkgs", null);
        return list.isEmpty() || list.contains(pkg);
    }

    private static Context getSystemContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getDeclaredMethod("currentActivityThread").invoke(null);
            if (thread != null) {
                Object ctx = at.getDeclaredMethod("getSystemContext").invoke(thread);
                if (ctx instanceof Context) return (Context) ctx;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void scheduleBootRestore(final int attempt, long delayMs) {
        sMainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (sBootRestoreDone) return;
                Context ctx = getSystemContext();
                if (ctx == null) {
                    if (attempt < 2) scheduleBootRestore(attempt + 1, 15000L);
                    return;
                }
                if (ConfigStore.isEnabled("keep_accessibility", false)) {
                    restoreLostServices(ctx);
                }
                sBootRestoreDone = true;
                registerSettingsObserver(ctx);
                if (ConfigStore.isEnabled("keep_accessibility", false)) {
                    saveProtectedSnapshot(ctx);
                }
            }
        }, delayMs);
    }

    private static void registerSettingsObserver(Context ctx) {
        if (sObserverRegistered || ctx == null) return;
        try {
            ctx.getContentResolver().registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                    false, sSettingsObserver);
            sObserverRegistered = true;
        } catch (Throwable ignored) {}
    }

    private static List<ComponentName> parseComponents(String raw) {
        List<ComponentName> out = new ArrayList<ComponentName>();
        if (raw == null || raw.trim().isEmpty()) return out;
        String[] parts = raw.split(":");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.isEmpty()) continue;
            ComponentName cn = ComponentName.unflattenFromString(p);
            if (cn != null) out.add(cn);
        }
        return out;
    }

    private static void restoreLostServices(Context ctx) {
        long token = Binder.clearCallingIdentity();
        try {
            String snap = Settings.Global.getString(ctx.getContentResolver(), SETTING_SNAPSHOT);
            if (snap == null || snap.trim().isEmpty()) return;
            String curRaw = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            Set<ComponentName> merged = new LinkedHashSet<ComponentName>(parseComponents(curRaw));
            List<ComponentName> restored = new ArrayList<ComponentName>();
            List<ComponentName> saved = parseComponents(snap);
            for (int i = 0; i < saved.size(); i++) {
                ComponentName cn = saved.get(i);
                if (!shouldProtect(cn.getPackageName()) || merged.contains(cn)) continue;
                try {
                    if (ctx.getPackageManager().getServiceInfo(cn, 0) == null) continue;
                } catch (Throwable ignored) {
                    continue;
                }
                merged.add(cn);
                restored.add(cn);
            }
            if (restored.isEmpty()) return;

            Set<String> pkgs = new HashSet<String>();
            for (int i = 0; i < restored.size(); i++) pkgs.add(restored.get(i).getPackageName());
            clearPackagesStoppedState(pkgs, 0);

            StringBuilder sb = new StringBuilder();
            for (ComponentName cn : merged) {
                if (sb.length() > 0) sb.append(':');
                sb.append(cn.flattenToShortString());
            }
            Settings.Secure.putString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, sb.toString());
            Settings.Secure.putInt(ctx.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            XposedBridge.log(HookEntry.TAG + "KeepA11y restored " + restored.size() + " service(s)");
        } catch (Throwable ignored) {
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static void saveProtectedSnapshot(Context providedCtx) {
        Context ctx = providedCtx != null ? providedCtx : getSystemContext();
        if (ctx == null) return;
        long token = Binder.clearCallingIdentity();
        try {
            String curRaw = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            Set<ComponentName> comps = new LinkedHashSet<ComponentName>(parseComponents(curRaw));
            StringBuilder sb = new StringBuilder();
            for (ComponentName cn : comps) {
                if (!shouldProtect(cn.getPackageName())) continue;
                if (sb.length() > 0) sb.append(':');
                sb.append(cn.flattenToShortString());
            }
            String val = sb.toString();
            String prev = Settings.Global.getString(ctx.getContentResolver(), SETTING_SNAPSHOT);
            if (!val.equals(prev == null ? "" : prev)) {
                Settings.Global.putString(ctx.getContentResolver(), SETTING_SNAPSHOT, val);
            }
        } catch (Throwable ignored) {
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static void clearPackagesStoppedState(Set<String> pkgs, int userId) {
        try {
            Class<?> ag = Class.forName("android.app.AppGlobals");
            Object ipm = ag.getMethod("getPackageManager").invoke(null);
            if (ipm == null) return;
            Method setStopped = ipm.getClass().getMethod("setPackageStoppedState",
                    String.class, boolean.class, int.class);
            for (String p : pkgs) {
                try {
                    setStopped.invoke(ipm, p, Boolean.FALSE, Integer.valueOf(userId));
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    private static Object readField(Object obj, String name) {
        if (obj == null) return null;
        Field f = MultiAudioHooks.findField(obj.getClass(), name);
        if (f == null) return null;
        try {
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<ComponentName> findEnabledForPkgs(Object userState, Set<String> pkgSet) {
        List<ComponentName> out = new ArrayList<ComponentName>();
        Object enabledSet = readField(userState, "mEnabledServices");
        if (!(enabledSet instanceof Iterable)) return out;
        for (Object item : (Iterable<?>) enabledSet) {
            if (item instanceof ComponentName) {
                ComponentName cn = (ComponentName) item;
                if (pkgSet.contains(cn.getPackageName())) out.add(cn);
            }
        }
        return out;
    }

    private static boolean allowRebindNow(String pkg) {
        long now = SystemClock.elapsedRealtime();
        long[] prev = sRebindThrottle.get(pkg);
        if (prev == null || now - prev[0] > THROTTLE_WINDOW_MS) {
            sRebindThrottle.put(pkg, new long[] { now, 1L });
            return true;
        }
        if (prev[1] >= MAX_REBINDS_PER_WINDOW) return false;
        sRebindThrottle.put(pkg, new long[] { prev[0], prev[1] + 1L });
        return true;
    }

    private static void scheduleRebind(final Object ams, final Object userState, List<ComponentName> comps) {
        Object hObj = readField(ams, "mMainHandler");
        Handler handler = (hObj instanceof Handler) ? (Handler) hObj : sMainHandler;
        Object uidObj = readField(userState, "mUserId");
        final int userId = (uidObj instanceof Integer) ? ((Integer) uidObj).intValue() : 0;

        for (int i = 0; i < comps.size(); i++) {
            final ComponentName comp = comps.get(i);
            final String pkg = comp.getPackageName();
            if (!allowRebindNow(pkg)) continue;
            final String key = userId + ":" + comp.flattenToShortString();
            if (!sPendingRebinds.add(key)) continue;
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    sPendingRebinds.remove(key);
                    if (!shouldProtect(pkg)) return;
                    performRebind(ams, userState, comp, userId);
                }
            }, REBIND_DELAY_MS);
        }
    }

    private static void performRebind(Object ams, Object userState, ComponentName comp, int userId) {
        try {
            Object lock = readField(ams, "mLock");
            if (lock == null) lock = ams;
            synchronized (lock) {
                Object enabledObj = readField(userState, "mEnabledServices");
                if (!(enabledObj instanceof Set) || !((Set<?>) enabledObj).contains(comp)) return;

                Object boundObj = readField(userState, "mBoundServices");
                if (boundObj instanceof Iterable) {
                    for (Object svc : (Iterable<?>) boundObj) {
                        if (comp.equals(readField(svc, "mComponentName"))) return;
                    }
                }

                Object crashedObj = readField(userState, "mCrashedServices");
                if (crashedObj instanceof java.util.Collection) ((java.util.Collection<?>) crashedObj).remove(comp);
                Object bindingObj = readField(userState, "mBindingServices");
                if (bindingObj instanceof java.util.Collection) ((java.util.Collection<?>) bindingObj).remove(comp);

                Object installedObj = readField(userState, "mInstalledServices");
                if (installedObj instanceof Iterable) {
                    for (Object info : (Iterable<?>) installedObj) {
                        if (info == null) continue;
                        try {
                            Object infoComp = info.getClass().getMethod("getComponentName").invoke(info);
                            if (comp.equals(infoComp)) {
                                info.getClass().getField("crashed").setBoolean(info, false);
                            }
                        } catch (Throwable ignored) {}
                    }
                }

                Set<String> single = new HashSet<String>();
                single.add(comp.getPackageName());
                clearPackagesStoppedState(single, userId);

                Method[] methods = ams.getClass().getDeclaredMethods();
                for (int i = 0; i < methods.length; i++) {
                    if ("onUserStateChangedLocked".equals(methods[i].getName())
                            && methods[i].getParameterTypes().length == 1) {
                        methods[i].setAccessible(true);
                        methods[i].invoke(ams, userState);
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "KeepA11y rebind err: " + t);
        }
    }

    private static final class OnForceStoppedHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.thisObject != null) {
                sAmsRef = new WeakReference<Object>(param.thisObject);
            }
            if (!ConfigStore.isEnabled("keep_accessibility", false)) return;
            if (param.args == null || param.args.length < 2) return;
            if (!(param.args[0] instanceof String[]) || param.args[1] == null) return;

            String[] packages = (String[]) param.args[0];
            Object userState = param.args[1];
            List<String> protectedPkgs = new ArrayList<String>();
            List<String> unprotectedPkgs = new ArrayList<String>();
            for (int i = 0; i < packages.length; i++) {
                if (shouldProtect(packages[i])) protectedPkgs.add(packages[i]);
                else unprotectedPkgs.add(packages[i]);
            }
            if (protectedPkgs.isEmpty()) return;

            List<ComponentName> toRebind = findEnabledForPkgs(userState, new HashSet<String>(protectedPkgs));
            if (!toRebind.isEmpty() && param.thisObject != null) {
                scheduleRebind(param.thisObject, userState, toRebind);
            }

            if (unprotectedPkgs.isEmpty()) {
                param.setResult(Boolean.FALSE);
            } else {
                param.args[0] = unprotectedPkgs.toArray(new String[0]);
            }
        }
    }

    private static final class BinderDiedHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("keep_accessibility", false)) return;
            Object conn = param.thisObject;
            if (conn == null) return;
            Object compObj = readField(conn, "mComponentName");
            if (!(compObj instanceof ComponentName)) return;
            ComponentName comp = (ComponentName) compObj;
            if (!shouldProtect(comp.getPackageName())) return;

            Object usRefObj = readField(conn, "mUserStateWeakReference");
            if (!(usRefObj instanceof WeakReference)) return;
            Object userState = ((WeakReference<?>) usRefObj).get();
            if (userState == null) return;

            Object ams = sAmsRef != null ? sAmsRef.get() : null;
            if (ams == null) {
                Object sup = readField(conn, "mSystemSupport");
                if (sup != null && CLS_AMS.equals(sup.getClass().getName())) {
                    sAmsRef = new WeakReference<Object>(sup);
                    ams = sup;
                }
            }
            if (ams == null) return;

            Object enabledSet = readField(userState, "mEnabledServices");
            if (enabledSet instanceof Set && ((Set<?>) enabledSet).contains(comp)) {
                List<ComponentName> single = new ArrayList<ComponentName>(1);
                single.add(comp);
                scheduleRebind(ams, userState, single);
            }
        }
    }
}
