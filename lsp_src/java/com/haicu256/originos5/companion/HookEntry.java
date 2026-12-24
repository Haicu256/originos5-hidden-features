package com.haicu256.originos5.companion;

import com.haicu256.originos5.companion.hooks.AutoBypassChargeHooks;
import com.haicu256.originos5.companion.hooks.BgRetentionHooks;
import com.haicu256.originos5.companion.hooks.CameraHooks;
import com.haicu256.originos5.companion.hooks.CircleToSearchHooks;
import com.haicu256.originos5.companion.hooks.DisableHdrBoostHooks;
import com.haicu256.originos5.companion.hooks.FcmAndKeepAliveHooks;
import com.haicu256.originos5.companion.hooks.FlashNotificationHooks;
import com.haicu256.originos5.companion.hooks.KeepAccessibilityHooks;
import com.haicu256.originos5.companion.hooks.MultiAudioHooks;
import com.haicu256.originos5.companion.hooks.MultiFreeformHooks;
import com.haicu256.originos5.companion.hooks.MusicIslandHooks;
import com.haicu256.originos5.companion.hooks.PackageInstallerHooks;
import com.haicu256.originos5.companion.hooks.SystemSecurityHooks;
import com.haicu256.originos5.companion.hooks.SystemUiHooks;
import com.haicu256.originos5.companion.hooks.UniversalBadgeHooks;
import com.haicu256.originos5.companion.hooks.UpdaterHooks;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class HookEntry implements IXposedHookLoadPackage {
    public static final String TAG = "[O5HF-v3] ";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || lpparam.packageName == null) {
            return;
        }
        String pkg = lpparam.packageName;
        int hooked = 0;
        try {
            if ("android".equals(pkg)) {
                hooked += SystemSecurityHooks.initSystem(lpparam.classLoader);
                hooked += FcmAndKeepAliveHooks.initSystem(lpparam.classLoader);
                hooked += MultiAudioHooks.init(lpparam.classLoader);
                hooked += FlashNotificationHooks.init(lpparam.classLoader);
                hooked += UniversalBadgeHooks.initSystem(lpparam.classLoader);
                hooked += MultiFreeformHooks.init(lpparam.classLoader);
                hooked += KeepAccessibilityHooks.init(lpparam.classLoader);
                hooked += BgRetentionHooks.init(lpparam.classLoader);
                hooked += DisableHdrBoostHooks.init(lpparam.classLoader);
                hooked += AutoBypassChargeHooks.init(lpparam.classLoader);
            } else if ("com.android.systemui".equals(pkg)) {
                hooked += SystemUiHooks.initSystemUi(lpparam.classLoader);
            } else if ("com.vivo.systemuiplugin".equals(pkg)) {
                hooked += SystemUiHooks.initSystemUiPlugin(lpparam.classLoader);
            } else if ("com.vivo.musicwidgetmix".equals(pkg)) {
                hooked += MusicIslandHooks.init(lpparam.classLoader);
            } else if ("com.vivo.upslide".equals(pkg)) {
                hooked += FcmAndKeepAliveHooks.initUpSlide(lpparam.classLoader);
                hooked += CircleToSearchHooks.initUpSlide(lpparam.classLoader);
            } else if ("com.android.packageinstaller".equals(pkg)) {
                hooked += PackageInstallerHooks.init(lpparam.classLoader);
            } else if ("com.android.camera".equals(pkg)) {
                hooked += CameraHooks.init(lpparam.classLoader);
            } else if ("com.bbk.updater".equals(pkg)) {
                hooked += UpdaterHooks.init(lpparam.classLoader);
            }
            if (hooked > 0) {
                XposedBridge.log(TAG + "Active in " + lpparam.processName + " (pkg=" + pkg + ", hooks=" + hooked + ")");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Top-level error in " + pkg + ": " + t);
        }
    }
}
