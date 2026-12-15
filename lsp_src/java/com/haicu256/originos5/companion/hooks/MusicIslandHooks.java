package com.haicu256.originos5.companion.hooks;

import android.content.ComponentName;
import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.service.notification.NotificationListenerService;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Full Origin Player / Music Atomic Island hook (package: com.vivo.musicwidgetmix, OriginOS 5):
 *  - MediaSessionManager#addOnActiveSessionsChangedListener (allow null component for all sessions)
 *  - MainApplication static lists (f0/g0/h0) & supportMap (c0) + AudioFeatureCallback negative UID clear
 *  - utils.d predicates (d, L, M, P, Q, S, T, U, V, g -> true; O -> false), supportMap (b), lists (p, A, o, z)
 *  - MusicListUtils (c..i) & t3.v WhitelistSingleton (b..e) & t3.a IslandNotificationManager (C, w)
 *  - utils.s CommonUtils (c: MediaController lookup, d: PlaybackState lookup)
 *  - p3.j2 Controller Factory -> creates real p3.d0 (CorporationMsController) for 3rd-party players
 *  - p3.d0 CorporationMsController#a -> injects fallback MediaController + registers Callback (artwork/title/waveform)
 *  - MusicWidgetMixService#Z0 -> keeps active MediaSession playState=PLAYING so island stays open continuously
 */
public final class MusicIslandHooks {
    public static final String[] DEFAULT_MUSIC_PKGS = new String[] {
        "com.google.android.youtube",
        "com.google.android.apps.youtube.music",
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "app.revanced.android.apps.youtube.music",
        "app.morphe.android.youtube",
        "app.morphe.android.apps.youtube.music",
        "com.spotify.music",
        "com.apple.android.music",
        "com.soundcloud.android",
        "com.zing.mp3",
        "com.nct.mp3",
        "ht.nct",
        "com.miui.player",
        "com.maxmpz.audioplayer",
        "org.videolan.vlc"
    };

    private static volatile Class<?> sMainAppCls;
    private static volatile Class<?> sT3vCls;
    private static volatile Class<?> sCorpCtrlCls;

    private MusicIslandHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;

        // 0. MediaSessionManager: allow MusicWidgetMix to observe all active sessions
        count += hookMediaSessionManager();

        // 1. MainApplication static lists (f0, g0, h0) & supportMap (c0) + init hooks
        Class<?> mainAppCls = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.MainApplication", cl);
        if (mainAppCls != null) {
            sMainAppCls = mainAppCls;
            injectMainAppStaticData(mainAppCls);
            MainAppInjectHook injectHook = new MainAppInjectHook(mainAppCls);
            count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.MainApplication", "onCreate", injectHook);
            count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.MainApplication", "Y0", injectHook);
            count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.MainApplication", "O0", injectHook);
        }
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.MainApplication$o", "onCallback", new AudioFeatureCallbackHook());

