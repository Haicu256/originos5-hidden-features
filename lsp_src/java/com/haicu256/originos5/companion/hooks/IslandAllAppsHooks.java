package com.haicu256.originos5.companion.hooks;

import android.app.Notification;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Atomic Island All-Apps SuperX Synthesizer (SystemUIPlugin inside com.android.systemui):
 * - Converts eligible app notifications (Zalo, Messenger, Telegram, Banking, etc.) into native
 *   OriginOS 5 SuperX Atomic Island capsules without clashing with Music Island (YouTube/Spotify).
 * - Sets island.superx.islandType = 1 (ACTIVE_SUGGESTION, priority 5 > Music=1) and monotonic
 *   notification.superx.newNode so messages pop cleanly above active YouTube/Music capsules and
 *   automatically restore the music capsule after showTime (6s).
 */
public final class IslandAllAppsHooks {
    private static final String KEY_SUPERX_ISLAND = "notification.superx.island";
    private static final String KEY_SUPERX_DISPLAYS = "notification.superx.displays";
    private static final String KEY_SUPERX_NEW_NODE = "notification.superx.newNode";
    private static final String KEY_SYNTH_ISLAND = "o5hf.synthetic.island";
    private static final String KEY_SYNTH_DONE = "o5hf.synthetic.processed";
    private static final int DISPLAYS_ISLAND_AND_STATUSBAR = 272;
    private static final int DEFAULT_SHOW_TIME_SEC = 6;

    private static final String CLS_ISLAND_PROXY = "com.vivo.systemuiplugin.systemui.islands.IslandServiceProxy";
    private static final String CLS_ISLAND_BEAN = "com.vivo.island.bean.IslandDataBean";

