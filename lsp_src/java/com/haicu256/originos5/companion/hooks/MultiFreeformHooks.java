package com.haicu256.originos5.companion.hooks;

import android.graphics.Point;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Multi-Freeform + Auto 3-Col Mini Grid & Anti-Jump + Force Freeform All Apps (package: android, OriginOS 5):
 * - multi_freeform: raises max simultaneous floating windows up to 12 (VivoFreeformWindowManager,
 *   VivoFreeformUtils#notSupportMultiVisibleFreeform, VivoFreeformTaskController#minimizeCurrentVisibleFreeformTaskIfNeed).
 * - multi_freeform_mini_grid: neat 3-column mini-window grid (Right -> Center -> Left), remembers
 *   dragged spot per task, and prevents jumping when interacting with visible mini windows.
 * - force_freeform_all: unlocks small-window support for all third-party apps & high-load games.
 */
public final class MultiFreeformHooks {
    private static final int MAX_FREEFORM_WINDOWS = 12;
    private static final int MINI_GRID_COLS = 3;
    private static final int MINI_GRID_MAX_SLOTS = 12;
    private static final long DEDUP_WINDOW_MS = 450L;
    private static final long REGULAR_TO_MINI_LOCK_MS = 1000L;
    private static final long RECENT_ASSIGN_ACTIVE_MS = 1500L;
    private static final long RECENT_ASSIGN_EXPIRE_MS = 3500L;
    private static final int TYPE_UNENABLED_APP = 16;
    private static final int TYPE_HIGH_LOAD_GAME_APP = 32;

    private static final String CLS_VIVO_FREEFORM_WM = "com.android.server.wm.VivoFreeformWindowManager";
    private static final String CLS_UTILS = "com.android.server.wm.VivoFreeformUtils";
    private static final String CLS_CONTROLLER = "com.android.server.wm.VivoFreeformTaskController";
    private static final String CLS_BOUNDS_HELPER = "com.android.server.wm.VivoFreeformTaskBoundsHelper";
    private static final String CLS_BOUNDS_UTILS = "com.android.server.wm.VivoFreeformTaskBoundsUtils";
    private static final String CLS_GESTURE_LISTENER = "com.android.server.wm.VivoFreeformGesturesPointerEventListener";

    private static final Set<String> PROTECTED_SHELLS = new HashSet<String>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.bbk.launcher2",
            "com.android.launcher3",
            "com.vivo.upslide",
            "com.vivo.recents",
            "com.vivo.systemuiplugin"
    ));

    private static final class AssignedRect {
        final Rect rect;
        final long ts;
        AssignedRect(Rect rect, long ts) {
            this.rect = rect;
            this.ts = ts;
        }
    }

    private static final ConcurrentHashMap<Integer, Integer> sTaskSlotMap = new ConcurrentHashMap<Integer, Integer>();
    private static final ConcurrentHashMap<Integer, Rect> sTaskRectMap = new ConcurrentHashMap<Integer, Rect>();
    private static final ConcurrentHashMap<Integer, AssignedRect> sRecentAssigned = new ConcurrentHashMap<Integer, AssignedRect>();

    private static volatile WeakReference<Object> sLastBoundsHelper;
    private static volatile WeakReference<Object> sLastController;
    private static volatile ClassLoader sWmCl;

    private MultiFreeformHooks() {}

    public static int init(ClassLoader cl) {
        sWmCl = cl;
        int count = 0;

        // 1. Multi-freeform max count & OS 5 minimization bypass
        // Only hook getMaxVivoFreeformNum if it returns int (on OS 5 it is void and broadcasts 12 via callback)
        Class<?> wmCls = XposedHelpers.findClassIfExists(CLS_VIVO_FREEFORM_WM, cl);
        if (wmCls != null) {
            Method[] wmMethods = wmCls.getDeclaredMethods();
            XC_MethodHook maxNumCb = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ConfigStore.isEnabled("multi_freeform", false)) {
                        param.setResult(Integer.valueOf(MAX_FREEFORM_WINDOWS));
                    }
                }
            };
            for (int i = 0; i < wmMethods.length; i++) {
                if ("getMaxVivoFreeformNum".equals(wmMethods[i].getName())
                        && wmMethods[i].getReturnType() == int.class) {
                    try {
                        XposedBridge.hookMethod(wmMethods[i], maxNumCb);
                        count++;
                    } catch (Throwable ignored) {}
                }
            }
        }
        count += SystemSecurityHooks.hookAll(cl, CLS_UTILS, "notSupportMultiVisibleFreeform",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ConfigStore.isEnabled("multi_freeform", false)) {
                            param.setResult(Boolean.FALSE);
                        }
                    }
                });

        Class<?> ctrlCls = XposedHelpers.findClassIfExists(CLS_CONTROLLER, cl);
        if (ctrlCls != null) {
            count += hookController(ctrlCls);
        }

        // 2. Mini-window 3-col grid & anti-jump
        Class<?> boundsCls = XposedHelpers.findClassIfExists(CLS_BOUNDS_HELPER, cl);
        if (boundsCls != null) {
            count += hookDefaultBounds(boundsCls);
        }
        Class<?> boundsUtilsCls = XposedHelpers.findClassIfExists(CLS_BOUNDS_UTILS, cl);
        if (boundsUtilsCls != null) {
            count += hookMiniRestore(boundsUtilsCls);
        }
        Class<?> gestureCls = XposedHelpers.findClassIfExists(CLS_GESTURE_LISTENER, cl);
        if (gestureCls != null) {
            count += hookRelativeMiniBounds(gestureCls);
        }

        // 3. Force Small Window (Freeform) for all apps & games
        count += hookForceFreeformAll(cl);

        return count;
    }

    private static int hookController(Class<?> ctrlCls) {
        int count = 0;
        Method[] methods = ctrlCls.getDeclaredMethods();
        for (int i = 0; i < methods.length; i++) {
            Method m = methods[i];
            String n = m.getName();
            try {
                if ("minimizeCurrentVisibleFreeformTaskIfNeed".equals(n) && m.getReturnType() == void.class) {
                    XposedBridge.hookMethod(m, new MinimizeGuardHook());
                    count++;
                } else if ("setMiniFreeformBounds".equals(n) || "setFreeformBoundsWhenMiniToMinimized".equals(n)) {
                    XposedBridge.hookMethod(m, new TrackMiniBoundsHook());
                    count++;
                } else if ("removeVivoFreeformTask".equals(n) && m.getParameterTypes().length >= 1) {
                    XposedBridge.hookMethod(m, new RemoveFreeformTaskHook());
                    count++;
                }
            } catch (Throwable ignored) {}
        }
        return count;
    }

    private static int hookDefaultBounds(Class<?> boundsCls) {
        int count = 0;
        Method[] methods = boundsCls.getDeclaredMethods();
        for (int i = 0; i < methods.length; i++) {
            Method m = methods[i];
            if (!"getFreeformDefaultBounds".equals(m.getName())) continue;
            final Class<?>[] pt = m.getParameterTypes();
            final boolean isBundle = pt.length == 1 && pt[0] == Bundle.class;
            final List<Integer> intIndices = new ArrayList<Integer>();
            for (int j = 0; j < pt.length; j++) {
                if (pt[j] == int.class) intIndices.add(Integer.valueOf(j));
            }
            try {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object self = param.thisObject;
                        if (self != null) sLastBoundsHelper = new WeakReference<Object>(self);
                        if (!ConfigStore.isEnabled("multi_freeform_mini_grid", false)) return;
                        Object out = param.getResult();
                        if (self == null || !(out instanceof Rect) || ((Rect) out).isEmpty()) return;

                        boolean isMini = false;
                        int skipTaskId = -1;
                        int displayId = 0;
                        if (isBundle && param.args != null && param.args.length >= 1 && param.args[0] instanceof Bundle) {
                            Bundle b = (Bundle) param.args[0];
                            isMini = b.getBoolean("isMiniFreeform", false);
                            skipTaskId = b.getInt("skipTaskId", -1);
                            displayId = b.getInt("display_id", 0);
                        } else if (param.args != null && param.args.length >= 2 && param.args[1] instanceof Boolean) {
                            isMini = ((Boolean) param.args[1]).booleanValue();
                            if (!intIndices.isEmpty()) {
                                Object v = param.args[intIndices.get(0).intValue()];
                                if (v instanceof Integer) skipTaskId = ((Integer) v).intValue();
                            }
                            if (intIndices.size() >= 3) {
                                Object v = param.args[intIndices.get(intIndices.size() - 1).intValue()];
                                if (v instanceof Integer) displayId = ((Integer) v).intValue();
                            }
                        }
                        if (isMini) {
                            param.setResult(resolveMiniGridBounds(self, (Rect) out, skipTaskId, displayId));
                        }
                    }
                });
                count++;
            } catch (Throwable ignored) {}
        }
        return count;
    }

    private static int hookMiniRestore(Class<?> boundsUtilsCls) {
        int count = 0;
        Method[] methods = boundsUtilsCls.getDeclaredMethods();
        for (int i = 0; i < methods.length; i++) {
            Method m = methods[i];
            try {
                if ("getFreeformBoundsWhenMiniToRegular".equals(m.getName()) && m.getParameterTypes().length == 1) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!ConfigStore.isEnabled("multi_freeform_mini_grid", false)) return;
                            Object task = param.args != null && param.args.length >= 1 ? param.args[0] : null;
                            int tid = extractTaskId(task);
                            if (task != null && tid > 0) {
                                Rect cur = getTaskDisplayBounds(task);
                                if (cur != null && !cur.isEmpty()) rememberMiniPos(tid, cur, null, false);
                                sRecentAssigned.remove(Integer.valueOf(tid));
                            }
                        }
                    });
                    count++;
                } else if ("adjustFreeformBoundsWhenUnMinimized".equals(m.getName()) && m.getParameterTypes().length == 3) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!ConfigStore.isEnabled("multi_freeform_mini_grid", false)) return;
                            if (param.args == null || param.args.length < 3) return;
                            Object task = param.args[0];
                            Rect origin = param.args[1] instanceof Rect ? (Rect) param.args[1] : null;
                            String way = param.args[2] instanceof String ? (String) param.args[2] : null;
                            int tid = extractTaskId(task);
                            if (origin == null || origin.isEmpty()) return;

                            if ("regularToMini".equals(way) && tid > 0) {
                                AssignedRect rec = sRecentAssigned.get(Integer.valueOf(tid));
                                if (rec != null && (SystemClock.elapsedRealtime() - rec.ts) <= REGULAR_TO_MINI_LOCK_MS) {
                                    param.setResult(new Rect(rec.rect.left, rec.rect.top,
                                            rec.rect.left + origin.width(), rec.rect.top + origin.height()));
                                    return;
                                }
                            }
                            if ("unMinimize".equals(way) && task != null && isMiniFreeformTask(task)) {
                                Object helper = sLastBoundsHelper != null ? sLastBoundsHelper.get() : null;
                                if (helper != null) {
                                    Object dObj = invokeAny(task, "getDisplayId");
                                    int displayId = (dObj instanceof Integer) ? ((Integer) dObj).intValue() : 0;
                                    List<Rect> occupied = collectOccupiedMiniRects(helper, displayId, tid);
                                    if (!isRectOccupied(origin, occupied)) {
                                        if (tid > 0) {
                                            rememberMiniPos(tid, origin, null, false);
                                            sRecentAssigned.put(Integer.valueOf(tid),
                                                    new AssignedRect(new Rect(origin), SystemClock.elapsedRealtime()));
                                        }
                                        param.setResult(new Rect(origin));
                                    } else {
                                        param.setResult(resolveMiniGridBounds(helper, origin, tid, displayId));
                                    }
                                }
                            }
                        }
                    });
                    count++;
                }
            } catch (Throwable ignored) {}
        }
        return count;
    }

    private static int hookRelativeMiniBounds(Class<?> gestureCls) {
        int count = 0;
        Method singleGetter = null;
        Method[] methods = gestureCls.getDeclaredMethods();
        for (int i = 0; i < methods.length; i++) {
            if ("getMiniFreeformDefaultBounds".equals(methods[i].getName())
                    && methods[i].getParameterTypes().length == 1) {
                methods[i].setAccessible(true);
                singleGetter = methods[i];
                break;
            }
        }
        if (singleGetter == null) return 0;
        final Method getter = singleGetter;
        for (int i = 0; i < methods.length; i++) {
            if ("getRelativeMiniFreeformDefaultBounds".equals(methods[i].getName())
                    && methods[i].getParameterTypes().length == 2) {
                try {
                    XposedBridge.hookMethod(methods[i], new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!ConfigStore.isEnabled("multi_freeform_mini_grid", false)) return;
                            if (param.thisObject == null || param.args == null || param.args.length < 1 || param.args[0] == null) {
                                return;
                            }
                            try {
                                Object r = getter.invoke(param.thisObject, param.args[0]);
                                if (r instanceof Rect && !((Rect) r).isEmpty()) {
                                    param.setResult(r);
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                    count++;
                } catch (Throwable ignored) {}
            }
        }
        return count;
    }

    private static int hookForceFreeformAll(ClassLoader cl) {
        int count = 0;
        Class<?> amCls = XposedHelpers.findClassIfExists("com.android.server.wm.VivoFreeformActivityManager", cl);
        if (amCls != null) {
            Method[] methods = amCls.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                String n = m.getName();
                Class<?>[] pt = m.getParameterTypes();
                try {
                    if (("isVivoFreeFormSupportsApp".equals(n) || "isInWhiteListFreeForm".equals(n))
                            && pt.length == 1 && pt[0] == String.class) {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (shouldForceFreeform(param.args[0])) param.setResult(Boolean.TRUE);
                            }
                        });
                        count++;
                    } else if (("isInHighLoadGameAppList".equals(n) || "isInUnEnabledListFreeForm".equals(n))
                            && pt.length == 1 && pt[0] == String.class) {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (shouldForceFreeform(param.args[0])) param.setResult(Boolean.FALSE);
                            }
                        });
                        count++;
                    } else if ("isSettingResizeable".equals(n)) {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (ConfigStore.isEnabled("force_freeform_all", false)) {
                                    param.setResult(Boolean.TRUE);
                                }
                            }
                        });
                        count++;
                    }
                } catch (Throwable ignored) {}
            }
        }
        Class<?> cfgCls = XposedHelpers.findClassIfExists("com.android.server.wm.VivoFreeformMultiWindowConfig", cl);
        if (cfgCls != null) {
            try {
                Method gm = cfgCls.getDeclaredMethod("getMultiWindowConfig", int.class);
                XposedBridge.hookMethod(gm, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!ConfigStore.isEnabled("force_freeform_all", false)) return;
                        if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Integer)) return;
                        int type = ((Integer) param.args[0]).intValue();
                        if ((type == TYPE_UNENABLED_APP || type == TYPE_HIGH_LOAD_GAME_APP)
                                && param.getResult() instanceof ArrayList) {
                            param.setResult(new ArrayList<String>());
                        }
                    }
                });
                count++;
            } catch (Throwable ignored) {}
        }
        return count;
    }

    private static boolean shouldForceFreeform(Object arg) {
        if (!ConfigStore.isEnabled("force_freeform_all", false)) return false;
        if (!(arg instanceof String)) return false;
        String pkg = (String) arg;
        return !pkg.isEmpty() && !PROTECTED_SHELLS.contains(pkg);
    }

    private static Rect resolveMiniGridBounds(Object helper, Rect baseRect, int skipTaskId, int displayId) {
        try {
            int w = baseRect.width();
            int h = baseRect.height();
            if (w <= 0 || h <= 0) return baseRect;
            long now = SystemClock.elapsedRealtime();

            if (skipTaskId > 0) {
                AssignedRect rec = sRecentAssigned.get(Integer.valueOf(skipTaskId));
                if (rec != null && (now - rec.ts) <= DEDUP_WINDOW_MS) {
                    if (Math.abs(rec.rect.width() - w) <= w / 3 && Math.abs(rec.rect.height() - h) <= h / 3) {
                        return new Rect(rec.rect.left, rec.rect.top, rec.rect.left + w, rec.rect.top + h);
                    }
                }
            }

            Object wmService = readField(helper, "mWMService");
            if (wmService == null) return baseRect;
            Object gesturesHelper = readField(helper, "mHelper");

            int rotation = getDisplayRotation(wmService, displayId);
            boolean isLand = rotation == 1 || rotation == 3;
            Rect screen = getScreenBounds(helper, wmService, rotation, displayId);
            if (screen == null) return baseRect;

            int edgeGapX = Math.max(12, readIntField(gesturesHelper, "mMiniFreeformDefaultGapWidth", 24));
            int topGapY = Math.max(12, readIntField(gesturesHelper, "mMiniFreeformDefaultGapHeight", 24));
            int betweenGapY = Math.max(16, readIntField(gesturesHelper, "mMiniFreeformDefaultGapHeightBetween", 28));
            int statusBarH = Math.max(0, readIntField(gesturesHelper, "mStatusBarHeight", 0));

            int top0 = Math.max(screen.top + topGapY, statusBarH + (topGapY / 3));
            int maxLeft = Math.max(screen.left, screen.right - w);
            int maxTop = Math.max(top0, screen.bottom - h);

            // Anti-jump guard: keep current on-screen position if already visible in mini mode
            if (skipTaskId > 0) {
                Rect live = findVisibleMiniBounds(helper, displayId, skipTaskId);
                if (live != null && !live.isEmpty()) {
                    int kl = clamp(live.left, screen.left, maxLeft);
                    int kt = clamp(live.top, top0, maxTop);
                    return new Rect(kl, kt, kl + w, kt + h);
                }
            }

            int screenW = screen.width();
            int gapX;
            if (!isLand && screenW >= 3 * w + 16) {
                gapX = clamp((screenW - 3 * w) / 4, 8, Math.max(edgeGapX, 24));
            } else if (!isLand && screenW > 3 * w) {
                gapX = Math.max(4, (screenW - 3 * w) / 2);
            } else {
                gapX = edgeGapX;
            }

            List<Rect> occupied = collectOccupiedMiniRects(helper, displayId, skipTaskId);

            if (skipTaskId > 0) {
                Rect saved = sTaskRectMap.get(Integer.valueOf(skipTaskId));
                if (saved != null && Math.abs(saved.width() - w) <= w / 3 && Math.abs(saved.height() - h) <= h / 3) {
                    int l = clamp(saved.left, screen.left, maxLeft);
                    int t = clamp(saved.top, top0, maxTop);
                    Rect cand = new Rect(l, t, l + w, t + h);
                    if (!isRectOccupied(cand, occupied)) {
                        sRecentAssigned.put(Integer.valueOf(skipTaskId), new AssignedRect(new Rect(cand), now));
                        return cand;
                    }
                }
                Integer savedSlot = sTaskSlotMap.get(Integer.valueOf(skipTaskId));
                if (savedSlot != null) {
                    Rect cand = computeSlotRect(savedSlot.intValue(), screen, screenW, w, h, gapX, top0, maxLeft, maxTop, betweenGapY);
                    if (!isRectOccupied(cand, occupied)) {
                        rememberMiniPos(skipTaskId, cand, savedSlot, false);
                        sRecentAssigned.put(Integer.valueOf(skipTaskId), new AssignedRect(new Rect(cand), now));
                        return cand;
                    }
                }
            }

            for (int slot = 0; slot < MINI_GRID_MAX_SLOTS; slot++) {
                Rect cand = computeSlotRect(slot, screen, screenW, w, h, gapX, top0, maxLeft, maxTop, betweenGapY);
                if (!isRectOccupied(cand, occupied)) {
                    if (skipTaskId > 0) {
                        rememberMiniPos(skipTaskId, cand, Integer.valueOf(slot), false);
                        sRecentAssigned.put(Integer.valueOf(skipTaskId), new AssignedRect(new Rect(cand), now));
                    }
                    return cand;
                }
            }

            int fbSlot = occupied.size() % MINI_GRID_MAX_SLOTS;
            Rect fb = computeSlotRect(fbSlot, screen, screenW, w, h, gapX, top0, maxLeft, maxTop, betweenGapY);
            if (skipTaskId > 0) {
                rememberMiniPos(skipTaskId, fb, Integer.valueOf(fbSlot), false);
                sRecentAssigned.put(Integer.valueOf(skipTaskId), new AssignedRect(new Rect(fb), now));
            }
            return fb;
        } catch (Throwable ignored) {
            return baseRect;
        }
    }

    private static Rect computeSlotRect(int slot, Rect screen, int screenW, int w, int h,
            int gapX, int top0, int maxLeft, int maxTop, int betweenGapY) {
        int col = slot % MINI_GRID_COLS;
        int row = slot / MINI_GRID_COLS;
        int rawLeft = (col == 0) ? (screen.right - gapX - w)
                : (col == 1) ? (screen.left + (screenW - w) / 2)
                : (screen.left + gapX);
        int left = clamp(rawLeft, screen.left, maxLeft);
        int stepY = Math.max(1, h + betweenGapY);
        int maxRows = Math.max(1, (screen.bottom - top0 + betweenGapY) / stepY);
        int effRow = row % maxRows;
        int wrapNudge = (row / maxRows) * Math.max(20, betweenGapY);
        int top = clamp(top0 + effRow * stepY + wrapNudge, top0, maxTop);
        return new Rect(left, top, left + w, top + h);
    }

    private static int clamp(int v, int min, int max) {
        if (v < min) return min;
        if (v > max) return max;
        return v;
    }

    private static int getDisplayRotation(Object wmService, int displayId) {
        if (displayId == 0) {
            Object r = invokeAny(wmService, "getDefaultDisplayRotation");
            if (r instanceof Integer) return ((Integer) r).intValue();
        }
        Object root = readField(wmService, "mRoot");
        Object dc = root != null ? invokeAny(root, "getDisplayContent", Integer.valueOf(displayId)) : null;
        Object r = dc != null ? invokeAny(dc, "getRotation") : null;
        return (r instanceof Integer) ? ((Integer) r).intValue() : 0;
    }

    private static Rect getScreenBounds(Object helper, Object wmService, int rot, int displayId) {
        Object fh = invokeAny(helper, "getScreenSize", Integer.valueOf(rot), Integer.valueOf(rot));
        if (!(fh instanceof Rect) || ((Rect) fh).isEmpty()) {
            fh = invokeAny(helper, "getScreenSize", Integer.valueOf(rot), Integer.valueOf(rot),
                    Boolean.FALSE, Integer.valueOf(displayId));
        }
        if (fh instanceof Rect && !((Rect) fh).isEmpty()) return new Rect((Rect) fh);
        Point pt = new Point();
        invokeAny(wmService, "getBaseDisplaySize", Integer.valueOf(displayId), pt);
        if (pt.x > 0 && pt.y > 0) {
            return (rot == 1 || rot == 3)
                    ? new Rect(0, 0, Math.max(pt.x, pt.y), Math.min(pt.x, pt.y))
                    : new Rect(0, 0, Math.min(pt.x, pt.y), Math.max(pt.x, pt.y));
        }
        return null;
    }

    private static Object resolveController() {
        Object c = sLastController != null ? sLastController.get() : null;
        if (c != null) return c;
        if (sWmCl == null) return null;
        try {
            Class<?> wmCls = XposedHelpers.findClassIfExists(CLS_VIVO_FREEFORM_WM, sWmCl);
            if (wmCls == null) return null;
            Method gi = wmCls.getDeclaredMethod("getInstance");
            gi.setAccessible(true);
            Object inst = gi.invoke(null);
            if (inst == null) return null;
            Object ctrl = invokeAny(inst, "getVivoFreeformTaskController");
            if (ctrl != null) sLastController = new WeakReference<Object>(ctrl);
            return ctrl;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<Object> findVisibleFreeformTasks(Object helper, int displayId) {
        List<Object> out = new ArrayList<Object>();
        Object ctrl = resolveController();
        if (ctrl != null) {
            Object l = invokeAny(ctrl, "getVisibleFreeformTasks", Integer.valueOf(displayId));
            if (l instanceof List) {
                for (Object o : (List<?>) l) if (o != null) out.add(o);
                return out;
            }
        }
        Object wm = readField(helper, "mWMService");
        Object root = readField(wm, "mRoot");
        Object dc = root != null ? invokeAny(root, "getDisplayContent", Integer.valueOf(displayId)) : null;
        Object tda = dc != null ? invokeAny(dc, "getDefaultTaskDisplayArea") : null;
        if (tda == null) return out;
        Object l = invokeAny(tda, "getVisibleFreeformTasks");
        if (!(l instanceof List)) l = invokeAny(tda, "getTaskVisibleFreeformTasks");
        if (l instanceof List) {
            for (Object o : (List<?>) l) if (o != null) out.add(o);
        }
        return out;
    }

    private static Rect findVisibleMiniBounds(Object helper, int displayId, int taskId) {
        List<Object> tasks = findVisibleFreeformTasks(helper, displayId);
        for (int i = 0; i < tasks.size(); i++) {
            Object t = tasks.get(i);
            if (extractTaskId(t) != taskId) continue;
            boolean alreadyMini = Boolean.TRUE.equals(invokeAny(t, "isVivoFreeformMiniWindowMode"));
            boolean moving = Boolean.TRUE.equals(invokeAny(t, "isMovingToDefaultMiniFreeformRect"));
            if (alreadyMini && !moving) return getTaskDisplayBounds(t);
        }
        return null;
    }

    private static List<Rect> collectOccupiedMiniRects(Object helper, int displayId, int skipTaskId) {
        List<Rect> occupied = new ArrayList<Rect>();
        long now = SystemClock.elapsedRealtime();
        Iterator<Map.Entry<Integer, AssignedRect>> it = sRecentAssigned.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, AssignedRect> e = it.next();
            long age = now - e.getValue().ts;
            if (age > RECENT_ASSIGN_EXPIRE_MS) {
                it.remove();
            } else if (age <= RECENT_ASSIGN_ACTIVE_MS && e.getKey().intValue() != skipTaskId) {
                occupied.add(e.getValue().rect);
            }
        }
        List<Object> tasks = findVisibleFreeformTasks(helper, displayId);
        for (int i = 0; i < tasks.size(); i++) {
            Object t = tasks.get(i);
            int tid = extractTaskId(t);
            if (skipTaskId > 0 && tid == skipTaskId) continue;
            if (!isMiniFreeformTask(t)) continue;
            Rect r = getTaskDisplayBounds(t);
            if (r != null && !r.isEmpty()) occupied.add(new Rect(r));
        }
        return occupied;
    }

    private static boolean isRectOccupied(Rect cand, List<Rect> occupied) {
        int minW = Math.max(1, cand.width() / 4);
        int minH = Math.max(1, cand.height() / 4);
        Rect inter = new Rect();
        for (int i = 0; i < occupied.size(); i++) {
            if (inter.setIntersect(cand, occupied.get(i))
                    && inter.width() > minW && inter.height() > minH) {
                return true;
            }
        }
        return false;
    }

    private static void rememberMiniPos(int taskId, Rect rect, Integer slot, boolean clearSlot) {
        if (taskId <= 0 || rect == null || rect.isEmpty()) return;
        if (sTaskRectMap.size() > 64) {
            sTaskRectMap.clear();
            sTaskSlotMap.clear();
        }
        sTaskRectMap.put(Integer.valueOf(taskId), new Rect(rect));
        if (clearSlot) sTaskSlotMap.remove(Integer.valueOf(taskId));
        else if (slot != null) sTaskSlotMap.put(Integer.valueOf(taskId), slot);
    }

    private static boolean isMiniFreeformTask(Object task) {
        return Boolean.TRUE.equals(invokeAny(task, "isVivoFreeformMiniWindowMode"))
                || Boolean.TRUE.equals(invokeAny(task, "isMovingToDefaultMiniFreeformRect"));
    }

    private static Rect getTaskDisplayBounds(Object task) {
        Object ctrl = resolveController();
        if (ctrl != null) {
            Object r = invokeAny(ctrl, "getVivoFreeformTaskDisplayBounds", task);
            if (r instanceof Rect && !((Rect) r).isEmpty()) return new Rect((Rect) r);
        }
        Object tda = invokeAny(task, "getDisplayArea");
        if (tda == null) return null;
        Object r = invokeAny(tda, "getVivoFreeformTaskDisplayBounds", task);
        return (r instanceof Rect && !((Rect) r).isEmpty()) ? new Rect((Rect) r) : null;
    }

    private static int extractTaskId(Object task) {
        Object v = readField(task, "mTaskId");
        return (v instanceof Integer) ? ((Integer) v).intValue() : -1;
    }

    private static Object readField(Object obj, String name) {
        if (obj == null) return null;
        Field f = MultiAudioHooks.findField(obj.getClass(), name);
        if (f == null) return null;
        try {
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int readIntField(Object obj, String name, int fallback) {
        Object v = readField(obj, name);
        return (v instanceof Integer && ((Integer) v).intValue() > 0) ? ((Integer) v).intValue() : fallback;
    }

    private static Object invokeAny(Object obj, String name, Object... args) {
        if (obj == null) return null;
        Class<?> c = obj.getClass();
        while (c != null) {
            Method[] methods = c.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if (!name.equals(m.getName()) || m.getParameterTypes().length != args.length) continue;
                if (!paramsMatch(m.getParameterTypes(), args)) continue;
                try {
                    m.setAccessible(true);
                    return m.invoke(obj, args);
                } catch (Throwable ignored) {
                    return null;
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static boolean paramsMatch(Class<?>[] pt, Object[] args) {
        for (int i = 0; i < pt.length; i++) {
            Object a = args[i];
            Class<?> p = pt[i];
            if (a == null) {
                if (p.isPrimitive()) return false;
                continue;
            }
            if (p.isInstance(a)) continue;
            if (p == int.class && a instanceof Integer) continue;
            if (p == boolean.class && a instanceof Boolean) continue;
            if (p == float.class && a instanceof Float) continue;
            if (p == long.class && a instanceof Long) continue;
            if (p == double.class && a instanceof Double) continue;
            return false;
        }
        return true;
    }

    private static final class MinimizeGuardHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            Object ctrl = param.thisObject;
            if (ctrl != null) sLastController = new WeakReference<Object>(ctrl);
            if (!ConfigStore.isEnabled("multi_freeform", false) || ctrl == null) return;

            Object listObj = readField(ctrl, "mVivoFreeformTasks");
            if (!(listObj instanceof List)) {
                param.setResult(null);
                return;
            }
            List<?> tasks = (List<?>) listObj;
            List<Object[]> visiblePairs = new ArrayList<Object[]>();
            for (int i = tasks.size() - 1; i >= 0; i--) {
                Object item = tasks.get(i);
                if (item == null) continue;
                Object task = invokeAny(item, "getTask");
                if (task == null) continue;
                if (Boolean.TRUE.equals(invokeAny(ctrl, "isVisibleFreeformTask", task))) {
                    Object topAct = invokeAny(task, "getTopMostActivity");
                    if (topAct != null) visiblePairs.add(new Object[] { task, topAct });
                }
            }
            boolean reserveOne = param.args != null && param.args.length > 0 && Boolean.TRUE.equals(param.args[0]);
            int allowed = reserveOne ? (MAX_FREEFORM_WINDOWS - 1) : MAX_FREEFORM_WINDOWS;
            if (visiblePairs.size() <= allowed) {
                param.setResult(null);
                return;
            }
            int excess = visiblePairs.size() - allowed;
            Object wmService = readField(ctrl, "mWmService");
            Object atmService = readField(wmService, "mAtmService");
            for (int i = 0; i < excess; i++) {
                int idx = (visiblePairs.size() - 1) - i;
                if (idx < 0 || idx >= visiblePairs.size()) continue;
                Object[] pair = visiblePairs.get(idx);
                try {
                    Field f = MultiAudioHooks.findField(pair[0].getClass(), "mFreeFormLayerBoost");
                    if (f != null) f.setBoolean(pair[0], false);
                } catch (Throwable ignored) {}
                Object token = readField(pair[1], "appToken");
                if (token instanceof IBinder && atmService != null) {
                    invokeAny(atmService, "miniMizeWindowVivoFreeformMode", token, Boolean.TRUE);
                }
            }
            param.setResult(null);
        }
    }

    private static final class TrackMiniBoundsHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.thisObject != null) sLastController = new WeakReference<Object>(param.thisObject);
            if (!ConfigStore.isEnabled("multi_freeform_mini_grid", false)) return;
            if (param.args == null || param.args.length < 2) return;
            int tid = extractTaskId(param.args[0]);
            if (tid > 0 && param.args[1] instanceof Rect && !((Rect) param.args[1]).isEmpty()) {
                rememberMiniPos(tid, (Rect) param.args[1], null, true);
            }
        }
    }

    private static final class RemoveFreeformTaskHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.thisObject != null) sLastController = new WeakReference<Object>(param.thisObject);
            if (!ConfigStore.isEnabled("multi_freeform_mini_grid", false)) return;
            if (param.args == null || param.args.length < 1) return;
            int tid = extractTaskId(param.args[0]);
            if (tid > 0) {
                sTaskSlotMap.remove(Integer.valueOf(tid));
                sTaskRectMap.remove(Integer.valueOf(tid));
                sRecentAssigned.remove(Integer.valueOf(tid));
            }
        }
    }
}
