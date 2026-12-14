package com.haicu256.originos5.companion.hooks;

import android.content.Context;
import android.graphics.Region;
import android.view.MotionEvent;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * UpSlide gesture hook for Circle to Search (package: com.vivo.upslide).
 * - Unlocks both bottom-left & bottom-right corner assistant gestures even on CN ROM & Home screen
 * - Triggers Android 15 native ContextualSearchManager (paired with ContextualSearchManagerService hook in android).
 */
public final class CircleToSearchHooks {
    private static final int ENTRYPOINT_LONG_PRESS_NAV_HANDLE = 1;

    private CircleToSearchHooks() {}

    public static int initUpSlide(ClassLoader cl) {
        int count = 0;
        count += SystemSecurityHooks.hookAll(cl,
                "com.vivo.upslide.navigation.assist.AssistantGestureHelper",
                "canTriggerAssistantActionInternal",
                new AllowCtsCornerGestureHook());
        count += SystemSecurityHooks.hookAll(cl,
                "com.vivo.upslide.navigation.assist.AssistantTouchConsumer",
                "startAssistantInternal",
                new TriggerCtsHook());
        return count;
    }

    private static final class AllowCtsCornerGestureHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("circle_to_search", false)) return;
            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof MotionEvent)) return;
            try {
                MotionEvent ev = (MotionEvent) param.args[0];
                int x = (int) ev.getRawX();
                int y = (int) ev.getRawY();
                Object left = XposedHelpers.getObjectField(param.thisObject, "mAssistantLeftRegion");
                Object right = XposedHelpers.getObjectField(param.thisObject, "mAssistantRightRegion");
                boolean inLeft = (left instanceof Region) && ((Region) left).contains(x, y);
                boolean inRight = (right instanceof Region) && ((Region) right).contains(x, y);
                if (inLeft || inRight) {
                    param.setResult(Boolean.TRUE);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class TriggerCtsHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("circle_to_search", false)) return;
            try {
                Object ctxObj = XposedHelpers.getObjectField(param.thisObject, "mContext");
                if (!(ctxObj instanceof Context)) return;
                Context ctx = (Context) ctxObj;
                Object csm = ctx.getSystemService("contextual_search");
                if (csm == null) return;
                XposedHelpers.callMethod(csm, "startContextualSearch", Integer.valueOf(ENTRYPOINT_LONG_PRESS_NAV_HANDLE));
                param.setResult(null);
            } catch (Throwable t) {
                XposedBridge.log(HookEntry.TAG + "CircleToSearch trigger err: " + t);
            }
        }
    }
}
