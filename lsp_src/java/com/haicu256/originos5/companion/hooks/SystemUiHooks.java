package com.haicu256.originos5.companion.hooks;

import android.service.notification.StatusBarNotification;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Constructor;
import java.util.Set;

/**
 * SystemUI & SystemUIPlugin hooks:
 * - hide_dev_mode (hide OriginOS red Developer Mode hood banner)
 * - clipboard_overlay (restore native Android 15 floating clipboard preview chip)
 * - headsup_block (suppress heads-up banners for user-selected packages)
 * - wifi_flow_info (keep data/Wi-Fi flow display enabled in NetworkFlowController)
 * - island_spring_os7 (OS7 bouncy spring physics for Origin Island capsules)
 * - island_all_apps (do not filter out allowed apps in VivoSuperXNotificationPolicy)
 * - universal_badge (force-open badge switch availability in NotificationOpsManagerPlugin)
 */
public final class SystemUiHooks {
    private static volatile Constructor<?> sDecisionImplCtor;

    private SystemUiHooks() {}

    public static int initSystemUi(ClassLoader cl) {
        int count = 0;

        // 1. Hide Dev Mode red hood
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.systemui.statusbar.hood.DevelopModeHoodData", "isSupport", new HideDevModeHook());
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.systemui.statusbar.hood.DevelopModeHoodData", "checkVisibility", new HideDevModeHook());

        // 2. Native Android 15 Clipboard Overlay
        count += SystemSecurityHooks.hookAll(cl, "com.android.systemui.clipboardoverlay.ClipboardListener", "shouldSuppressOverlay", new ClipboardOverlayHook());
        count += SystemSecurityHooks.hookAll(cl, "com.android.systemui.clipboardoverlay.ClipboardListener", "shouldShowToast", new ClipboardOverlayHook());

        // 3. Per-App Heads-Up Block
        try {
            Class<?> decisionCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProviderImpl$DecisionImpl", cl);
            if (decisionCls != null) {
                Constructor<?> c = decisionCls.getDeclaredConstructor(boolean.class, String.class);
                c.setAccessible(true);
                sDecisionImplCtor = c;
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "SKIP DecisionImpl ctor: " + t);
        }
        count += SystemSecurityHooks.hookAll(cl,
                "com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProviderImpl",
                "makeAndLogHeadsUpDecision", new HeadsUpBlockHook());
        count += SystemSecurityHooks.hookAll(cl,
                "com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProviderImpl",
                "makeUnloggedHeadsUpDecision", new HeadsUpBlockHook());

        // 4. Wi-Fi / Network speed & flow display
        count += SystemSecurityHooks.hookAll(cl,
                "com.vivo.systemui.statusbar.network.controller.NetworkFlowController",
                "setWifiIndicators", new WifiFlowHook());

        return count;
    }

    public static int initSystemUiPlugin(ClassLoader cl) {
        int count = 0;

        // 1. Origin Island OS7 Spring Physics
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.island.animation.IslandAnimConfigsCommon", "updateMainCapsuleSpring", new IslandMainSpringHook());
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.island.animation.IslandAnimConfigsCommon", "springConfigAppToIsland", new IslandAppToIslandSpringHook());
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.island.animation.IslandAnimConfigsCommon", "springConfigIslandToApp", new IslandToAppSpringHook());
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.island.animation.IslandAnimConfigsCommon", "updateSubCapsuleSpring", new IslandSubSpringHook());

        // 2. Origin Island All Apps (Plugin side)
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.systemuiplugin.notification.superx.policy.VivoSuperXNotificationPolicy", "shouldFilterOut", new IslandFilterHook());
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.systemuiplugin.superx.SuperXSettingsManager", "isSuperXEnabled", new SuperXEnabledHook());

        // 3. Universal Badge & System Notification Unlock (Plugin side)
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.systemuiplugin.systemui.statusbar.notification.NotificationOpsManagerPlugin", "canForceOpenSwitch", new UniversalBadgePluginHook());
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.systemuiplugin.systemui.statusbar.notification.NotificationOpsManagerPlugin", "isUnBlockable", new SysNotifUnlockPluginHook());

        return count;
    }