    private static final Set<String> EXCLUDED_PKGS = new HashSet<String>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.vivo.systemuiplugin",
            "com.vivo.musicwidgetmix",
            "com.android.providers.downloads",
            "com.android.bluetooth",
            "com.android.nfc",
            "com.vivo.abe",
            "com.vivo.daemonService",
            "com.vivo.pem",
            "com.iqoo.powersaving",
            "com.iqoo.secure"
    ));

    private static final Set<Class<?>> sHookedListenerClasses =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>()));
    private static final Set<Class<?>> sHookedCapsuleClasses =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>()));
    private static final Set<String> sSyntheticKeys =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final AtomicInteger sNodeSeq = new AtomicInteger(1);

    private static volatile ClassLoader sPluginCl;
    private static volatile Context sPluginCtx;

    private IslandAllAppsHooks() {}

    static void setPluginContext(Context ctx) {
        if (ctx != null && sPluginCtx == null) {
            sPluginCtx = ctx;
        }
    }

    static boolean isMediaNotificationPublic(String pkg, Notification notif) {
        if (pkg == null || notif == null) return false;
        Bundle extras = notif.extras != null ? notif.extras : Bundle.EMPTY;
        return isMediaNotification(pkg, notif, extras);
    }

    static boolean isCallOrAlarmOrFsi(StatusBarNotification sbn) {
        if (sbn == null) return false;
        Notification notif = sbn.getNotification();
        if (notif == null) return false;
        if (notif.fullScreenIntent != null) return true;
        if (Notification.CATEGORY_CALL.equals(notif.category)) return true;
        if (Notification.CATEGORY_ALARM.equals(notif.category)) return true;
        Bundle extras = notif.extras;
        if (extras != null) {
            String tmpl = extras.getString(Notification.EXTRA_TEMPLATE);
            if (tmpl != null && tmpl.toLowerCase(Locale.ROOT).contains("callstyle")) return true;
        }
        return false;
    }

    /**
     * Pure, race-free predicate for Island-only Heads-Up suppression:
     * Returns true ONLY when this notification is eligible to display on Origin Island
     * (either native Vivo SuperX Island or synthesized by island_all_apps) AND is not
     * an incoming call, alarm, or full-screen intent.
     * Caller (SystemUiHooks#shouldSuppressHeadsUp) checks headsup_block + headsup_mode.
     */
    static boolean shouldSuppressBannerForIsland(StatusBarNotification sbn) {
        if (sbn == null) return false;
        Notification notif = sbn.getNotification();
        if (notif == null) return false;
        if (isCallOrAlarmOrFsi(sbn)) return false;

        Bundle extras = notif.extras != null ? notif.extras : Bundle.EMPTY;
        String key = sbn.getKey();

        // 1. Native Vivo SuperX Island or already-synthesized Island notification
        if (extras.containsKey(KEY_SUPERX_ISLAND) || (key != null && sSyntheticKeys.contains(key))) {
            return true;
        }

        // 2. Race-free prediction when checkHeadsUp fires before onPluginNotificationPosted
        if (!ConfigStore.isEnabled("island_all_apps", false)) return false;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.isEmpty()) return false;
        if (isMediaNotification(pkg, notif, extras)) return false;
        if (EXCLUDED_PKGS.contains(pkg) || pkg.startsWith("com.qualcomm.")) return false;
        if ((notif.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        if ((notif.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) return false;
        if ((notif.flags & Notification.FLAG_ONGOING_EVENT) != 0) return false;

        Context ctx = resolveContext(sPluginCl);
        if (!isPackageTargeted(ctx, pkg)) return false;

        CharSequence titleCs = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence textCs = extras.getCharSequence(Notification.EXTRA_TEXT);
        String title = titleCs != null ? titleCs.toString().trim() : "";
        String text = textCs != null ? textCs.toString().trim() : "";
        return !title.isEmpty() || !text.isEmpty();
    }

    public static int hookListenerClass(Class<?> listenerCls) {
        if (listenerCls == null || !sHookedListenerClasses.add(listenerCls)) return 0;
        sPluginCl = listenerCls.getClassLoader();
        int count = 0;
        try {
            Method[] methods = listenerCls.getDeclaredMethods();
            ListenerOnCreateHook onCreateCb = new ListenerOnCreateHook();
            NotificationPostedHook postedCb = new NotificationPostedHook(listenerCls.getClassLoader());
            NotificationRemovedHook removedCb = new NotificationRemovedHook(listenerCls.getClassLoader());
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                String name = m.getName();
                int pc = m.getParameterTypes().length;
                if ("onCreate".equals(name)) {
                    XposedBridge.hookMethod(m, onCreateCb);
                    count++;
                } else if ("onNotificationPosted".equals(name) && pc >= 1) {
                    XposedBridge.hookMethod(m, postedCb);
                    count++;
                } else if ("onNotificationRemoved".equals(name) && pc >= 1) {
                    XposedBridge.hookMethod(m, removedCb);
                    count++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR IslandListener: " + t);
        }
        return count;
    }

    public static int hookCapsuleControllerClass(Class<?> capsuleCls) {
        if (capsuleCls == null || !sHookedCapsuleClasses.add(capsuleCls)) return 0;
        sPluginCl = capsuleCls.getClassLoader();
        int count = 0;
        try {
            Field ctxField = MultiAudioHooks.findField(capsuleCls, "mContext");
            CapsuleAddElementHook addCb = new CapsuleAddElementHook(capsuleCls.getClassLoader(), ctxField);
            Method[] methods = capsuleCls.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                Class<?>[] pt = m.getParameterTypes();
                if ("addAtomIslandElementToShow".equals(m.getName())
                        && pt.length == 1
                        && StatusBarNotification.class.isAssignableFrom(pt[0])) {
                    XposedBridge.hookMethod(m, addCb);
                    count++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR IslandCapsule: " + t);
        }
        return count;
    }

    static void handleNotificationPosted(StatusBarNotification sbn, ClassLoader cl) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.isEmpty()) return;
        Notification notif = sbn.getNotification();
        if (notif == null) return;

        Bundle extras = notif.extras;
        if (extras == null) {
            extras = new Bundle();
            notif.extras = extras;
        }
        if (extras.getBoolean(KEY_SYNTH_DONE, false)) return;

        // Never overwrite real first-party Vivo SuperX / Atomic Island notifications
        if (extras.containsKey(KEY_SUPERX_ISLAND) && !extras.getBoolean(KEY_SYNTH_ISLAND, false)) {
            return;
        }

        String key = sbn.getKey();

        // Never clash with native Music Atomic Island (YouTube / YT Music / Spotify handled by MusicIslandHooks)
        if (isMediaNotification(pkg, notif, extras)) {
            if (key != null && sSyntheticKeys.remove(key)) {
                postIslandRemoval(cl != null ? cl : sPluginCl, key);
            }
            return;
        }

        if (EXCLUDED_PKGS.contains(pkg) || pkg.startsWith("com.qualcomm.")) return;
        if ((notif.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        if ((notif.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) return;
        if ((notif.flags & Notification.FLAG_ONGOING_EVENT) != 0) return;

        Context ctx = resolveContext(cl != null ? cl : sPluginCl);
        if (!isPackageTargeted(ctx, pkg)) return;

        CharSequence titleCs = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence textCs = extras.getCharSequence(Notification.EXTRA_TEXT);
        String title = titleCs != null ? titleCs.toString().trim() : "";
        String text = textCs != null ? textCs.toString().trim() : "";
        String summary;
        if (!title.isEmpty() && !text.isEmpty()) {
            summary = title + ": " + text;
        } else if (!title.isEmpty()) {
            summary = title;
        } else if (!text.isEmpty()) {
            summary = text;
        } else {
            return;
        }
        if (summary.length() > 26) {
            summary = summary.substring(0, 25) + "\u2026";
        }

        Icon icon = resolveNotificationIcon(ctx, pkg, notif);
        if (icon == null) return;

        Bundle leftInfo = new Bundle();
        leftInfo.putParcelable("island.superx.leftInfo.icon", icon);

        Bundle rightInfo = new Bundle();
        rightInfo.putCharSequence("island.superx.rightInfo.content", summary);

        Bundle islandBundle = new Bundle();
        islandBundle.putInt("island.superx.leftTemplate", 1);
        islandBundle.putInt("island.superx.rightTemplate", 4);
        islandBundle.putParcelable("island.superx.leftInfo", leftInfo);
        islandBundle.putParcelable("island.superx.rightInfo", rightInfo);
        if (notif.contentIntent != null) {
            islandBundle.putParcelable("island.superx.clickResp", notif.contentIntent);
            islandBundle.putInt("island.superx.islandClick", 1);
        }
        islandBundle.putBoolean("island.superx.permanent", false);
        islandBundle.putBoolean("island.superx.forceShow", true);
        islandBundle.putInt("island.superx.showTime", DEFAULT_SHOW_TIME_SEC);
        // islandType = 1 (ACTIVE_SUGGESTION, priority 5 > Music=1 on OS 5): pops above YouTube/Music
        // and automatically restores the Music pill after showTime.
        islandBundle.putInt("island.superx.islandType", 1);
        islandBundle.putString("island.superx.business", "O5HF_APP");

        extras.putParcelable(KEY_SUPERX_ISLAND, islandBundle);
        extras.putInt(KEY_SUPERX_DISPLAYS, DISPLAYS_ISLAND_AND_STATUSBAR);
        extras.putInt(KEY_SUPERX_NEW_NODE, sNodeSeq.incrementAndGet());
        extras.putBoolean(KEY_SYNTH_ISLAND, true);
        extras.putBoolean(KEY_SYNTH_DONE, true);
        if (key != null) sSyntheticKeys.add(key);
    }

    static void handleNotificationRemoved(StatusBarNotification sbn, ClassLoader cl) {
        if (sbn == null) return;
        String key = sbn.getKey();
        if (key != null && sSyntheticKeys.remove(key)) {
            postIslandRemoval(cl != null ? cl : sPluginCl, key);
        }
    }

    private static void postIslandRemoval(ClassLoader cl, String key) {
        if (cl == null || key == null) return;
        try {
            Class<?> proxyCls = Class.forName(CLS_ISLAND_PROXY, false, cl);
            Object proxyInst = proxyCls.getField("INSTANCE").get(null);
            if (proxyInst == null) return;
            Class<?> beanCls = Class.forName(CLS_ISLAND_BEAN, false, cl);
            Object bean = beanCls.getMethod("createDefaultModel").invoke(null);
            if (bean == null) return;
            beanCls.getMethod("setOperation", int.class).invoke(bean, Integer.valueOf(2));
            beanCls.getMethod("setId", String.class).invoke(bean, key);
            proxyCls.getMethod("postIslandDataBean", beanCls).invoke(proxyInst, bean);
        } catch (Throwable ignored) {}
    }

    private static boolean isPackageTargeted(Context ctx, String pkg) {
        Set<String> allow = ConfigStore.getPkgList("island_allow_pkgs", null);
        if (!allow.isEmpty()) {
            return allow.contains(pkg);
        }
        // Empty list = all user-installed apps (avoid flooding with OS background services)
        if (ctx == null) return true;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            boolean isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean isUpdatedSys = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            return !isSys || isUpdatedSys;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean isMediaNotification(String pkg, Notification notif, Bundle extras) {
        if (Notification.CATEGORY_TRANSPORT.equals(notif.category)) return true;
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return true;
        String tmpl = extras.getString(Notification.EXTRA_TEMPLATE);
        if (tmpl != null && tmpl.toLowerCase(Locale.ROOT).contains("mediastyle")) return true;
        String low = pkg.toLowerCase(Locale.ROOT);
        return "com.vivo.musicwidgetmix".equals(low) || low.contains("musicwidgetmix");
    }

    private static Icon resolveNotificationIcon(Context ctx, String pkg, Notification notif) {
        try {
            if (ctx != null) {
                PackageManager pm = ctx.getPackageManager();
                Drawable d = pm.getApplicationIcon(pkg);
                if (d != null) {
                    Bitmap bmp = drawableToBitmap(d, 72);
                    if (bmp != null) return Icon.createWithBitmap(bmp);
                }
            }
        } catch (Throwable ignored) {}
        try {
            Icon small = notif.getSmallIcon();
            if (small != null) return small;
        } catch (Throwable ignored) {}
        return null;
    }

    private static Bitmap drawableToBitmap(Drawable d, int sizePx) {
        if (d instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b != null && !b.isRecycled()) {
                if (b.getWidth() <= sizePx && b.getHeight() <= sizePx) return b;
                return Bitmap.createScaledBitmap(b, sizePx, sizePx, true);
            }
        }
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, sizePx, sizePx);
        d.draw(c);
        return bmp;
    }

    private static Context resolveContext(ClassLoader cl) {
        if (sPluginCtx != null) return sPluginCtx;
        try {
            if (cl != null) {
                Class<?> cu = Class.forName("com.vivo.systemuiplugin.common.utils.ContextUtils", false, cl);
                Method m = cu.getMethod("getAppContext");
                Object c = m.invoke(null);
                if (c instanceof Context) {
                    sPluginCtx = (Context) c;
                    return sPluginCtx;
                }
            }
        } catch (Throwable ignored) {}
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                sPluginCtx = (Context) app;
                return sPluginCtx;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static final class ListenerOnCreateHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.args == null) return;
            if (param.args.length >= 2 && param.args[1] instanceof Context) {
                sPluginCtx = (Context) param.args[1];
            } else if (param.args.length >= 1 && param.args[0] instanceof Context) {
                sPluginCtx = (Context) param.args[0];
            }
        }
    }

    private static final class NotificationPostedHook extends XC_MethodHook {
        private final ClassLoader cl;

        NotificationPostedHook(ClassLoader cl) {
            this.cl = cl;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_all_apps", false)) return;
            if (param.args != null && param.args.length >= 1 && param.args[0] instanceof StatusBarNotification) {
                handleNotificationPosted((StatusBarNotification) param.args[0], cl);
            }
        }
    }

    private static final class NotificationRemovedHook extends XC_MethodHook {
        private final ClassLoader cl;

        NotificationRemovedHook(ClassLoader cl) {
            this.cl = cl;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.args != null && param.args.length >= 1 && param.args[0] instanceof StatusBarNotification) {
                handleNotificationRemoved((StatusBarNotification) param.args[0], cl);
            }
        }
    }

    private static final class CapsuleAddElementHook extends XC_MethodHook {
        private final ClassLoader cl;
        private final Field ctxField;

        CapsuleAddElementHook(ClassLoader cl, Field ctxField) {
            this.cl = cl;
            this.ctxField = ctxField;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (sPluginCtx == null && ctxField != null && param.thisObject != null) {
                try {
                    Object c = ctxField.get(param.thisObject);
                    if (c instanceof Context) sPluginCtx = (Context) c;
                } catch (Throwable ignored) {}
            }
            if (!ConfigStore.isEnabled("island_all_apps", false)) return;
            if (param.args != null && param.args.length >= 1 && param.args[0] instanceof StatusBarNotification) {
                handleNotificationPosted((StatusBarNotification) param.args[0], cl);
            }
        }
    }
}
