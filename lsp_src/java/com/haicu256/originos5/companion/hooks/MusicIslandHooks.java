package com.haicu256.originos5.companion.hooks;

import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Origin Player / Music Island hook (package: com.vivo.musicwidgetmix).
 * Full OriginOS 5 coverage:
 *  - MainApplication static whitelist fields (g0, h0) + onCreate/Y0 refresh
 *  - MusicListUtils (c, d, e, f, g, h, i) central whitelist loader
 *  - utils.d predicates (P, Q, M, S -> true; O blacklist -> false) and list getters (p, A, o, z)
 *  - t3.v WhitelistManager singleton list getters (b, c, d, e)
 */
public final class MusicIslandHooks {
    public static final String[] DEFAULT_MUSIC_PKGS = new String[] {
        "com.google.android.youtube",
        "com.google.android.apps.youtube.music",
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "app.revanced.android.apps.youtube.music",
        "com.spotify.music",
        "com.apple.android.music",
        "com.soundcloud.android",
        "com.zing.mp3",
        "com.nct.mp3",
        "com.miui.player",
        "com.maxmpz.audioplayer",
        "org.videolan.vlc"
    };

    private MusicIslandHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;

        // 1. Direct injection into MainApplication static lists g0 & h0 + hook init methods
        Class<?> mainAppCls = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.MainApplication", cl);
        if (mainAppCls != null) {
            injectMainAppStaticLists(mainAppCls);
            MainAppListInjectHook injectHook = new MainAppListInjectHook(mainAppCls);
            count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.MainApplication", "onCreate", injectHook);
            count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.MainApplication", "Y0", injectHook);
            count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.MainApplication", "O0", injectHook);
        }

        // 2. utils.d allow predicates (P, Q, M, S) & blacklist override (O)
        MusicAllowPredicateHook allowHook = new MusicAllowPredicateHook();
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "P", allowHook);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "Q", allowHook);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "M", allowHook);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "S", allowHook);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "O", new MusicNotBlacklistedHook());

        // 3. Whitelist list getters across utils.d, MusicListUtils, and t3.v
        MusicListAppendHook appender = new MusicListAppendHook();
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "p", appender);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "A", appender);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "o", appender);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.d", "z", appender);

        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.MusicListUtils", "c", appender);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.MusicListUtils", "d", appender);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.MusicListUtils", "e", appender);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.MusicListUtils", "f", appender);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.MusicListUtils", "g", appender);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.MusicListUtils", "h", appender);
        count += SystemSecurityHooks.hookAll(cl, "com.vivo.musicwidgetmix.utils.MusicListUtils", "i", appender);

        count += SystemSecurityHooks.hookAll(cl, "t3.v", "b", appender);
        count += SystemSecurityHooks.hookAll(cl, "t3.v", "c", appender);
        count += SystemSecurityHooks.hookAll(cl, "t3.v", "d", appender);
        count += SystemSecurityHooks.hookAll(cl, "t3.v", "e", appender);

        return count;
    }

    static Set<String> getAllowedMusicPkgs() {
        return ConfigStore.getPkgList("music_island_pkgs", DEFAULT_MUSIC_PKGS);
    }

    static boolean isPkgAllowed(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        Set<String> allowed = getAllowedMusicPkgs();
        for (String p : allowed) {
            if (pkg.equals(p) || pkg.startsWith(p + ":")) {
                return true;
            }
        }
        return false;
    }

    static void injectMainAppStaticLists(Class<?> mainAppCls) {
        if (!ConfigStore.isEnabled("island_music", false)) return;
        Set<String> allowed = getAllowedMusicPkgs();
        if (allowed.isEmpty()) return;
        String[] fields = new String[] { "g0", "h0" };
        for (int i = 0; i < fields.length; i++) {
            try {
                Object obj = XposedHelpers.getStaticObjectField(mainAppCls, fields[i]);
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
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class MainAppListInjectHook extends XC_MethodHook {
        private final Class<?> mainAppCls;

        MainAppListInjectHook(Class<?> mainAppCls) {
            this.mainAppCls = mainAppCls;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            injectMainAppStaticLists(mainAppCls);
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
}