    private static final class HideDevModeHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("hide_dev_mode", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class ClipboardOverlayHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("clipboard_overlay", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class HeadsUpBlockHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("headsup_block", false)) return;
            if (sDecisionImplCtor == null || param.args == null || param.args.length < 1 || param.args[0] == null) {
                return;
            }
            Set<String> blocked = ConfigStore.getPkgList("headsup_block_pkgs", null);
            if (blocked.isEmpty()) return;
            try {
                Object sbn = XposedHelpers.callMethod(param.args[0], "getSbn");
                if (sbn instanceof StatusBarNotification) {
                    String pkg = ((StatusBarNotification) sbn).getPackageName();
                    if (pkg != null && blocked.contains(pkg)) {
                        param.setResult(sDecisionImplCtor.newInstance(Boolean.FALSE, "o5hf_headsup_block"));
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class WifiFlowHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("wifi_flow_info", false)) return;
            try {
                boolean wifiConn = XposedHelpers.getBooleanField(param.thisObject, "mWIFIConn");
                if (wifiConn) {
                    XposedHelpers.setBooleanField(param.thisObject, "mIsNeedShowSpeed", true);
                    XposedHelpers.setBooleanField(param.thisObject, "mFlowDataSwitchState", true);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class IslandMainSpringHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_spring_os7", false)) return;
            if (param.args == null || param.args.length < 3 || param.args[0] == null) return;
            try {
                Object cap = param.args[0];
                int state = ((Integer) param.args[2]).intValue();
                float damp = (state == 0) ? 0.85f : 0.66f;
                float stiff = (state == 0) ? 340.0f : 380.0f;
                XposedHelpers.callMethod(cap, "setSpring", "left", Float.valueOf(damp), Float.valueOf(stiff));
                XposedHelpers.callMethod(cap, "setSpring", "right", Float.valueOf(damp), Float.valueOf(stiff));
                XposedHelpers.callMethod(cap, "setSpring", "top", Float.valueOf(damp), Float.valueOf(stiff));
                XposedHelpers.callMethod(cap, "setSpring", "bottom", Float.valueOf(damp), Float.valueOf(stiff));
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class IslandAppToIslandSpringHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_spring_os7", false)) return;
            if (param.args == null || param.args.length < 2 || param.args[1] == null) return;
            try {
                Object cap = param.args[1];
                XposedHelpers.callMethod(cap, "setSpring", "left", Float.valueOf(0.70f), Float.valueOf(360.0f));
                XposedHelpers.callMethod(cap, "setSpring", "right", Float.valueOf(0.70f), Float.valueOf(360.0f));
                XposedHelpers.callMethod(cap, "setSpring", "top", Float.valueOf(0.76f), Float.valueOf(360.0f));
                XposedHelpers.callMethod(cap, "setSpring", "bottom", Float.valueOf(0.76f), Float.valueOf(360.0f));
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class IslandToAppSpringHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_spring_os7", false)) return;
            if (param.args == null || param.args.length < 2 || param.args[1] == null) return;
            try {
                Object cap = param.args[1];
                XposedHelpers.callMethod(cap, "setSpring", "left", Float.valueOf(0.84f), Float.valueOf(240.0f));
                XposedHelpers.callMethod(cap, "setSpring", "right", Float.valueOf(0.84f), Float.valueOf(240.0f));
                XposedHelpers.callMethod(cap, "setSpring", "top", Float.valueOf(0.84f), Float.valueOf(220.0f));
                XposedHelpers.callMethod(cap, "setSpring", "bottom", Float.valueOf(0.78f), Float.valueOf(220.0f));
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class IslandSubSpringHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_spring_os7", false)) return;
            if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
            try {
                XposedHelpers.callMethod(param.args[0], "setSpring", "x", Float.valueOf(0.62f), Float.valueOf(350.0f));
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class IslandFilterHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_all_apps", false)) return;
            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof StatusBarNotification)) {
                return;
            }
            String pkg = ((StatusBarNotification) param.args[0]).getPackageName();
            if (pkg == null) return;
            Set<String> allow = ConfigStore.getPkgList("island_allow_pkgs", null);
            if (allow.isEmpty() || allow.contains(pkg)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class SuperXEnabledHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("island_all_apps", false)) {
                param.setResult(Boolean.TRUE);
            }
        }
    }

    private static final class UniversalBadgePluginHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("universal_badge", false)) {
                param.setResult(Boolean.TRUE);
            }
        }
    }

    private static final class SysNotifUnlockPluginHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("sys_notif_unlock", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }
}
