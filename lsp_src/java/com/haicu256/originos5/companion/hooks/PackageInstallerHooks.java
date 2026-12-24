package com.haicu256.originos5.companion.hooks;

import android.app.Activity;
import android.os.Bundle;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Vivo PackageInstaller hooks (package: com.android.packageinstaller):
 * - installer_skip_security: skips cloud intercept (N0.n), virus scan (N0.y), pre-scan (L0.f),
 *   and VPN/32-bit risk block (P0.f) cleanly in 0 ms.
 * - installer_skip_local: skips Vivo platform/device compatibility check (T0.e#e) and
 *   forced "Open installed app" version comparison (T0.h1#b).
 * - installer_clean_aosp: routes InstallStart to Vivo's embedded native AOSP installer
 *   (com.google.packageinstaller.InstallStaging / PackageInstallerActivity) and dismisses
 *   SuperGuardActivity popups.
 */
public final class PackageInstallerHooks {
    private PackageInstallerHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;

        // 1. Skip security / cloud intercept / virus / pre-scan
        count += SystemSecurityHooks.hookAll(cl, "N0.n", "c", new SkipCloudInterceptHook(cl));
        count += SystemSecurityHooks.hookAll(cl, "N0.y", "c", new SkipVirusScanHook(cl));
        count += SystemSecurityHooks.hookAll(cl, "L0.f", "w", new SkipPreScanHook());
        count += SystemSecurityHooks.hookAll(cl, "P0.f", "b", new SkipRiskBlockHook());

        // 2. Skip local compatibility & installed-version compare checks
        count += SystemSecurityHooks.hookAll(cl, "T0.e", "e", new SkipPlatformCompatHook());
        count += SystemSecurityHooks.hookAll(cl, "T0.h1", "b", new SkipVersionCompareHook());

        // 3. Clean native AOSP installer flow + SuperGuard dismissal
        count += hookCleanAospInstaller(cl);

        return count;
    }

    private static int hookCleanAospInstaller(ClassLoader cl) {
        int count = 0;
        boolean hasAosp = XposedHelpers.findClassIfExists("com.google.packageinstaller.InstallStaging", cl) != null
                && (XposedHelpers.findClassIfExists("com.google.packageinstaller.androidq.PackageInstallerActivity", cl) != null
                || XposedHelpers.findClassIfExists("com.google.packageinstaller.androido.PackageInstallerActivity", cl) != null);
        if (hasAosp) {
            count += SystemSecurityHooks.hookAll(
                    cl, "com.google.packageinstaller.InstallUtil", "isSpecialSourceAndUpdateOwnership",
                    new CleanAospSpecialSourceHook());
            try {
                Class<?> startCls = XposedHelpers.findClassIfExists("com.android.packageinstaller.InstallStart", cl);
                if (startCls != null) {
                    Method[] methods = startCls.getDeclaredMethods();
                    CleanAospStartRouteHook routeHook = new CleanAospStartRouteHook();
                    for (int i = 0; i < methods.length; i++) {
                        Method m = methods[i];
                        if (!Modifier.isStatic(m.getModifiers())) continue;
                        if (m.getReturnType() != Class.class) continue;
                        Class<?>[] pt = m.getParameterTypes();
                        if (pt.length == 2 && pt[0] == boolean.class && pt[1] == boolean.class) {
                            XposedBridge.hookMethod(m, routeHook);
                            count++;
                        }
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log(HookEntry.TAG + "ERR CleanPkgInst InstallStart: " + t);
            }
        }
        try {
            Class<?> guardCls = XposedHelpers.findClassIfExists(
                    "com.android.packageinstaller.vivo.activity.SuperGuardActivity", cl);
            if (guardCls != null) {
                Method onCreate = guardCls.getDeclaredMethod("onCreate", Bundle.class);
                XposedBridge.hookMethod(onCreate, new BlockSuperGuardHook());
                count++;
            }
        } catch (Throwable ignored) {
        }
        return count;
    }

    static void postLiveData(Object liveData, Object value) {
        if (liveData == null) return;
        try {
            // androidx.lifecycle.MutableLiveData#postValue is obfuscated to l(Object) on this APK
            XposedHelpers.callMethod(liveData, "l", value);
            return;
        } catch (Throwable ignored) {
        }
        try {
            XposedHelpers.callMethod(liveData, "o", value);
            return;
        } catch (Throwable ignored) {
        }
        try {
            XposedHelpers.callMethod(liveData, "postValue", value);
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "postLiveData failed: " + t);
        }
    }

    private static final class SkipCloudInterceptHook extends XC_MethodHook {
        private final ClassLoader cl;

        SkipCloudInterceptHook(ClassLoader cl) {
            this.cl = cl;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("installer_skip_security", false)) return;
            try {
                Class<?> respCls = XposedHelpers.findClassIfExists(
                        "com.android.packageinstaller.vivo.model.InterceptServiceResponse", cl);
                if (respCls == null) return;
                Constructor<?> ctor = respCls.getDeclaredConstructor(int.class);
                ctor.setAccessible(true);
                Object resp = ctor.newInstance(Integer.valueOf(1)); // serverType=1 (trusted/safe)
                XposedHelpers.callMethod(resp, "setSafeLevel", Integer.valueOf(0));
                XposedHelpers.callMethod(resp, "setLocalNeedVerifyValue", Boolean.FALSE);
                Object ld = XposedHelpers.callMethod(param.thisObject, "a");
                postLiveData(ld, resp);
                param.setResult(null);
            } catch (Throwable t) {
                XposedBridge.log(HookEntry.TAG + "SkipCloudIntercept err: " + t);
            }
        }
    }

    private static final class SkipVirusScanHook extends XC_MethodHook {
        private final ClassLoader cl;

        SkipVirusScanHook(ClassLoader cl) {
            this.cl = cl;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("installer_skip_security", false)) return;
            try {
                Class<?> virusCls = XposedHelpers.findClassIfExists(
                        "com.android.packageinstaller.vivo.model.VirusInfo", cl);
                if (virusCls == null) return;
                Object info = virusCls.getDeclaredConstructor().newInstance();
                long now = System.currentTimeMillis();
                XposedHelpers.callMethod(info, "setVirusScanStartTime", Long.valueOf(now));
                XposedHelpers.callMethod(info, "setVirusScanEndTime", Long.valueOf(now));
                XposedHelpers.callMethod(info, "setVirusType", Integer.valueOf(0));
                XposedHelpers.callMethod(info, "setVirusScanStatus", Integer.valueOf(1)); // clean
                Object ld = XposedHelpers.callMethod(param.thisObject, "a");
                postLiveData(ld, info);
                param.setResult(null);
            } catch (Throwable t) {
                XposedBridge.log(HookEntry.TAG + "SkipVirusScan err: " + t);
            }
        }
    }

    private static final class SkipPreScanHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("installer_skip_security", false)) return;
            try {
                Object ld = XposedHelpers.callMethod(param.thisObject, "k");
                postLiveData(ld, Integer.valueOf(0));
                param.setResult(null);
            } catch (Throwable t) {
                XposedBridge.log(HookEntry.TAG + "SkipPreScan err: " + t);
            }
        }
    }

    private static final class SkipRiskBlockHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("installer_skip_security", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class SkipPlatformCompatHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("installer_skip_local", false)) {
                param.setResult(Boolean.TRUE);
            }
        }
    }

    private static final class SkipVersionCompareHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("installer_skip_local", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class CleanAospSpecialSourceHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("installer_clean_aosp", false)) {
                param.setResult(Boolean.TRUE);
            }
        }
    }

    private static final class CleanAospStartRouteHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("installer_clean_aosp", false)
                    && param.args != null && param.args.length >= 2) {
                param.args[0] = Boolean.TRUE;
            }
        }
    }

    private static final class BlockSuperGuardHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("installer_clean_aosp", false)) return;
            if (param.thisObject instanceof Activity) {
                Activity act = (Activity) param.thisObject;
                if (!act.isFinishing()) {
                    act.finish();
                }
            }
        }
    }
}
