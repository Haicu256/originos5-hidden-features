package com.haicu256.originos5.companion.hooks;

import com.haicu256.originos5.companion.ConfigStore;
import de.robv.android.xposed.XC_MethodHook;

/**
 * VivoCamera hooks (package: com.android.camera):
 * Hooks each method strictly on the classes that declare it on V2361A (zero SKIP warnings):
 * - camera_zeiss: unlocks ZEISS branding, ZEISS natural color, ZEISS watermark & borders.
 * - camera_pro_raw: unlocks RAW / Pro RAW capture toggles in stock VivoCamera.
 */
public final class CameraHooks {
    private static final String CLS_COMMON = "com.android.camera.featureconfig.FeatureConfig_common";
    private static final String CLS_MEAT = "com.android.camera.featureconfig.configuration.loader.FeatureConfig_MEAT";
    private static final String CLS_PD2361 = "com.android.camera.featureconfig.FeatureConfig_meat_PD2361";

    private CameraHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;
        BoolFlagHook zeissTrue = new BoolFlagHook("camera_zeiss", false, true);
        BoolFlagHook zeissFalse = new BoolFlagHook("camera_zeiss", false, false);
        BoolFlagHook rawTrue = new BoolFlagHook("camera_pro_raw", false, true);

        // Declared on FeatureConfig_common
        count += SystemSecurityHooks.hookAll(cl, CLS_COMMON, "isCameraSignedByZeiss", zeissTrue);
        count += SystemSecurityHooks.hookAll(cl, CLS_COMMON, "isSupportZeissColor", zeissTrue);
        count += SystemSecurityHooks.hookAll(cl, CLS_COMMON, "isSupportWatermarkZEISS", zeissTrue);
        count += SystemSecurityHooks.hookAll(cl, CLS_COMMON, "isSupportWatermarkBorder", zeissTrue);
        count += SystemSecurityHooks.hookAll(cl, CLS_COMMON, "isSupportColorfulButton", zeissFalse);
        count += SystemSecurityHooks.hookAll(cl, CLS_COMMON, "isSupportRawPhoto", rawTrue);
        count += SystemSecurityHooks.hookAll(cl, CLS_COMMON, "isSupportProRawPhoto", rawTrue);

        // Declared on FeatureConfig_MEAT
        count += SystemSecurityHooks.hookAll(cl, CLS_MEAT, "isCameraSignedByZeiss", zeissTrue);
        count += SystemSecurityHooks.hookAll(cl, CLS_MEAT, "isSupportZeissColor", zeissTrue);
        count += SystemSecurityHooks.hookAll(cl, CLS_MEAT, "isSupportWatermarkBorder", zeissTrue);
        count += SystemSecurityHooks.hookAll(cl, CLS_MEAT, "isSupportColorfulButton", zeissFalse);
        count += SystemSecurityHooks.hookAll(cl, CLS_MEAT, "isSupportRawPhoto", rawTrue);
        count += SystemSecurityHooks.hookAll(cl, CLS_MEAT, "isSupportProRawPhoto", rawTrue);

        // Declared on FeatureConfig_meat_PD2361
        count += SystemSecurityHooks.hookAll(cl, CLS_PD2361, "isSupportWatermarkBorder", zeissTrue);

        return count;
    }

    private static final class BoolFlagHook extends XC_MethodHook {
        private final String key;
        private final boolean defVal;
        private final boolean returnVal;

        BoolFlagHook(String key, boolean defVal, boolean returnVal) {
            this.key = key;
            this.defVal = defVal;
            this.returnVal = returnVal;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (ConfigStore.isEnabled(key, defVal)) {
                param.setResult(Boolean.valueOf(returnVal));
            }
        }
    }
}
