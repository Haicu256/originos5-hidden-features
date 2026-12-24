package com.haicu256.originos5.companion.hooks;

import android.app.Notification;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.widget.ImageView;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Compact Incoming VoIP Call Heads-Up Banner (package: com.android.systemui, OriginOS 5):
 * - Converts incoming VoIP calls (Zalo, Messenger, Telegram, WhatsApp, CallStyle...) into a compact
 *   top Heads-Up banner when screen is awake & unlocked instead of full-screen takeover.
 * - Preserves floating call banner after closing Notification Shade.
 * - Horizontal swipe hides the floating banner while keeping the ongoing call in the Shade.
 * - Disables accidental Freeform drag-launch on incoming call rows & matches Vivo chevron style.
 */
public final class CompactCallHeadsUpHooks {
    private static final Set<String> KNOWN_VOIP_PKGS = new HashSet<String>(Arrays.asList(
            "com.zing.zalo",
            "com.facebook.orca",
            "com.facebook.mlite",
            "com.facebook.katana",
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.thunderdog.challegram",
            "com.whatsapp",
            "com.whatsapp.w4b",
            "com.viber.voip",
            "com.discord",
            "jp.naver.line.android",
            "com.tencent.mm",
            "com.microsoft.teams",
            "com.skype.raider",
            "us.zoom.videomeetings",
            "com.google.android.apps.tachyon",
            "org.thoughtcrime.securesms",
            "com.instagram.android",
            "com.snapchat.android"
    ));

    private static final Set<String> EXCLUDED_PKGS = new HashSet<String>(Arrays.asList(
            "com.android.deskclock",
            "com.google.android.deskclock",
            "com.android.BBKClock",
            "com.vivo.alarmclock"
    ));

    private static volatile Field sPmField;
    private static volatile Field sSbStateCtrlField;
    private static volatile Method sIsDreamingM;
    private static volatile Method sIsDozingM;
    private static volatile Method sGetStateM;
    private static volatile Field sEntrySbnF;
    private static volatile Field sEntryKeyF;
    private static volatile Field sEntryRowF;
    private static volatile Object sNoFsiToHun;

    private static volatile Object sHunMgr;
    private static volatile Field sHunMapF;
    private static volatile Field sHunEntryF;
    private static volatile Field sHunPipelineF;
    private static volatile Field sHunExpandedF;
    private static volatile Method sHunShowM;
    private static volatile Method sHunRemoveM;

    private static volatile Field sRowEntryF;
    private static volatile Field sRowIsHunF;
    private static volatile Field sRowUserReleaseF;
    private static volatile Field sRowHunMgrF;

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final Set<String> sUserDismissed =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final ConcurrentHashMap<String, Object> sShadeUnpinned =
            new ConcurrentHashMap<String, Object>();

