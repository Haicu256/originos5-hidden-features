package com.haicu256.originos5.companion.hooks;

import android.app.Notification;
import android.app.NotificationChannel;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.util.ArrayMap;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.util.Collections;
import java.util.Set;

/**
 * System-server hooks (package: android):
 * - domestic_block_prompts (skip ADB verify, block Vivo AppStore hijack / prefer Play Store)
 * - disable_flag_secure (bypass FLAG_SECURE + hide screen-recording callback detection)
 * - block_silent_reboot (block OTA/silent reboots while keeping manual user reboots intact)
 * - strongauth_72h (extend biometric StrongAuth timeout to 30 days)
 * - unlock_third_launcher (stop VivoPmsImpl from resetting default home to com.bbk.launcher2)
 * - multi_freeform (raise simultaneous floating window cap from 2 to 12)
 * - disable_bg_net_restrict (suppress Vivo background data restriction banner & unprivileged restrict)
 * - universal_badge (allow notification badges for all packages)
 * - sys_notif_unlock (unlock greyed-out system app & channel notification toggles in Settings)
 * - fix_chat_bubbles (prevent phantom FLAG_BUBBLE from suppressing Heads-Up & status bar icons)
 * - unlock_cn_gms (opt-in default OFF: remove cn.google.services & services_updater in SystemConfig)
 * - island_all_apps (allow all/selected packages to post to Origin Island / SuperX)
 * - circle_to_search (wire Android 15 ContextualSearchManagerService to Google App)
 */
public final class SystemSecurityHooks {
    private static final long EXTENDED_AUTH_TIMEOUT_MS = 30L * 24L * 3600L * 1000L; // 30 days
    private static final int MAX_FREEFORM_WINDOWS = 12;
    private static final int FLAG_BUBBLE = 0x1000;
    private static final String FEAT_CN_GMS = "cn.google.services";
    private static final String FEAT_SERVICES_UPDATER = "com.google.android.feature.services_updater";

    private SystemSecurityHooks() {}

    public static int initSystem(ClassLoader cl) {
        int count = 0;

        // 1. Domestic prompts & ADB install verify bypass
        count += hookAll(cl, "com.android.server.pm.VivoPmsImpl", "isNeedVerifyAdbInstall", new AdbVerifyHook());
        count += hookAll(cl, "com.android.server.pm.VivoPmsImpl", "interceptPackageInstallWithTrustedAPPStore", new AppStoreInterceptHook());
        count += hookAll(cl, "com.android.server.pm.VivoPmsImpl", "setDetailPackageForResolveIntent", new MarketRedirectHook());
        count += hookAll(cl, "com.android.server.pm.VivoAdbInstallWarningDialog", "show", new AdbDialogAutoAllowHook());

        // 2. Unlock third-party launcher
        count += hookAll(cl, "com.android.server.pm.VivoPmsImpl", "goBackBbkHome", new BlockGoBackBbkHomeHook());

        // 3. Disable FLAG_SECURE + hide Android 14/15 screen recording, screenshot & sensitive content blocks
        count += hookAll(cl, "com.android.server.wm.WindowState", "isSecureLocked", new FlagSecureHook());
        count += hookAll(cl, "com.android.server.wm.SensitiveContentPackages", "shouldBlockScreenCaptureForApp", new FlagSecureHook());
        count += hookAll(cl, "com.android.server.wm.WindowManagerService", "notifyScreenshotListeners", new ScreenshotListenersHook());
        count += hookAll(cl, "com.android.server.wm.ScreenRecordingCallbackController", "register", new ScreenRecRegisterHook());
        count += hookAll(cl, "com.android.server.wm.ScreenRecordingCallbackController", "dispatchCallbacks", new ScreenRecDispatchHook());

        // 4. Block Silent / OTA Reboot
        count += hookAll(cl, "com.android.server.power.ShutdownThread", "reboot", new BlockSilentRebootHook());

        // 5. StrongAuth Timeout (extend beyond 72h / 24h + suppress AOSP 4h non-strong biometric idle timeout)
        count += hookAll(cl, "com.android.server.locksettings.VivoLockSettingsStrongAuthImpl", "getBBKStrongAuthTimeout", new StrongAuthTimeoutHook());
        count += hookAll(cl, "com.android.server.locksettings.VivoLockSettingsStrongAuthImpl", "getBBKNonStrongBiometricTimeout", new StrongAuthTimeoutHook());
        count += hookAll(cl, "com.android.server.locksettings.VivoLockSettingsStrongAuthImpl", "getBBKConvenienceLevelStrongauthTimeout", new StrongAuthTimeoutHook());
        count += hookAll(cl, "com.android.server.locksettings.LockSettingsStrongAuth", "handleScheduleNonStrongBiometricIdleTimeout", new StrongAuthIdleSkipHook());

        // 6. Multi-Freeform handled by MultiFreeformHooks (OS 5 full engine + mini-grid + force all)

        // 7. Disable Bg Net Restrict notifications & default restriction
        count += hookAll(cl, "com.android.server.net.VivoNetworkPolicyManagerServiceImpl", "showOrCancelNotify", new BgNetNotifyHook());
        count += hookAll(cl, "com.android.server.net.VivoNetworkPolicyManagerServiceImpl", "isAllowUnPrivilegedAppAddAsDefault", new BgNetAllowDefaultHook());

        // 8. System Notification Unlock (Universal Badge handled by UniversalBadgeHooks)
        count += hookAll(cl, "com.android.server.notification.PreferencesHelper", "isImportanceLocked", new SysNotifUnlockLockedHook());
        count += hookAll(cl, "com.android.server.notification.PreferencesHelper", "getNotificationChannel", new SysNotifUnlockChannelHook());

        // 9. Chat Bubbles anti-phantom Heads-Up/icon suppression fix
        count += hookAll(cl, "com.android.server.notification.BubbleExtractor", "process", new FixChatBubblesHook());

        // 10. Unlock CN GMS (opt-in, default OFF)
        count += hookAll(cl, "com.android.server.SystemConfig", "addFeature", new UnlockCnGmsAddFeatureHook());
        count += hookAll(cl, "com.android.server.SystemConfig", "getAvailableFeatures", new UnlockCnGmsGetFeaturesHook());

        // 11. Origin Island All Apps (framework gatekeeper)
        count += hookAll(cl, "com.android.server.notification.VivoSuperXNotificationManager", "enforceHasIslandPermission", new IslandPermissionHook());

        // 12. Circle to Search (Android 15 ContextualSearch)
        count += hookAll(cl, "com.android.server.contextualsearch.ContextualSearchManagerService", "getContextualSearchPackageName", new CtsPackageHook());

        return count;
    }

