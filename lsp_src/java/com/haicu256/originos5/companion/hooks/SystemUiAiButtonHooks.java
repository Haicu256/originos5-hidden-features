package com.haicu256.originos5.companion.hooks;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Custom Notification Center AI Button (SystemUIPlugin inside com.android.systemui, OriginOS 5):
 * - Hooks VivoAILauncherView#startAI() so tapping the top-right AI icon opens Notification History,
 *   Settings, Wi-Fi, Bluetooth, Manage Apps, Developer Options, Battery Usage, or any custom App.
 */
public final class SystemUiAiButtonHooks {
    public static final String CLS_AI_LAUNCHER_VIEW =
            "com.vivo.systemuiplugin.systemui.statusbar.header.VivoAILauncherView";
    private static final String ACTION_NOTIFICATION_HISTORY = "android.settings.NOTIFICATION_HISTORY";

    private SystemUiAiButtonHooks() {}

    public static int hookAiLauncherClass(Class<?> aiCls) {
        if (aiCls == null) return 0;
        try {
            Method startAi = aiCls.getDeclaredMethod("startAI");
            final Field starterF = MultiAudioHooks.findField(aiCls, "mActivityStarter");
            final Field ctxF = MultiAudioHooks.findField(aiCls, "mContext");
            Method getCtxM = null;
            try {
                getCtxM = aiCls.getMethod("getContext");
            } catch (Throwable ignored) {}
            final Method getContextMethod = getCtxM;

            XposedBridge.hookMethod(startAi, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!ConfigStore.isEnabled("ai_button_custom", false)) return;
                    Object target = param.thisObject;
                    Context ctx = null;
                    if (target != null) {
                        if (ctxF != null) {
                            try {
                                Object c = ctxF.get(target);
                                if (c instanceof Context) ctx = (Context) c;
                            } catch (Throwable ignored) {}
                        }
                        if (ctx == null && getContextMethod != null) {
                            try {
                                Object c = getContextMethod.invoke(target);
                                if (c instanceof Context) ctx = (Context) c;
                            } catch (Throwable ignored) {}
                        }
                    }
                    Intent intent = buildTargetIntent(ctx);
                    boolean launched = false;
                    if (target != null && starterF != null) {
                        try {
                            Object starter = starterF.get(target);
                            if (starter != null) {
                                Method sm = starter.getClass().getMethod("start", Intent.class, long.class);
                                sm.invoke(starter, intent, Long.valueOf(0L));
                                launched = true;
                            }
                        } catch (Throwable ignored) {}
                    }
                    if (!launched && ctx != null) {
                        try {
                            ctx.startActivity(intent);
                        } catch (Throwable ignored) {}
                    }
                    param.setResult(null);
                }
            });
            return 1;
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR AiButton hook: " + t);
            return 0;
        }
    }

    private static Intent buildTargetIntent(Context ctx) {
        String mode = ConfigStore.getString("ai_btn_action", "notif_history");
        Intent intent;
        if ("settings".equals(mode)) {
            intent = new Intent(Settings.ACTION_SETTINGS);
        } else if ("wifi".equals(mode)) {
            intent = new Intent(Settings.ACTION_WIFI_SETTINGS);
        } else if ("bluetooth".equals(mode)) {
            intent = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
        } else if ("apps".equals(mode)) {
            intent = new Intent(Settings.ACTION_APPLICATION_SETTINGS);
        } else if ("dev_options".equals(mode)) {
            intent = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        } else if ("battery".equals(mode)) {
            intent = new Intent(Intent.ACTION_POWER_USAGE_SUMMARY);
        } else if ("custom_app".equals(mode)) {
            String raw = ConfigStore.getString("ai_btn_pkg", "").trim();
            intent = resolveCustomIntent(ctx, raw);
            if (intent == null) intent = new Intent(ACTION_NOTIFICATION_HISTORY);
        } else {
            intent = new Intent(ACTION_NOTIFICATION_HISTORY);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return intent;
    }

    private static Intent resolveCustomIntent(Context ctx, String raw) {
        if (raw == null || raw.isEmpty()) return null;
        int slash = raw.indexOf('/');
        String pkg = slash > 0 ? raw.substring(0, slash).trim() : raw;
        String cls = slash > 0 ? raw.substring(slash + 1).trim() : "";
        if (pkg.isEmpty()) return null;
        if (!cls.isEmpty()) {
            String fullCls = cls.startsWith(".") ? (pkg + cls) : cls;
            Intent i = new Intent();
            i.setComponent(new ComponentName(pkg, fullCls));
            return i;
        }
        if (ctx == null) return null;
        PackageManager pm = ctx.getPackageManager();
        Intent li = pm.getLaunchIntentForPackage(pkg);
        if (li != null) return li;
        try {
            Intent q = new Intent(Intent.ACTION_MAIN).setPackage(pkg);
            List<ResolveInfo> ris = pm.queryIntentActivities(q, 0);
            if (ris != null) {
                for (int i = 0; i < ris.size(); i++) {
                    if (ris.get(i).activityInfo != null && ris.get(i).activityInfo.exported) {
                        Intent res = new Intent(Intent.ACTION_MAIN);
                        res.setComponent(new ComponentName(
                                ris.get(i).activityInfo.packageName, ris.get(i).activityInfo.name));
                        return res;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }
}
