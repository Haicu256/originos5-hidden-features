package com.haicu256.originos5.companion.hooks;

import com.haicu256.originos5.companion.ConfigStore;
import de.robv.android.xposed.XC_MethodHook;

/**
 * Vivo Updater hooks (package: com.bbk.updater):
 * - ota_block: prevents automatic OTA update checks and silent downloads.
 * - ota_block_notifs: suppresses nagging update dialogs, red-dot notices,
 *   insufficient-space warnings, and abnormal-device notifications posted by Updater.
 */
public final class UpdaterHooks {
    private UpdaterHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;

        // 1. Suppress Updater notifications (space warning, device exception, new version banner)
        count += SystemSecurityHooks.hookAll(cl, "android.app.NotificationManager", "notify", new BlockUpdaterNotifHook());
        count += SystemSecurityHooks.hookAll(cl, "com.bbk.updater.remote.UpdateTipsService", "showDialogTask", new BlockUpdaterNotifHook());
        count += SystemSecurityHooks.hookAll(cl, "com.bbk.updater.remote.UpdateTipsService", "showUpdateTipsDialog", new BlockUpdaterNotifHook());
        count += SystemSecurityHooks.hookAll(cl, "com.bbk.updater.strategy.RedNoticeStrategy", "onNewUpdatePackageChecked", new BlockRedNoticeHook());

        // 2. Suppress background auto-download when ota_block is ON
        count += SystemSecurityHooks.hookAll(cl, "com.bbk.updater.download.strategy.AutoDownloadStrategy", "onNewUpdatePackageChecked", new BlockOtaDownloadHook());
        count += SystemSecurityHooks.hookAll(cl, "com.bbk.updater.remote.download.UpdateDownloadNotification", "showDownloadNotification", new BlockUpdaterNotifHook());

        return count;
    }

    private static final class BlockUpdaterNotifHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("ota_block_notifs", false)) {
                param.setResult(null);
            }
        }
    }

    private static final class BlockRedNoticeHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("ota_block_notifs", false) || ConfigStore.isEnabled("ota_block", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class BlockOtaDownloadHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled("ota_block", false)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }
}