    static int hookAll(ClassLoader cl, String className, String methodName, XC_MethodHook cb) {
        try {
            Class<?> cls = XposedHelpers.findClassIfExists(className, cl);
            if (cls == null) {
                XposedBridge.log(HookEntry.TAG + "SKIP missing class " + className);
                return 0;
            }
            Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(cls, methodName, cb);
            if (hooks == null || hooks.isEmpty()) {
                XposedBridge.log(HookEntry.TAG + "SKIP missing method " + className + "#" + methodName);
                return 0;
            }
            return hooks.size();
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR hook " + className + "#" + methodName + ": " + t);
            return 0;
        }
    }

    private static final class AdbVerifyHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("domestic_block_prompts", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class AppStoreInterceptHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("domestic_block_prompts", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class MarketRedirectHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("domestic_block_prompts", false)) return;
            if (param.args != null && param.args.length > 0 && param.args[0] instanceof Intent) {
                Intent intent = (Intent) param.args[0];
                Uri data = intent.getData();
                String scheme = data != null ? data.getScheme() : null;
                if ("market".equalsIgnoreCase(scheme)) {
                    if (intent.getPackage() == null || "com.bbk.appstore".equals(intent.getPackage())) {
                        intent.setPackage("com.android.vending");
                    }
                    param.setResult(null);
                }
            }
        }
    }

    private static final class AdbDialogAutoAllowHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("domestic_block_prompts", false)) return;
            try {
                XposedHelpers.callMethod(param.thisObject, "setWarningConfirmResultSync", Integer.valueOf(2));
                param.setResult(null);
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class BlockGoBackBbkHomeHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("unlock_third_launcher", false)) return;
            if (param.args != null && param.args.length >= 4 && param.args[3] != null) {
                param.setResult(param.args[3]);
            }
        }
    }

    private static final class FlagSecureHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("disable_flag_secure", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class ScreenshotListenersHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("disable_flag_secure", false)) {
                // WindowManagerService#notifyScreenshotListeners(int) returns List<ComponentName> (never null)
                param.setResult(Collections.emptyList());
            }
        }
    }

    private static final class ScreenRecRegisterHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("disable_flag_secure", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class ScreenRecDispatchHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("disable_flag_secure", false)) {
                param.setResult(null);
            }
        }
    }

    private static final class BlockSilentRebootHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("block_silent_reboot", false)) return;
            if (param.args == null || param.args.length < 3) return;
            String reason = param.args[1] instanceof String ? (String) param.args[1] : "";
            boolean confirm = param.args[2] instanceof Boolean && ((Boolean) param.args[2]).booleanValue();
            if (confirm) return;
            String low = reason.toLowerCase();
            if (low.contains("silent") || low.contains("unattended") || low.contains("ota")
                    || low.contains("ab-update") || low.contains("recovery-update")
                    || low.contains("vivo_update") || low.contains("bbk_update")) {
                XposedBridge.log(HookEntry.TAG + "Blocked silent/OTA reboot (reason=" + reason + ")");
                param.setResult(null);
            }
        }
    }

    private static final class StrongAuthTimeoutHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("strongauth_72h", false)) {
                param.setResult(Long.valueOf(EXTENDED_AUTH_TIMEOUT_MS));
            }
        }
    }

    private static final class StrongAuthIdleSkipHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("strongauth_72h", false)) {
                param.setResult(null);
            }
        }
    }

    private static final class MultiFreeformHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("multi_freeform", false)) {
                param.setResult(Integer.valueOf(MAX_FREEFORM_WINDOWS));
            }
        }
    }

    private static final class BgNetNotifyHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("disable_bg_net_restrict", false)) {
                if (param.args != null && param.args.length > 0 && Boolean.TRUE.equals(param.args[0])) {
                    param.args[0] = Boolean.FALSE;
                }
            }
        }
    }

    private static final class BgNetAllowDefaultHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("disable_bg_net_restrict", false)) {
                param.setResult(Boolean.TRUE);
            }
        }
    }

    private static final class UniversalBadgeHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("universal_badge", false)) {
                param.setResult(Boolean.TRUE);
            }
        }
    }

    private static final class SysNotifUnlockLockedHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("sys_notif_unlock", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class SysNotifUnlockChannelHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("sys_notif_unlock", false)) return;
            Object res = param.getResult();
            if (res instanceof NotificationChannel) {
                try {
                    XposedHelpers.callMethod(res, "setBlockable", Boolean.TRUE);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static final class FixChatBubblesHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("fix_chat_bubbles", false)) return;
            if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
            try {
                Object record = param.args[0];
                Object notifObj = XposedHelpers.callMethod(record, "getNotification");
                if (!(notifObj instanceof Notification)) return;
                Notification notif = (Notification) notifObj;
                ContentResolver cr = ConfigStore.getResolver();
                boolean bubblesEnabled = false;
                if (cr != null) {
                    try {
                        bubblesEnabled = Settings.Secure.getInt(cr, "notification_bubbles", 0) == 1;
                    } catch (Throwable ignored) {
                    }
                }
                if (bubblesEnabled) {
                    // User enabled Android Chat Bubbles: keep FLAG_BUBBLE & allowBubble intact,
                    // only clear FLAG_SUPPRESS_NOTIFICATION (0x2) so status icon / Island / banner aren't swallowed.
                    Notification.BubbleMetadata bm = notif.getBubbleMetadata();
                    if (bm != null) {
                        try {
                            int flags = ((Integer) XposedHelpers.callMethod(bm, "getFlags")).intValue();
                            if ((flags & 0x2) != 0) {
                                XposedHelpers.callMethod(bm, "setFlags", Integer.valueOf(flags & ~0x2));
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    return;
                }
                // System Bubbles disabled: strip phantom FLAG_BUBBLE & metadata flags so Heads-Up works on CN ROM.
                if ((notif.flags & FLAG_BUBBLE) != 0) {
                    notif.flags = notif.flags & ~FLAG_BUBBLE;
                    try {
                        XposedHelpers.callMethod(record, "setAllowBubble", Boolean.FALSE);
                    } catch (Throwable ignored) {
                    }
                }
                Notification.BubbleMetadata bm = notif.getBubbleMetadata();
                if (bm != null) {
                    try {
                        int flags = ((Integer) XposedHelpers.callMethod(bm, "getFlags")).intValue();
                        XposedHelpers.callMethod(bm, "setFlags", Integer.valueOf(flags & ~0x3));
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class UnlockCnGmsAddFeatureHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("unlock_cn_gms", false)) return;
            if (param.args != null && param.args.length > 0 && param.args[0] instanceof String) {
                String name = (String) param.args[0];
                if (FEAT_CN_GMS.equals(name) || FEAT_SERVICES_UPDATER.equals(name)) {
                    param.setResult(null);
                }
            }
        }
    }

    private static final class UnlockCnGmsGetFeaturesHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("unlock_cn_gms", false)) return;
            Object res = param.getResult();
            if (res instanceof ArrayMap) {
                ArrayMap<?, ?> map = (ArrayMap<?, ?>) res;
                map.remove(FEAT_CN_GMS);
                map.remove(FEAT_SERVICES_UPDATER);
            }
        }
    }

    private static final class IslandPermissionHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_all_apps", false)) return;
            String pkg = (param.args != null && param.args.length > 0 && param.args[0] instanceof String)
                    ? (String) param.args[0] : null;
            if (pkg == null) return;
            Set<String> allow = ConfigStore.getPkgList("island_allow_pkgs", null);
            if (allow.isEmpty() || allow.contains(pkg)) {
                param.setResult(Boolean.TRUE);
            }
        }
    }

    private static final class CtsPackageHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("circle_to_search", false)) {
                param.setResult("com.google.android.googlequicksearchbox");
            }
        }
    }
}
