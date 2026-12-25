package com.haicu256.originos5.companion.hooks;

import android.service.notification.StatusBarNotification;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SystemUI & SystemUIPlugin hooks (OriginOS 5):
 * - hide_dev_mode (hide OriginOS red Developer Mode hood banner)
 * - clipboard_overlay (restore native Android 15 floating clipboard preview chip)
 * - headsup_block (suppress heads-up banners for user-selected packages)
 * - wifi_flow_info (keep data/Wi-Fi flow display enabled in NetworkFlowController)
 * - keep_lockscreen_notif (keep unread notifications on lockscreen after unlock)
 * - island_spring_os7 (OS7 bouncy spring physics for Origin Island capsules)
 * - island_all_apps (SuperX policy bypass + native Island capsule synthesis above YouTube/Music)
 * - universal_badge & sys_notif_unlock (SystemUIPlugin side, hooked dynamically via ClassLoader bridge)
 */
public final class SystemUiHooks {
    private static final String CLS_ISLAND_SPRING = "com.vivo.island.animation.IslandAnimConfigsCommon";
    private static final String CLS_SUPERX_POLICY = "com.vivo.systemuiplugin.notification.superx.policy.VivoSuperXNotificationPolicy";
    private static final String CLS_SUPERX_SETTINGS = "com.vivo.systemuiplugin.superx.SuperXSettingsManager";
    private static final String CLS_NOTIF_OPS_PLUGIN = "com.vivo.systemuiplugin.systemui.statusbar.notification.NotificationOpsManagerPlugin";
    private static final String CLS_PLUGIN_LISTENER = "com.vivo.systemuiplugin.systemui.statusbar.notification.PluginNotificationListenerImpl";
    private static final String CLS_SUPERX_CAPSULE = "com.vivo.systemuiplugin.superx.statusbar.SuperXCapsuleDataController";
    private static final String CLS_AI_LAUNCHER = SystemUiAiButtonHooks.CLS_AI_LAUNCHER_VIEW;
    private static final String CLS_QS_SEEKBAR = HbmSliderVisualHooks.CLS_QS_SEEKBAR;
    private static final String CLS_NLP = "com.android.systemui.statusbar.phone.NotificationListenerWithPlugins";
    private static final String CLS_MEDIA_COORD_FILTER = "com.android.systemui.statusbar.notification.collection.coordinator.MediaCoordinator$1";
    private static final String CLS_MEDIA_COORD = "com.android.systemui.statusbar.notification.collection.coordinator.MediaCoordinator";

    private static volatile Constructor<?> sDecisionImplCtor;
    private static volatile Class<?> sNotifEntryCls;
    private static volatile Field sBelongToKeyguardField;
    private static volatile Field sEntrySbnField;
    private static volatile int sSuperXNoNeedShow = -1;