    private CompactCallHeadsUpHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;
        count += hookInterruptProvider(cl);
        count += hookHeadsUpManagerOs5(cl);
        count += hookExpandableRow(cl);
        count += hookSwipeHelper(cl);
        count += hookCallExpandButton(cl);
        return count;
    }

    private static int hookInterruptProvider(ClassLoader cl) {
        int count = 0;
        try {
            Class<?> provCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderImpl", cl);
            Class<?> entryCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.collection.NotificationEntry", cl);
            Class<?> decCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.interruption.NotificationInterruptStateProvider$FullScreenIntentDecision", cl);
            if (provCls == null || entryCls == null || decCls == null) return 0;

            sPmField = MultiAudioHooks.findField(provCls, "mPowerManager");
            sSbStateCtrlField = MultiAudioHooks.findField(provCls, "mStatusBarStateController");
            sEntrySbnF = MultiAudioHooks.findField(entryCls, "mSbn");
            sEntryKeyF = MultiAudioHooks.findField(entryCls, "mKey");
            sEntryRowF = MultiAudioHooks.findField(entryCls, "row");

            Object[] consts = decCls.getEnumConstants();
            if (consts != null) {
                for (int i = 0; i < consts.length; i++) {
                    if (consts[i] instanceof Enum && "NO_FSI_EXPECTED_TO_HUN".equals(((Enum<?>) consts[i]).name())) {
                        sNoFsiToHun = consts[i];
                        break;
                    }
                }
            }
            if (sNoFsiToHun == null) return 0;

            try {
                Method checkHun = provCls.getDeclaredMethod("checkHeadsUp", entryCls, boolean.class);
                XposedBridge.hookMethod(checkHun, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ConfigStore.isEnabled("compact_call_banner", false)) return;
                        if (isAwakeUnlocked(param.thisObject) && isIncomingCall(param.args[0])) {
                            param.setResult(Boolean.TRUE);
                        }
                    }
                });
                count++;
            } catch (Throwable ignored) {}

            try {
                Method getFsi = provCls.getDeclaredMethod("getFullScreenIntentDecision", entryCls);
                XposedBridge.hookMethod(getFsi, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ConfigStore.isEnabled("compact_call_banner", false)) return;
                        if (sNoFsiToHun != null && isAwakeUnlocked(param.thisObject) && isIncomingCall(param.args[0])) {
                            param.setResult(sNoFsiToHun);
                        }
                    }
                });
                count++;
            } catch (Throwable ignored) {}
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR CompactCall interrupt: " + t);
        }
        return count;
    }

    private static int hookHeadsUpManagerOs5(ClassLoader cl) {
        int count = 0;
        try {
            Class<?> entryCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.collection.NotificationEntry", cl);
            Class<?> baseCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.policy.BaseHeadsUpManager", cl);
            Class<?> phoneCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.phone.HeadsUpManagerPhone", cl);
            Class<?> hunEntryCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.policy.BaseHeadsUpManager$HeadsUpEntry", cl);
            if (entryCls == null || baseCls == null || hunEntryCls == null) return 0;

            Class<?> targetCls = phoneCls != null ? phoneCls : baseCls;
            sHunMapF = MultiAudioHooks.findField(targetCls, "mHeadsUpEntryMap");
            sHunPipelineF = MultiAudioHooks.findField(targetCls, "mNotifPipeline");
            sHunExpandedF = MultiAudioHooks.findField(targetCls, "mIsExpanded");
            sHunEntryF = MultiAudioHooks.findField(hunEntryCls, "mEntry");

            try {
                sHunShowM = targetCls.getDeclaredMethod("showNotification", entryCls);
                sHunShowM.setAccessible(true);
            } catch (Throwable ignored) {
                try {
                    sHunShowM = baseCls.getDeclaredMethod("showNotification", entryCls);
                    sHunShowM.setAccessible(true);
                } catch (Throwable ignored2) {}
            }

            try {
                sHunRemoveM = targetCls.getDeclaredMethod("removeNotification", String.class, boolean.class, boolean.class);
                sHunRemoveM.setAccessible(true);
            } catch (Throwable ignored) {
                try {
                    sHunRemoveM = baseCls.getDeclaredMethod("removeNotification", String.class, boolean.class);
                    sHunRemoveM.setAccessible(true);
                } catch (Throwable ignored2) {}
            }

            if (sHunShowM != null) {
                XposedBridge.hookMethod(sHunShowM, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        sHunMgr = param.thisObject;
                        if (ConfigStore.isEnabled("compact_call_banner", false)
                                && param.args != null && param.args.length >= 1
                                && isIncomingCall(param.args[0])) {
                            String k = extractKey(param.args[0]);
                            if (k != null) {
                                sUserDismissed.remove(k);
                                sShadeUnpinned.remove(k);
                            }
                        }
                    }
                });
                count++;
            }

            try {
                Method unpin = baseCls.getDeclaredMethod("unpinAll", boolean.class);
                XposedBridge.hookMethod(unpin, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        sHunMgr = param.thisObject;
                        if (ConfigStore.isEnabled("compact_call_banner", false) && param.thisObject != null) {
                            captureCallsBeforeUnpin(param.thisObject);
                        }
                    }
                });
                count++;
            } catch (Throwable ignored) {}

            if (phoneCls != null) {
                try {
                    Method onExp = phoneCls.getDeclaredMethod("onShadeOrQsExpanded", Boolean.class);
                    XposedBridge.hookMethod(onExp, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            boolean was = readBoolField(sHunExpandedF, param.thisObject);
                            param.setObjectExtra("o5hf_was_exp", Boolean.valueOf(was));
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!ConfigStore.isEnabled("compact_call_banner", false) || param.thisObject == null) return;
                            boolean was = Boolean.TRUE.equals(param.getObjectExtra("o5hf_was_exp"));
                            boolean now = readBoolField(sHunExpandedF, param.thisObject);
                            if (was && !now && !sShadeUnpinned.isEmpty()) {
                                sHunMgr = param.thisObject;
                                sMainHandler.postDelayed(new RestoreCallsRunnable(param.thisObject), 160L);
                            }
                        }
                    });
                    count++;
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR CompactCall hunMgr: " + t);
        }
        return count;
    }

    private static int hookExpandableRow(ClassLoader cl) {
        try {
            Class<?> rowCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", cl);
            if (rowCls == null) return 0;
            sRowEntryF = MultiAudioHooks.findField(rowCls, "mEntry");
            sRowIsHunF = MultiAudioHooks.findField(rowCls, "mIsHeadsUp");
            sRowUserReleaseF = MultiAudioHooks.findField(rowCls, "mUserReleaseHeadsUp");
            sRowHunMgrF = MultiAudioHooks.findField(rowCls, "mHeadsUpManager");
            Method sf = rowCls.getDeclaredMethod("supportFreeFormMode");
            XposedBridge.hookMethod(sf, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!ConfigStore.isEnabled("compact_call_banner", false)) return;
                    Object entry = readObjField(sRowEntryF, param.thisObject);
                    if (isIncomingCall(entry)) param.setResult(Boolean.FALSE);
                }
            });
            return 1;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int hookSwipeHelper(ClassLoader cl) {
        int count = 0;
        try {
            Class<?> swipeCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.stack.NotificationSwipeHelper", cl);
            final Class<?> rowCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", cl);
            if (swipeCls == null || rowCls == null) return 0;

            XC_MethodHook cb = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!ConfigStore.isEnabled("compact_call_banner", false)) return;
                    if (param.args != null && param.args.length >= 1 && param.args[0] instanceof View) {
                        if (handleCallSwipe((View) param.args[0], rowCls)) {
                            param.setResult(null);
                        }
                    }
                }
            };
            try {
                XposedBridge.hookMethod(swipeCls.getDeclaredMethod("dismiss", View.class, float.class), cb);
                count++;
            } catch (Throwable ignored) {}
            try {
                XposedBridge.hookMethod(swipeCls.getDeclaredMethod("dismissChild", View.class, float.class, boolean.class), cb);
                count++;
            } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
        return count;
    }

    private static int hookCallExpandButton(ClassLoader cl) {
        try {
            Class<?> wrapCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.row.wrapper.NotificationCallTemplateViewWrapper", cl);
            Class<?> rowCls = XposedHelpers.findClassIfExists(
                    "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", cl);
            if (wrapCls == null || rowCls == null) return 0;
            final Field btnF = MultiAudioHooks.findField(wrapCls, "expandBtn");
            if (btnF == null) return 0;
            Method onUpd = wrapCls.getDeclaredMethod("onContentUpdated", rowCls);
            XposedBridge.hookMethod(onUpd, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!ConfigStore.isEnabled("compact_call_banner", false)) return;
                    Object b = readObjField(btnF, param.thisObject);
                    if (b instanceof View) {
                        View btn = (View) b;
                        styleExpandBtn(btn);
                        btn.post(new StyleBtnRunnable(btn));
                    }
                }
            });
            return 1;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static void captureCallsBeforeUnpin(Object mgr) {
        Object mapObj = readObjField(sHunMapF, mgr);
        if (!(mapObj instanceof Map)) return;
        for (Object eObj : ((Map<?, ?>) mapObj).entrySet()) {
            Map.Entry<?, ?> e = (Map.Entry<?, ?>) eObj;
            if (!(e.getKey() instanceof String)) continue;
            String key = (String) e.getKey();
            if (sUserDismissed.contains(key)) continue;
            Object entry = readObjField(sHunEntryF, e.getValue());
            if (!isIncomingCall(entry)) continue;
            Object row = readObjField(sEntryRowF, entry);
            if (readBoolField(sRowUserReleaseF, row)) {
                sUserDismissed.add(key);
                sShadeUnpinned.remove(key);
                continue;
            }
            sShadeUnpinned.put(key, entry);
        }
    }

    private static void restoreUnpinnedCalls(Object mgr) {
        if (!ConfigStore.isEnabled("compact_call_banner", false)) {
            sShadeUnpinned.clear();
            return;
        }
        if (readBoolField(sHunExpandedF, mgr)) return;
        Map<String, Object> snap = new HashMap<String, Object>(sShadeUnpinned);
        sShadeUnpinned.clear();
        if (snap.isEmpty() || sHunShowM == null) return;

        Object curMapObj = readObjField(sHunMapF, mgr);
        Map<?, ?> curMap = (curMapObj instanceof Map) ? (Map<?, ?>) curMapObj : null;
        Object pipeline = readObjField(sHunPipelineF, mgr);
        Method getEntryM = null;
        if (pipeline != null) {
            try {
                getEntryM = pipeline.getClass().getMethod("getEntry", String.class);
            } catch (Throwable ignored) {}
        }

        for (Map.Entry<String, Object> e : snap.entrySet()) {
            String key = e.getKey();
            if (sUserDismissed.contains(key)) continue;
            if (curMap != null && curMap.containsKey(key)) continue;
            Object live = e.getValue();
            if (pipeline != null && getEntryM != null) {
                try {
                    live = getEntryM.invoke(pipeline, key);
                } catch (Throwable ignored) {}
            }
            if (live == null || !isIncomingCall(live)) continue;
            try {
                if (sHunShowM.getParameterTypes().length == 2) {
                    sHunShowM.invoke(mgr, live, Boolean.FALSE);
                } else {
                    sHunShowM.invoke(mgr, live);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static boolean handleCallSwipe(final View view, Class<?> rowCls) {
        if (!rowCls.isInstance(view)) return false;
        if (!readBoolField(sRowIsHunF, view)) return false;
        Object entry = readObjField(sRowEntryF, view);
        if (!isIncomingCall(entry)) return false;
        String key = extractKey(entry);
        if (key == null) return false;
        Object mgr = readObjField(sRowHunMgrF, view);
        if (mgr == null) mgr = sHunMgr;
        if (mgr == null || sHunRemoveM == null) return false;

        sUserDismissed.add(key);
        sShadeUnpinned.remove(key);
        try {
            Class<?>[] pt = sHunRemoveM.getParameterTypes();
            if (pt.length == 3 && pt[1] == String.class) {
                sHunRemoveM.invoke(mgr, key, "o5hfSwipeCallHun", Boolean.TRUE);
            } else if (pt.length == 3) {
                sHunRemoveM.invoke(mgr, key, Boolean.TRUE, Boolean.TRUE);
            } else {
                sHunRemoveM.invoke(mgr, key, Boolean.TRUE);
            }
        } catch (Throwable ignored) {}
        view.post(new Runnable() {
            @Override
            public void run() {
                view.setTranslationX(0f);
                view.setAlpha(1f);
            }
        });
        return true;
    }

    private static void styleExpandBtn(View btn) {
        try {
            Object pill = readObjField(MultiAudioHooks.findField(btn.getClass(), "mPillView"), btn);
            if (pill instanceof View) {
                ((View) pill).setBackground(null);
                ((View) pill).setBackgroundTintList(null);
            }
            Object icon = readObjField(MultiAudioHooks.findField(btn.getClass(), "mIconView"), btn);
            if (icon instanceof ImageView) {
                boolean night = (btn.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                        == Configuration.UI_MODE_NIGHT_YES;
                int color = night ? Color.argb(0x99, 0xFF, 0xFF, 0xFF) : Color.argb(0x88, 0x00, 0x00, 0x00);
                ((ImageView) icon).clearColorFilter();
                ((ImageView) icon).setColorFilter(color, PorterDuff.Mode.SRC_IN);
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isAwakeUnlocked(Object providerObj) {
        if (providerObj == null) return false;
        Object pmObj = readObjField(sPmField, providerObj);
        if (!(pmObj instanceof PowerManager) || !((PowerManager) pmObj).isInteractive()) return false;
        Object ctrl = readObjField(sSbStateCtrlField, providerObj);
        if (ctrl == null) return false;
        try {
            if (sIsDreamingM == null) sIsDreamingM = ctrl.getClass().getMethod("isDreaming");
            if (sIsDozingM == null) sIsDozingM = ctrl.getClass().getMethod("isDozing");
            if (sGetStateM == null) sGetStateM = ctrl.getClass().getMethod("getState");
            boolean dreaming = Boolean.TRUE.equals(sIsDreamingM.invoke(ctrl));
            boolean dozing = Boolean.TRUE.equals(sIsDozingM.invoke(ctrl));
            Object stObj = sGetStateM.invoke(ctrl);
            int state = (stObj instanceof Integer) ? ((Integer) stObj).intValue() : 1;
            return !dreaming && !dozing && state != 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isIncomingCall(Object entry) {
        if (entry == null) return false;
        StatusBarNotification sbn = extractSbn(entry);
        if (sbn == null) return false;
        Notification n = sbn.getNotification();
        if (n == null || n.fullScreenIntent == null) return false;
        if (Notification.CATEGORY_ALARM.equals(n.category)) return false;
        String pkg = sbn.getPackageName();
        if (pkg == null || EXCLUDED_PKGS.contains(pkg)) return false;
        if (KNOWN_VOIP_PKGS.contains(pkg)) return true;
        if (Notification.CATEGORY_CALL.equals(n.category)) return true;
        if (n.extras != null) {
            String tmpl = n.extras.getString(Notification.EXTRA_TEMPLATE);
            if (tmpl != null && tmpl.toLowerCase().contains("callstyle")) return true;
        }
        return false;
    }

    private static StatusBarNotification extractSbn(Object entry) {
        Object o = readObjField(sEntrySbnF, entry);
        if (o instanceof StatusBarNotification) return (StatusBarNotification) o;
        try {
            Object r = entry.getClass().getMethod("getSbn").invoke(entry);
            if (r instanceof StatusBarNotification) return (StatusBarNotification) r;
        } catch (Throwable ignored) {}
        return null;
    }

    private static String extractKey(Object entry) {
        Object o = readObjField(sEntryKeyF, entry);
        if (o instanceof String) return (String) o;
        try {
            Object r = entry.getClass().getMethod("getKey").invoke(entry);
            if (r instanceof String) return (String) r;
        } catch (Throwable ignored) {}
        return null;
    }

    private static Object readObjField(Field f, Object obj) {
        if (f == null || obj == null) return null;
        try {
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean readBoolField(Field f, Object obj) {
        if (f == null || obj == null) return false;
        try {
            return f.getBoolean(obj);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class RestoreCallsRunnable implements Runnable {
        private final Object mgr;
        RestoreCallsRunnable(Object mgr) { this.mgr = mgr; }
        @Override
        public void run() { restoreUnpinnedCalls(mgr); }
    }

    private static final class StyleBtnRunnable implements Runnable {
        private final View btn;
        StyleBtnRunnable(View btn) { this.btn = btn; }
        @Override
        public void run() { styleExpandBtn(btn); }
    }
}