        // 2. utils.d version/allow predicates (d, L, M, P, Q, S, T, U, V, g -> true), blacklist (O -> false), supportMap (b)
        MusicAllowPredicateHook allowHook = new MusicAllowPredicateHook();
        String[] allowPreds = new String[] { "d", "L", "M", "P", "Q", "S", "T", "U", "V", "g" };
        for (int i = 0; i < allowPreds.length; i++) {
            count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", allowPreds[i], allowHook);
        }
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "O", new MusicNotBlacklistedHook());
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "b", new SupportMapBuilderHook());

        // 3. Whitelist list getters across utils.d, MusicListUtils, and t3.v
        MusicListAppendHook appender = new MusicListAppendHook();
        String[] dLists = new String[] { "p", "A", "o", "z" };
        for (int i = 0; i < dLists.length; i++) {
            count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", dLists[i], appender);
        }
        String[] mluLists = new String[] { "c", "d", "e", "f", "g", "h", "i" };
        for (int i = 0; i < mluLists.length; i++) {
            count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.MusicListUtils", mluLists[i], appender);
        }

        Class<?> t3vCls = XposedHelpers.findClassIfExists("t3.v", cl);
        if (t3vCls != null) {
            sT3vCls = t3vCls;
            String[] vLists = new String[] { "b", "c", "d", "e" };
            for (int i = 0; i < vLists.length; i++) {
                count += SystemSecurityHooks.hookAll(cl, "t3.v", vLists[i], appender);
            }
        }

        // 4. IslandNotificationManager (t3.a): keep whitelist fresh before updatePackageName & sendNotification
        IslandNotifMgrHook islandMgrHook = new IslandNotifMgrHook();
        count += SystemSecurityHooks.hookAll(cl, "t3.a", "C", islandMgrHook);
        count += SystemSecurityHooks.hookAll(cl, "t3.a", "w", islandMgrHook);

        // 5. CommonUtils (utils.s): MediaController lookup (c) & PlaybackState lookup (d)
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.s", "c", new CommonUtilsControllerHook());
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.s", "d", new CommonUtilsPlayStateHook());

        // 6. CorporationMsController (p3.d0) & Controller Factory (p3.j2#a)
        Class<?> corpCls = XposedHelpers.findClassIfExists("p3.d0", cl);
        if (corpCls != null) {
            sCorpCtrlCls = corpCls;
            count += SystemSecurityHooks.hookAll(cl, "p3.d0", "a", new CorpControllerInitHook(corpCls));
        }
        count += SystemSecurityHooks.hookAll(cl, "p3.j2", "a", new ControllerFactoryHook());

        // 7. MusicWidgetMixService thirdPlayState fix (Z0)
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.service.MusicWidgetMixService", "Z0", new ServicePlayStateHook());

        return count;
    }

    private static int hookMediaSessionManager() {
        int n = 0;
        try {
            Method[] methods = MediaSessionManager.class.getDeclaredMethods();
            ActiveSessionsListenerHook cb = new ActiveSessionsListenerHook();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                Class<?>[] pt = m.getParameterTypes();
                if ("addOnActiveSessionsChangedListener".equals(m.getName())
                        && pt.length >= 2
                        && pt[1] == ComponentName.class) {
                    XposedBridge.hookMethod(m, cb);
                    n++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "SKIP MediaSessionManager hook: " + t);
        }
        return n;
    }

    static Set<String> getAllowedMusicPkgs() {
        return ConfigStore.getPkgList("music_island_pkgs", DEFAULT_MUSIC_PKGS);
    }

    static boolean isPkgAllowed(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        Set<String> allowed = getAllowedMusicPkgs();
        String base = pkg;
        int colon = pkg.indexOf(':');
        if (colon > 0) base = pkg.substring(0, colon);
        for (String p : allowed) {
            if (pkg.equals(p) || base.equals(p)) {
                return true;
            }
        }
        return false;
    }

    static void injectMainAppStaticData(Class<?> mainAppCls) {
        if (mainAppCls == null || !ConfigStore.isEnabled("island_music", false)) return;
        Set<String> allowed = getAllowedMusicPkgs();
        if (allowed.isEmpty()) return;

        // Inject into frameworkSupporWhitetList (f0), resident whitelist (g0), and h0
        String[] listFields = new String[] { "f0", "g0", "h0" };
        for (int i = 0; i < listFields.length; i++) {
            try {
                Object obj = XposedHelpers.getStaticObjectField(mainAppCls, listFields[i]);
                if (obj instanceof List) {
                    @SuppressWarnings("unchecked")
                    List<String> list = (List<String>) obj;
                    synchronized (list) {
                        for (String p : allowed) {
                            if (!list.contains(p)) {
                                list.add(p);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        // Inject into supportMap (c0: HashMap<String, Boolean>)
        try {
            Object mapObj = XposedHelpers.getStaticObjectField(mainAppCls, "c0");
            if (mapObj instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Boolean> map = (Map<String, Boolean>) mapObj;
                synchronized (map) {
                    for (String p : allowed) {
                        map.put(p, Boolean.TRUE);
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    static void injectT3vSingleton() {
        Class<?> cls = sT3vCls;
        if (cls == null || !ConfigStore.isEnabled("island_music", false)) return;
        Set<String> allowed = getAllowedMusicPkgs();
        if (allowed.isEmpty()) return;
        try {
            Method getter = cls.getDeclaredMethod("a");
            getter.setAccessible(true);
            Object inst = getter.invoke(null);
            if (inst == null) return;
            Field[] fields = cls.getDeclaredFields();
            for (int i = 0; i < fields.length; i++) {
                Field f = fields[i];
                if (Modifier.isStatic(f.getModifiers()) || !List.class.isAssignableFrom(f.getType())) continue;
                f.setAccessible(true);
                Object obj = f.get(inst);
                if (obj instanceof List) {
                    @SuppressWarnings("unchecked")
                    List<String> list = (List<String>) obj;
                    if (isMusicWhitelist(list)) {
                        synchronized (list) {
                            for (String p : allowed) {
                                if (!list.contains(p)) list.add(p);
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isMusicWhitelist(List<?> list) {
        if (list == null || list.isEmpty()) return false;
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            if ("com.vivo.carlauncher".equals(item)) return false;
        }
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            if ("com.android.bbkmusic".equals(item)
                    || "com.tencent.qqmusic".equals(item)
                    || "com.netease.cloudmusic".equals(item)
                    || "com.kugou.android".equals(item)
                    || "com.spotify.music".equals(item)) {
                return true;
            }
        }
        return false;
    }

    static Context resolveAppContext(Context hint) {
        if (hint != null) return hint.getApplicationContext() != null ? hint.getApplicationContext() : hint;
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                Context c = (Context) app;
                return c.getApplicationContext() != null ? c.getApplicationContext() : c;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    static MediaController findMediaController(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        Context appCtx = resolveAppContext(ctx);
        if (appCtx == null) return null;
        try {
            MediaSessionManager msm = (MediaSessionManager) appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return null;
            List<MediaController> sessions = null;
            try {
                sessions = msm.getActiveSessions(null);
            } catch (Throwable ignored) {}
            if (sessions == null || sessions.isEmpty()) {
                try {
                    sessions = msm.getActiveSessions(new ComponentName(appCtx, NotificationListenerService.class));
                } catch (Throwable ignored) {}
            }
            if (sessions == null) return null;
            String base = pkg.toLowerCase(Locale.ROOT);
            int colon = base.indexOf(':');
            if (colon > 0) base = base.substring(0, colon);
            for (int i = 0; i < sessions.size(); i++) {
                MediaController mc = sessions.get(i);
                if (mc == null || mc.getPackageName() == null) continue;
                String mcPkg = mc.getPackageName().toLowerCase(Locale.ROOT);
                if (mcPkg.equals(base) || mcPkg.startsWith(base + ":")) {
                    return mc;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static List<Field> collectAllFields(Class<?> cls) {
        List<Field> out = new ArrayList<Field>();
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            Field[] fs = cur.getDeclaredFields();
            for (int i = 0; i < fs.length; i++) out.add(fs[i]);
            cur = cur.getSuperclass();
        }
        return out;
    }

    private static final class ActiveSessionsListenerHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            if (param.args != null && param.args.length >= 2) {
                param.args[1] = null;
            }
        }
    }

    private static final class MainAppInjectHook extends XC_MethodHook {
        private final Class<?> mainAppCls;

        MainAppInjectHook(Class<?> mainAppCls) {
            this.mainAppCls = mainAppCls;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            injectMainAppStaticData(mainAppCls);
        }
    }

    private static final class AudioFeatureCallbackHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof String)) return;
            String arg0 = (String) param.args[0];
            if (!arg0.startsWith("TrackState:")) return;
            try {
                // Clear negative UID cache on outer MainApplication instance if present
                Object cb = param.thisObject;
                if (cb != null) {
                    Field outerF = MultiAudioHooks.findField(cb.getClass(), "this$0");
                    if (outerF != null) {
                        Object outer = outerF.get(cb);
                        if (outer != null) {
                            Field negListF = MultiAudioHooks.findField(outer.getClass(), "i");
                            if (negListF != null) {
                                Object obj = negListF.get(outer);
                                if (obj instanceof List) {
                                    List<?> l = (List<?>) obj;
                                    if (!l.isEmpty()) l.clear();
                                }
                            }
                        }
                    }
                }
                injectMainAppStaticData(sMainAppCls);
                injectT3vSingleton();
            } catch (Throwable ignored) {}
        }
    }

    private static final class MusicAllowPredicateHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            if (param.args == null || param.args.length < 2 || !(param.args[1] instanceof String)) {
                return;
            }
            if (isPkgAllowed((String) param.args[1])) {
                param.setResult(Boolean.TRUE);
            }
        }
    }

    private static final class MusicNotBlacklistedHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            if (param.args == null || param.args.length < 2 || !(param.args[1] instanceof String)) {
                return;
            }
            if (isPkgAllowed((String) param.args[1])) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class SupportMapBuilderHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            Object res = param.getResult();
            if (!(res instanceof Map)) return;
            @SuppressWarnings("unchecked")
            Map<String, Boolean> map = (Map<String, Boolean>) res;
            Set<String> allowed = getAllowedMusicPkgs();
            for (String p : allowed) {
                map.put(p, Boolean.TRUE);
            }
        }
    }

    private static final class MusicListAppendHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            Object res = param.getResult();
            if (!(res instanceof List)) return;
            @SuppressWarnings("unchecked")
            List<String> orig = (List<String>) res;
            Set<String> allowed = getAllowedMusicPkgs();
            if (allowed.isEmpty()) return;
            List<String> merged = new ArrayList<String>(orig);
            for (String p : allowed) {
                if (!merged.contains(p)) {
                    merged.add(p);
                }
            }
            param.setResult(merged);
        }
    }

    private static final class IslandNotifMgrHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            injectMainAppStaticData(sMainAppCls);
            injectT3vSingleton();
        }
    }

    private static final class CommonUtilsControllerHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            if (param.args == null || param.args.length < 2 || !(param.args[1] instanceof String)) return;
            String pkg = (String) param.args[1];
            if (!isPkgAllowed(pkg)) return;
            if (param.getResult() != null) return;
            Context ctx = param.args[0] instanceof Context ? (Context) param.args[0] : null;
            MediaController mc = findMediaController(ctx, pkg);
            if (mc != null) {
                param.setResult(mc);
            }
        }
    }

    private static final class CommonUtilsPlayStateHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            if (param.args == null || param.args.length < 2 || !(param.args[1] instanceof String)) return;
            Object res = param.getResult();
            int curState = (res instanceof Integer) ? ((Integer) res).intValue() : 0;
            if (curState == PlaybackState.STATE_PLAYING) return;
            String pkg = (String) param.args[1];
            if (!isPkgAllowed(pkg)) return;
            Context ctx = param.args[0] instanceof Context ? (Context) param.args[0] : null;
            MediaController mc = findMediaController(ctx, pkg);
            if (mc != null && mc.getPlaybackState() != null) {
                int s = mc.getPlaybackState().getState();
                if (s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING) {
                    param.setResult(Integer.valueOf(PlaybackState.STATE_PLAYING));
                }
            }
        }
    }

    private static final class ControllerFactoryHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            if (param.args == null || param.args.length < 3 || !(param.args[2] instanceof String)) return;
            String pkg = (String) param.args[2];
            if (isPkgAllowed(pkg)) {
                injectMainAppStaticData(sMainAppCls);
                injectT3vSingleton();
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            if (param.args == null || param.args.length < 4) return;
            if (!(param.args[0] instanceof Context) || !(param.args[2] instanceof String)) return;
            String pkg = (String) param.args[2];
            if (!isPkgAllowed(pkg)) return;
            Class<?> corpCls = sCorpCtrlCls;
            if (corpCls == null) return;
            Object res = param.getResult();
            if (res != null && corpCls.isInstance(res)) return;
            try {
                Constructor<?>[] ctors = corpCls.getDeclaredConstructors();
                for (int i = 0; i < ctors.length; i++) {
                    Constructor<?> c = ctors[i];
                    Class<?>[] pt = c.getParameterTypes();
                    if (pt.length == 3 && pt[0] == Context.class && pt[1] == String.class) {
                        c.setAccessible(true);
                        Object created = c.newInstance(param.args[0], pkg, param.args[3]);
                        if (created != null) {
                            param.setResult(created);
                            return;
                        }
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log(HookEntry.TAG + "ERR create CorporationMsController for " + pkg + ": " + t);
            }
        }
    }

    private static final class CorpControllerInitHook extends XC_MethodHook {
        private final Class<?> corpCls;

        CorpControllerInitHook(Class<?> corpCls) {
            this.corpCls = corpCls;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            Object inst = param.thisObject;
            if (inst == null) return;
            try {
                List<Field> fields = collectAllFields(corpCls);
                Field mcField = null;
                Field cbField = null;
                Context ctx = null;
                String pkg = null;

                for (int i = 0; i < fields.size(); i++) {
                    Field f = fields.get(i);
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    Class<?> t = f.getType();
                    if (mcField == null && t == MediaController.class) {
                        mcField = f;
                    } else if (cbField == null && MediaController.Callback.class.isAssignableFrom(t)) {
                        cbField = f;
                    } else if (ctx == null && Context.class.isAssignableFrom(t)) {
                        f.setAccessible(true);
                        Object v = f.get(inst);
                        if (v instanceof Context) ctx = (Context) v;
                    } else if (pkg == null && t == String.class) {
                        f.setAccessible(true);
                        Object v = f.get(inst);
                        if (v instanceof String) {
                            String s = (String) v;
                            if (s.indexOf('.') > 0 && s.indexOf(' ') < 0 && s.length() >= 5 && s.length() <= 128) {
                                pkg = s;
                            }
                        }
                    }
                }

                if (mcField == null || pkg == null) return;
                mcField.setAccessible(true);
                if (mcField.get(inst) != null) return;

                MediaController fallback = findMediaController(ctx, pkg);
                if (fallback == null) return;
                mcField.set(inst, fallback);

                if (cbField != null) {
                    cbField.setAccessible(true);
                    Object cbObj = cbField.get(inst);
                    if (cbObj instanceof MediaController.Callback) {
                        MediaController.Callback cb = (MediaController.Callback) cbObj;
                        try { fallback.registerCallback(cb); } catch (Throwable ignored) {}
                        try {
                            if (fallback.getMetadata() != null) cb.onMetadataChanged(fallback.getMetadata());
                        } catch (Throwable ignored) {}
                        try {
                            if (fallback.getPlaybackState() != null) cb.onPlaybackStateChanged(fallback.getPlaybackState());
                        } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    private static final class ServicePlayStateHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("island_music", false)) return;
            if (param.args == null || param.args.length < 3) return;
            if (!(param.args[1] instanceof String) || !(param.args[2] instanceof Integer)) return;
            String pkg = (String) param.args[1];
            if (!isPkgAllowed(pkg)) return;
            injectMainAppStaticData(sMainAppCls);
            injectT3vSingleton();
            int state = ((Integer) param.args[2]).intValue();
            if (state < 2) {
                MediaController mc = findMediaController(null, pkg);
                if (mc != null && mc.getPlaybackState() != null) {
                    int s = mc.getPlaybackState().getState();
                    if (s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING) {
                        param.args[2] = Integer.valueOf(PlaybackState.STATE_PLAYING);
                    }
                }
            }
        }
    }
}