    private static final Set<Class<?>> sHookedPluginClasses =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>()));
    private static final AtomicInteger sPluginClassHits = new AtomicInteger(0);

    private SystemUiHooks() {}

    public static int initSystemUi(ClassLoader cl) {
        int count = 0;

        // 1. Hide Dev Mode red hood
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.systemui.statusbar.hood.DevelopModeHoodData", "isSupport", new HideDevModeHook());
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.systemui.statusbar.hood.DevelopModeHoodData", "checkVisibility", new HideDevModeHook());

        // 2. Native Android 15 Clipboard Overlay
        count += SystemSecurityHooks.hookAll(cl, "com.android.systemui.clipboardoverlay.ClipboardListener", "shouldSuppressOverlay", new ClipboardOverlayHook());
        count += SystemSecurityHooks.hookAll(cl, "com.android.systemui.clipboardoverlay.ClipboardListener", "shouldShowToast", new ClipboardOverlayHook());

        // 3. Per-App Heads-Up Block & Island-Only (No Banner) — hooks both OriginOS 5 active
        //    NotificationInterruptStateProviderImpl and AOSP VisualInterruptionDecisionProviderImpl
        try {
            Class<?> entryCls0 = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.collection.NotificationEntry", cl);
            if (entryCls0 != null) {
                sEntrySbnField = MultiAudioHooks.findField(entryCls0, "mSbn");
            }
        } catch (Throwable ignored) {}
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
                "com.android.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderImpl",
                "checkHeadsUp", new LegacyHeadsUpBlockHook());
        count += SystemSecurityHooks.hookAll(cl,
                "com.android.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderImpl",
                "notShowSuperXHeadsUp", new SuperXNotShowHeadsUpHook());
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

        // 5. Keep Lockscreen Notifications (OriginOS 5)
        try {
            Class<?> entryCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.collection.NotificationEntry", cl);
            if (entryCls != null) {
                sNotifEntryCls = entryCls;
                sBelongToKeyguardField = MultiAudioHooks.findField(entryCls, "mBelongToKeyguard");
            }
        } catch (Throwable ignored) {}
        count += SystemSecurityHooks.hookAll(cl,
                "com.android.systemui.statusbar.notification.interruption.VivoKeyguardNotificationVisibilityProviderImpl",
                "vivoKeyguardNotificationFilter", new KeepLockscreenFilterHook());
        count += SystemSecurityHooks.hookAll(cl,
                "com.android.systemui.statusbar.notification.collection.coordinator.KeyguardCoordinator$unseenNotifFilter$1",
                "shouldFilterOut", new UnseenNotifFilterHook());

        // 6. OS 5 Direct NotificationListenerWithPlugins bridge (catches SystemUIPlugin ClassLoader & notifications cleanly)
        count += hookNotificationListenerWithPlugins(cl);

        // 7. MediaCoordinator duplicate 3rd-party music card dedup (when Music Island is active)
        count += hookMediaCoordinatorDedup(cl);

        // 8. Dynamic ClassLoader bridge for SystemUIPlugin.apk loaded inside com.android.systemui
        try {
            Method loadClassM = ClassLoader.class.getDeclaredMethod("loadClass", String.class, boolean.class);
            XposedBridge.hookMethod(loadClassM, new PluginClassLoaderBridgeHook());
            count++;
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "SKIP PluginClassLoaderBridge: " + t);
        }

        // 9. v3.2.0 SystemUI hooks: Universal Badge OS5, StatusBar Double-Tap, Random PIN Pad, Compact Call Banner
        count += UniversalBadgeHooks.initSystemUi(cl);
        count += StatusBarDoubleTapHooks.init(cl);
        count += RandomPinPadHooks.init(cl);
        count += CompactCallHeadsUpHooks.init(cl);
        count += HbmSliderVisualHooks.initSystemUi(cl);

        return count;
    }

    private static int hookNotificationListenerWithPlugins(final ClassLoader sysUiCl) {
        Class<?> nlpCls = XposedHelpers.findClassIfExists(CLS_NLP, sysUiCl);
        if (nlpCls == null) return 0;
        int count = 0;
        Method[] methods = nlpCls.getDeclaredMethods();
        for (int i = 0; i < methods.length; i++) {
            Method m = methods[i];
            String n = m.getName();
            Class<?>[] pt = m.getParameterTypes();
            try {
                if ("onPluginConnected".equals(n) && pt.length == 2) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length < 2) return;
                            Object ctrl = param.args[0];
                            if (param.args[1] instanceof android.content.Context) {
                                IslandAllAppsHooks.setPluginContext((android.content.Context) param.args[1]);
                            }
                            if (ctrl != null) {
                                ClassLoader pcl = ctrl.getClass().getClassLoader();
                                if (pcl != null && pcl != sysUiCl) {
                                    initSystemUiPlugin(pcl);
                                }
                            }
                        }
                    });
                    count++;
                } else if ("onPluginNotificationPosted".equals(n) && pt.length >= 1
                        && StatusBarNotification.class.isAssignableFrom(pt[0])) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!ConfigStore.isEnabled("island_all_apps", false)) return;
                            if (param.args != null && param.args.length >= 1
                                    && param.args[0] instanceof StatusBarNotification) {
                                IslandAllAppsHooks.handleNotificationPosted((StatusBarNotification) param.args[0], null);
                            }
                        }
                    });
                    count++;
                } else if ("onPluginNotificationRemoved".equals(n) && pt.length >= 1
                        && StatusBarNotification.class.isAssignableFrom(pt[0])) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length >= 1
                                    && param.args[0] instanceof StatusBarNotification) {
                                IslandAllAppsHooks.handleNotificationRemoved((StatusBarNotification) param.args[0], null);
                            }
                        }
                    });
                    count++;
                }
            } catch (Throwable ignored) {}
        }
        return count;
    }

    private static int hookMediaCoordinatorDedup(ClassLoader cl) {
        Class<?> filterCls = XposedHelpers.findClassIfExists(CLS_MEDIA_COORD_FILTER, cl);
        if (filterCls == null) return 0;
        final Class<?> coordCls = XposedHelpers.findClassIfExists(CLS_MEDIA_COORD, cl);
        final Field this0F = MultiAudioHooks.findField(filterCls, "this$0");
        final Class<?> entryCls = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.notification.collection.NotificationEntry", cl);
        final Field entrySbnF = entryCls != null ? MultiAudioHooks.findField(entryCls, "mSbn") : null;
        int count = 0;
        Method[] methods = filterCls.getDeclaredMethods();
        for (int i = 0; i < methods.length; i++) {
            Method m = methods[i];
            if ("shouldFilterOut".equals(m.getName()) && m.getParameterTypes().length == 2
                    && m.getReturnType() == boolean.class) {
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(param.getResult())) return;
                            if (!ConfigStore.isEnabled("island_all_apps", false)
                                    || !ConfigStore.isEnabled("island_music", false)) {
                                return;
                            }
                            if (coordCls != null && this0F != null && param.thisObject != null) {
                                try {
                                    Object owner = this0F.get(param.thisObject);
                                    if (owner != null && !coordCls.isInstance(owner)) return;
                                } catch (Throwable ignored) {}
                            }
                            if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
                            StatusBarNotification sbn = null;
                            try {
                                if (entrySbnF != null) {
                                    Object o = entrySbnF.get(param.args[0]);
                                    if (o instanceof StatusBarNotification) sbn = (StatusBarNotification) o;
                                }
                                if (sbn == null) {
                                    Object o = XposedHelpers.callMethod(param.args[0], "getSbn");
                                    if (o instanceof StatusBarNotification) sbn = (StatusBarNotification) o;
                                }
                            } catch (Throwable ignored) {}
                            if (sbn == null || sbn.getNotification() == null) return;
                            String pkg = sbn.getPackageName();
                            if (pkg != null && !"com.vivo.musicwidgetmix".equals(pkg)
                                    && IslandAllAppsHooks.isMediaNotificationPublic(pkg, sbn.getNotification())) {
                                Set<String> musicPkgs = ConfigStore.getPkgList("music_island_pkgs", null);
                                if (musicPkgs.isEmpty() || musicPkgs.contains(pkg)) {
                                    param.setResult(Boolean.TRUE);
                                }
                            }
                        }
                    });
                    count++;
                } catch (Throwable ignored) {}
            }
        }
        return count;
    }

    public static int initSystemUiPlugin(ClassLoader cl) {
        int count = 0;
        count += hookPluginClassIfMatch(XposedHelpers.findClassIfExists(CLS_ISLAND_SPRING, cl));
        count += hookPluginClassIfMatch(XposedHelpers.findClassIfExists(CLS_SUPERX_POLICY, cl));
        count += hookPluginClassIfMatch(XposedHelpers.findClassIfExists(CLS_SUPERX_SETTINGS, cl));
        count += hookPluginClassIfMatch(XposedHelpers.findClassIfExists(CLS_NOTIF_OPS_PLUGIN, cl));
        count += hookPluginClassIfMatch(XposedHelpers.findClassIfExists(CLS_PLUGIN_LISTENER, cl));
        count += hookPluginClassIfMatch(XposedHelpers.findClassIfExists(CLS_SUPERX_CAPSULE, cl));
        count += hookPluginClassIfMatch(XposedHelpers.findClassIfExists(CLS_AI_LAUNCHER, cl));
        count += hookPluginClassIfMatch(XposedHelpers.findClassIfExists(CLS_QS_SEEKBAR, cl));
        return count;
    }

    static int hookPluginClassIfMatch(Class<?> cls) {
        if (cls == null) return 0;
        String name = cls.getName();
        int count = 0;
        if (CLS_ISLAND_SPRING.equals(name)) {
            if (!sHookedPluginClasses.add(cls)) return 0;
            count += hookDeclared(cls, "updateMainCapsuleSpring", new IslandMainSpringHook());
            count += hookDeclared(cls, "springConfigAppToIsland", new IslandAppToIslandSpringHook());
            count += hookDeclared(cls, "springConfigIslandToApp", new IslandToAppSpringHook());
            count += hookDeclared(cls, "updateSubCapsuleSpring", new IslandSubSpringHook());
            sPluginClassHits.incrementAndGet();
        } else if (CLS_SUPERX_POLICY.equals(name)) {
            if (!sHookedPluginClasses.add(cls)) return 0;
            try {
                Field fNoShow = cls.getDeclaredField("DECISION_NO_NEED_SHOW");
                fNoShow.setAccessible(true);
                sSuperXNoNeedShow = fNoShow.getInt(null);
            } catch (Throwable ignored) {}
            count += hookDeclared(cls, "shouldFilterOut", new IslandFilterHook());
            count += hookDeclared(cls, "shouldHeadsUp", new SuperXPolicyHeadsUpHook());
            sPluginClassHits.incrementAndGet();
        } else if (CLS_SUPERX_SETTINGS.equals(name)) {
            if (!sHookedPluginClasses.add(cls)) return 0;
            count += hookDeclared(cls, "isSuperXEnabled", new SuperXEnabledHook());
            sPluginClassHits.incrementAndGet();
        } else if (CLS_NOTIF_OPS_PLUGIN.equals(name)) {
            if (!sHookedPluginClasses.add(cls)) return 0;
            count += hookDeclared(cls, "canForceOpenSwitch", new UniversalBadgePluginHook());
            count += hookDeclared(cls, "isUnBlockable", new SysNotifUnlockPluginHook());
            sPluginClassHits.incrementAndGet();
        } else if (CLS_PLUGIN_LISTENER.equals(name)) {
            if (!sHookedPluginClasses.add(cls)) return 0;
            count += IslandAllAppsHooks.hookListenerClass(cls);
            sPluginClassHits.incrementAndGet();
        } else if (CLS_SUPERX_CAPSULE.equals(name)) {
            if (!sHookedPluginClasses.add(cls)) return 0;
            count += IslandAllAppsHooks.hookCapsuleControllerClass(cls);
            sPluginClassHits.incrementAndGet();
        } else if (CLS_AI_LAUNCHER.equals(name)) {
            if (!sHookedPluginClasses.add(cls)) return 0;
            count += SystemUiAiButtonHooks.hookAiLauncherClass(cls);
            sPluginClassHits.incrementAndGet();
        } else if (CLS_QS_SEEKBAR.equals(name)) {
            if (!sHookedPluginClasses.add(cls)) return 0;
            count += HbmSliderVisualHooks.hookQsSeekBarClass(cls);
            sPluginClassHits.incrementAndGet();
        }
        if (count > 0) {
            XposedBridge.log(HookEntry.TAG + "Plugin hooked " + cls.getSimpleName() + " (" + count + ")");
        }
        return count;
    }

    private static int hookDeclared(Class<?> cls, String methodName, XC_MethodHook cb) {
        int n = 0;
        try {
            Method[] methods = cls.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                if (methodName.equals(methods[i].getName())) {
                    XposedBridge.hookMethod(methods[i], cb);
                    n++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR hookDeclared " + cls.getSimpleName() + "#" + methodName + ": " + t);
        }
        return n;
    }

    private static final class PluginClassLoaderBridgeHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (sPluginClassHits.get() >= 8) return;
            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof String)) return;
            String name = (String) param.args[0];
            if (!name.startsWith("com.vivo.systemuiplugin.") && !name.startsWith("com.vivo.island.")) {
                return;
            }
            Object res = param.getResult();
            if (res instanceof Class) {
                hookPluginClassIfMatch((Class<?>) res);
            }
        }
    }

    private static final class KeepLockscreenFilterHook extends XC_MethodHook {
        private static final String EXTRA_RESTORE = "o5hf_restore_kg";

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("keep_lockscreen_notif", false)) return;
            if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
            Class<?> entryCls = sNotifEntryCls;
            Field f = sBelongToKeyguardField;
            Object entry = param.args[0];
            if (entryCls == null || f == null || !entryCls.isInstance(entry)) return;
            try {
                if (!f.getBoolean(entry)) {
                    f.setBoolean(entry, true);
                    param.setObjectExtra(EXTRA_RESTORE, Boolean.TRUE);
                }
            } catch (Throwable ignored) {}
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (Boolean.TRUE.equals(param.getObjectExtra(EXTRA_RESTORE))) {
                try {
                    Field f = sBelongToKeyguardField;
                    if (f != null && param.args != null && param.args.length >= 1 && param.args[0] != null) {
                        f.setBoolean(param.args[0], false);
                    }
                } catch (Throwable ignored) {}
            }
        }
    }

    private static final class UnseenNotifFilterHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("keep_lockscreen_notif", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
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

    private static StatusBarNotification extractSbnFromEntry(Object entry) {
        if (entry == null) return null;
        if (entry instanceof StatusBarNotification) return (StatusBarNotification) entry;
        try {
            Field f = sEntrySbnField;
            if (f != null) {
                Object o = f.get(entry);
                if (o instanceof StatusBarNotification) return (StatusBarNotification) o;
            }
        } catch (Throwable ignored) {}
        try {
            Object o = XposedHelpers.callMethod(entry, "getSbn");
            if (o instanceof StatusBarNotification) return (StatusBarNotification) o;
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean shouldSuppressHeadsUp(StatusBarNotification sbn) {
        if (sbn == null) return false;
        if (!ConfigStore.isEnabled("headsup_block", false)) return false;
        // Always spare incoming calls (incl. VoIP CallStyle), alarms, and full-screen intents across all modes
        if (IslandAllAppsHooks.isCallOrAlarmOrFsi(sbn)) return false;
        String mode = ConfigStore.getString("headsup_mode", "island_only");
        if ("per_app".equals(mode) || "both".equals(mode)) {
            String pkg = sbn.getPackageName();
            if (pkg != null) {
                Set<String> blocked = ConfigStore.getPkgList("headsup_block_pkgs", null);
                if (!blocked.isEmpty() && blocked.contains(pkg)) {
                    return true;
                }
            }
        }
        if ("island_only".equals(mode) || "both".equals(mode)) {
            return IslandAllAppsHooks.shouldSuppressBannerForIsland(sbn);
        }
        return false;
    }

    private static final class LegacyHeadsUpBlockHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
            StatusBarNotification sbn = extractSbnFromEntry(param.args[0]);
            if (shouldSuppressHeadsUp(sbn)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class SuperXNotShowHeadsUpHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof StatusBarNotification)) {
                return;
            }
            if (shouldSuppressHeadsUp((StatusBarNotification) param.args[0])) {
                param.setResult(Boolean.TRUE);
            }
        }
    }

    private static final class SuperXPolicyHeadsUpHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (sSuperXNoNeedShow < 0) return;
            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof StatusBarNotification)) {
                return;
            }
            if (shouldSuppressHeadsUp((StatusBarNotification) param.args[0])) {
                param.setResult(Integer.valueOf(sSuperXNoNeedShow));
            }
        }
    }

    private static final class HeadsUpBlockHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (sDecisionImplCtor == null || param.args == null || param.args.length < 1 || param.args[0] == null) {
                return;
            }
            try {
                StatusBarNotification sbn = extractSbnFromEntry(param.args[0]);
                if (shouldSuppressHeadsUp(sbn)) {
                    param.setResult(sDecisionImplCtor.newInstance(Boolean.FALSE, "o5hf_headsup_suppress"));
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
