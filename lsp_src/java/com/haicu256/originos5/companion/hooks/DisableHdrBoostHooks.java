package com.haicu256.originos5.companion.hooks;

import android.os.IBinder;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Disable HDR / Ultra HDR / XDR Auto-Brightness Boost (package: android, OriginOS 5):
 * - Zeroes out HDR layer presence & ratio in SurfaceControlHdrLayerInfoListener#onHdrInfoChanged
 *   (AOSP HighBrightnessModeController / HdrBrightnessModifier / HdrClamper & Vivo LCM listeners).
 * - Blocks Vivo AppHdrController#setXdrEnabled(true) and #setVideoBrightenMultiple(>1.0f).
 * - Preserves normal manual brightness and outdoor sunlight HBM.
 */
public final class DisableHdrBoostHooks {
    private static final String[] KNOWN_LISTENERS = {
            "com.android.server.display.HighBrightnessModeController$HdrListener",
            "com.android.server.display.brightness.clamper.HdrBrightnessModifier$1",
            "com.android.server.display.brightness.clamper.HdrClamper$HdrLayerInfoListener",
            "com.android.server.display.brightness.VivoLcmBrightnessController$HdrListener",
            "com.android.server.display.brightness.VivoLcmBrightnessManager$HdrListener",
            "com.android.server.display.brightness.VivoLcdHdrBrightness$HdrListener"
    };

    private static final Set<String> sHookedClasses =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private DisableHdrBoostHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;
        for (int i = 0; i < KNOWN_LISTENERS.length; i++) {
            Class<?> cls = XposedHelpers.findClassIfExists(KNOWN_LISTENERS[i], cl);
            if (cls != null) {
                count += hookHdrListenerClass(cls);
            }
        }

        // Dynamic fallback for any additional SurfaceControlHdrLayerInfoListener subclass
        try {
            Class<?> baseCls = XposedHelpers.findClassIfExists(
                    "android.view.SurfaceControlHdrLayerInfoListener", cl);
            if (baseCls != null) {
                Method reg = baseCls.getDeclaredMethod("register", IBinder.class);
                XposedBridge.hookMethod(reg, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.thisObject != null) {
                            hookHdrListenerClass(param.thisObject.getClass());
                        }
                    }
                });
                count++;
            }
        } catch (Throwable ignored) {}

        // Vivo XDR direct SurfaceFlinger triggers (vivo-services.jar)
        Class<?> appHdrCls = XposedHelpers.findClassIfExists(
                "com.android.server.display.color.AppHdrController", cl);
        if (appHdrCls != null) {
            count += hookHdrListenerClass(appHdrCls);
            try {
                Method setXdr = appHdrCls.getDeclaredMethod("setXdrEnabled", boolean.class);
                XposedBridge.hookMethod(setXdr, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ConfigStore.isEnabled("disable_hdr_boost", false)
                                && param.args != null && param.args.length >= 1
                                && Boolean.TRUE.equals(param.args[0])) {
                            param.args[0] = Boolean.FALSE;
                        }
                    }
                });
                count++;
            } catch (Throwable ignored) {}
            try {
                Method setMult = appHdrCls.getDeclaredMethod("setVideoBrightenMultiple", float.class);
                XposedBridge.hookMethod(setMult, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ConfigStore.isEnabled("disable_hdr_boost", false)
                                && param.args != null && param.args.length >= 1
                                && param.args[0] instanceof Float
                                && ((Float) param.args[0]).floatValue() > 1.0f) {
                            param.args[0] = Float.valueOf(1.0f);
                        }
                    }
                });
                count++;
            } catch (Throwable ignored) {}
        }

        return count;
    }

    static int hookHdrListenerClass(Class<?> cls) {
        if (cls == null) return 0;
        String name = cls.getName();
        if (!sHookedClasses.add(name)) return 0;

        int hooked = 0;
        try {
            Method[] methods = cls.getDeclaredMethods();
            OnHdrInfoChangedHook cb = new OnHdrInfoChangedHook();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if (!"onHdrInfoChanged".equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                boolean is6 = p.length == 6
                        && IBinder.class.isAssignableFrom(p[0])
                        && p[1] == int.class && p[2] == int.class
                        && p[3] == int.class && p[4] == int.class
                        && p[5] == float.class;
                boolean is5 = p.length == 5
                        && IBinder.class.isAssignableFrom(p[0])
                        && p[1] == int.class && p[2] == int.class
                        && p[3] == int.class && p[4] == int.class;
                if (is6 || is5) {
                    XposedBridge.hookMethod(m, cb);
                    hooked++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR DisableHdrBoost " + name + ": " + t);
        }
        if (hooked == 0) {
            sHookedClasses.remove(name);
        }
        return hooked;
    }

    private static final class OnHdrInfoChangedHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("disable_hdr_boost", false)) return;
            if (param.args == null || param.args.length < 5) return;
            param.args[1] = Integer.valueOf(0); // numberOfHdrLayers = 0
            param.args[2] = Integer.valueOf(0); // maxW = 0
            param.args[3] = Integer.valueOf(0); // maxH = 0
            param.args[4] = Integer.valueOf(0); // flags = 0
            if (param.args.length >= 6) {
                param.args[5] = Float.valueOf(1.0f); // maxDesiredHdrSdrRatio = 1.0f
            }
        }
    }
}
