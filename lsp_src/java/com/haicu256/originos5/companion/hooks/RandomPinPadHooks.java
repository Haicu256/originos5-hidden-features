package com.haicu256.originos5.companion.hooks;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Scramble Lockscreen PIN Keypad (package: com.android.systemui, OriginOS 5):
 * - Supports VivoPinView (4/6-digit auto-unlock), VivoPinViewComplex (custom length + OK),
 *   and AOSP KeyguardPINView fallback.
 * - Atomically permutes {view.id, mDigit, mDigitText.text, contentDescription} with a strict
 *   0..9 bijection while preserving original (digit, id) tags so disabling restores 1-9,0 cleanly.
 * - Optional shuffle on wrong PIN (pin_shuffle_wrong) & periodic shuffle (pin_auto_shuffle_ms).
 */
public final class RandomPinPadHooks {
    private static final int TAG_ORIG_DIGIT = 0x5A1C3D01;
    private static final int TAG_ORIG_ID = 0x5A1C3D02;
    private static final int TAG_ORIG_ID_TABLE = 0x5A1C3D03;
    private static final int TAG_NEEDS_SHUFFLE = 0x5A1C3D04;
    private static final int[] IDENTITY = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final SecureRandom sRandom = new SecureRandom();

    private static final ConcurrentHashMap<Class<?>, Field> sVivoDigitFieldMap =
            new ConcurrentHashMap<Class<?>, Field>();
    private static final ConcurrentHashMap<Class<?>, Field> sVivoTextFieldMap =
            new ConcurrentHashMap<Class<?>, Field>();
    private static volatile Field sAospDigitField;
    private static volatile Field sAospTextField;
    private static volatile Field sAospKlondikeField;

    private static volatile WeakReference<View> sActiveVivoView;
    private static volatile Field[] sActiveVivoKeyFields;
    private static volatile Field sActiveVivoResumeField;
    private static volatile WeakReference<ViewGroup> sActiveAospView;

    private static final Runnable sAutoShuffleTask = new Runnable() {
        @Override
        public void run() {
            if (!ConfigStore.isEnabled("random_pin_pad", false)) return;
            int ms = getAutoShuffleMs();
            if (ms <= 0) return;

            View vv = sActiveVivoView != null ? sActiveVivoView.get() : null;
            Field[] kf = sActiveVivoKeyFields;
            if (vv != null && kf != null) {
                boolean resumed = true;
                try {
                    if (sActiveVivoResumeField != null) resumed = sActiveVivoResumeField.getBoolean(vv);
                } catch (Throwable ignored) {}
                if (!vv.isAttachedToWindow() || !vv.isShown() || !resumed) return;
                View[] keys = extractVivoKeys(vv, kf);
                if (keys != null) {
                    for (int i = 0; i < keys.length; i++) {
                        if (keys[i].isPressed()) {
                            sMainHandler.postDelayed(this, 180L);
                            return;
                        }
                    }
                }
                shuffleVivo(vv, kf);
                sMainHandler.postDelayed(this, ms);
                return;
            }

            ViewGroup av = sActiveAospView != null ? sActiveAospView.get() : null;
            if (av != null && av.isAttachedToWindow() && av.isShown()) {
                shuffleAosp(av);
                sMainHandler.postDelayed(this, ms);
            }
        }
    };

    private RandomPinPadHooks() {}

    private static Field resolveVivoDigitField(View keyView) {
        if (keyView == null) return null;
        Class<?> c = keyView.getClass();
        Field f = sVivoDigitFieldMap.get(c);
        if (f == null) {
            f = MultiAudioHooks.findField(c, "mDigit");
            if (f != null) sVivoDigitFieldMap.put(c, f);
        }
        return f;
    }

    private static Field resolveVivoTextField(View keyView) {
        if (keyView == null) return null;
        Class<?> c = keyView.getClass();
        Field f = sVivoTextFieldMap.get(c);
        if (f == null) {
            f = MultiAudioHooks.findField(c, "mDigitText");
            if (f != null) sVivoTextFieldMap.put(c, f);
        }
        return f;
    }

    public static int init(ClassLoader cl) {
        int count = 0;
        String[] keyClasses = {
                "com.android.keyguard.VivoNumPadKey",
                "com.android.keyguard.vivo.global.VivoGlobalNumPadKey",
                "com.android.keyguard.vivo.bouncer.VivoNumPadKey"
        };
        for (int i = 0; i < keyClasses.length; i++) {
            Class<?> kc = XposedHelpers.findClassIfExists(keyClasses[i], cl);
            if (kc != null) {
                Field df = MultiAudioHooks.findField(kc, "mDigit");
                Field tf = MultiAudioHooks.findField(kc, "mDigitText");
                if (df != null) sVivoDigitFieldMap.put(kc, df);
                if (tf != null) sVivoTextFieldMap.put(kc, tf);
            }
        }
        Class<?> aospKeyCls = XposedHelpers.findClassIfExists("com.android.keyguard.NumPadKey", cl);
        if (aospKeyCls != null) {
            sAospDigitField = MultiAudioHooks.findField(aospKeyCls, "mDigit");
            sAospTextField = MultiAudioHooks.findField(aospKeyCls, "mDigitText");
            sAospKlondikeField = MultiAudioHooks.findField(aospKeyCls, "mKlondikeText");
        }

        // OriginOS 5 CN (verified on V2361A)
        count += hookVivoPin(cl, "com.android.keyguard.VivoPinView");
        count += hookVivoPin(cl, "com.android.keyguard.VivoPinViewComplex");
        // OriginOS 5 Global
        count += hookVivoPin(cl, "com.android.keyguard.vivo.global.VivoGlobalPinView");
        count += hookVivoPin(cl, "com.android.keyguard.vivo.global.VivoGlobalPinViewComplex");
        // OriginOS 6 fallback
        count += hookVivoPin(cl, "com.android.keyguard.vivo.bouncer.VivoPinView");
        count += hookVivoPin(cl, "com.android.keyguard.vivo.bouncer.VivoPinViewComplex");
        count += hookAospPin(cl);
        return count;
    }

    private static int getAutoShuffleMs() {
        int raw = ConfigStore.getInt("pin_auto_shuffle_ms", 0);
        if (raw < 1000) return 0;
        if (raw > 3000) return 3000;
        return raw;
    }

    private static void scheduleAutoShuffleVivo(View v, Field[] kf, Field resumeF) {
        sMainHandler.removeCallbacks(sAutoShuffleTask);
        sActiveVivoView = new WeakReference<View>(v);
        sActiveVivoKeyFields = kf;
        sActiveVivoResumeField = resumeF;
        sActiveAospView = null;
        int ms = getAutoShuffleMs();
        if (ConfigStore.isEnabled("random_pin_pad", false) && ms > 0) {
            sMainHandler.postDelayed(sAutoShuffleTask, ms);
        }
    }

    private static void scheduleAutoShuffleAosp(ViewGroup vg) {
        sMainHandler.removeCallbacks(sAutoShuffleTask);
        sActiveAospView = new WeakReference<ViewGroup>(vg);
        sActiveVivoView = null;
        sActiveVivoKeyFields = null;
        int ms = getAutoShuffleMs();
        if (ConfigStore.isEnabled("random_pin_pad", false) && ms > 0) {
            sMainHandler.postDelayed(sAutoShuffleTask, ms);
        }
    }

    private static void stopAutoShuffle() {
        sMainHandler.removeCallbacks(sAutoShuffleTask);
        sActiveVivoView = null;
        sActiveVivoKeyFields = null;
        sActiveVivoResumeField = null;
        sActiveAospView = null;
    }

    private static int hookVivoPin(ClassLoader cl, String className) {
        Class<?> cls = XposedHelpers.findClassIfExists(className, cl);
        if (cls == null) return 0;
        final Field[] keyFields = new Field[10];
        for (int d = 0; d < 10; d++) {
            keyFields[d] = MultiAudioHooks.findField(cls, "mKey" + d);
            if (keyFields[d] == null) return 0;
        }
        final Field resumeField = MultiAudioHooks.findField(cls, "mIsOnResume");

        int count = 0;
        Method[] methods = cls.getDeclaredMethods();
        for (int i = 0; i < methods.length; i++) {
            Method m = methods[i];
            String n = m.getName();
            int pc = m.getParameterTypes().length;
            try {
                if ("onFinishInflate".equals(n) && pc == 0) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!(param.thisObject instanceof View)) return;
                            View v = (View) param.thisObject;
                            captureOriginalVivo(v, keyFields);
                            if (ConfigStore.isEnabled("random_pin_pad", false)) {
                                shuffleVivo(v, keyFields);
                                v.setTag(TAG_NEEDS_SHUFFLE, Boolean.FALSE);
                            } else {
                                v.setTag(TAG_NEEDS_SHUFFLE, Boolean.TRUE);
                            }
                        }
                    });
                    count++;
                } else if ("onResume".equals(n) && pc == 1) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            boolean wasResumed = false;
                            if (param.thisObject instanceof View && resumeField != null) {
                                try {
                                    wasResumed = resumeField.getBoolean(param.thisObject);
                                } catch (Throwable ignored) {}
                            }
                            param.setObjectExtra("o5hf_was_resumed", Boolean.valueOf(wasResumed));
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!(param.thisObject instanceof View)) return;
                            View v = (View) param.thisObject;
                            captureOriginalVivo(v, keyFields);
                            if (!ConfigStore.isEnabled("random_pin_pad", false)) {
                                applyVivoPerm(v, keyFields, IDENTITY);
                                v.setTag(TAG_NEEDS_SHUFFLE, Boolean.TRUE);
                                stopAutoShuffle();
                            } else {
                                boolean wasResumed = Boolean.TRUE.equals(param.getObjectExtra("o5hf_was_resumed"));
                                if (!wasResumed || !Boolean.FALSE.equals(v.getTag(TAG_NEEDS_SHUFFLE))) {
                                    shuffleVivo(v, keyFields);
                                    v.setTag(TAG_NEEDS_SHUFFLE, Boolean.FALSE);
                                }
                                scheduleAutoShuffleVivo(v, keyFields, resumeField);
                            }
                        }
                    });
                    count++;
                } else if (("onPause".equals(n) || "onDetachedFromWindow".equals(n)) && pc == 0) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof View) {
                                View v = (View) param.thisObject;
                                v.setTag(TAG_NEEDS_SHUFFLE, Boolean.TRUE);
                                if (sActiveVivoView == null || sActiveVivoView.get() == v) {
                                    stopAutoShuffle();
                                }
                            } else {
                                stopAutoShuffle();
                            }
                        }
                    });
                    count++;
                } else if (n.startsWith("showWrongPassword") && pc == 0) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!(param.thisObject instanceof View)) return;
                            if (!ConfigStore.isEnabled("random_pin_pad", false)) return;
                            if (!ConfigStore.isEnabled("pin_shuffle_wrong", false)) return;
                            View v = (View) param.thisObject;
                            v.postDelayed(new DelayedShuffleRunnable(v, keyFields), 220L);
                        }
                    });
                    count++;
                } else if (n.startsWith("performNumberClick") && pc == 1 && m.getParameterTypes()[0] == int.class) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!(param.thisObject instanceof View)) return;
                            if (!ConfigStore.isEnabled("random_pin_pad", false)) return;
                            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Integer)) return;
                            int digit = ((Integer) param.args[0]).intValue();
                            if (digit < 0 || digit > 9) return;
                            View target = findVivoKeyForDigit((View) param.thisObject, keyFields, digit);
                            if (target != null) {
                                target.performClick();
                                param.setResult(null);
                            }
                        }
                    });
                    count++;
                }
            } catch (Throwable t) {
                XposedBridge.log(HookEntry.TAG + "ERR RandomPin " + className + "#" + n + ": " + t);
            }
        }
        return count;
    }

    private static int hookAospPin(ClassLoader cl) {
        Class<?> cls = XposedHelpers.findClassIfExists("com.android.keyguard.KeyguardPINView", cl);
        if (cls == null) return 0;
        int count = 0;
        Method[] methods = cls.getDeclaredMethods();
        for (int i = 0; i < methods.length; i++) {
            Method m = methods[i];
            if (m.getParameterTypes().length != 0) continue;
            try {
                if ("onFinishInflate".equals(m.getName())) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof ViewGroup
                                    && ConfigStore.isEnabled("random_pin_pad", false)) {
                                shuffleAosp((ViewGroup) param.thisObject);
                            }
                        }
                    });
                    count++;
                } else if ("startAppearAnimation".equals(m.getName())) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!(param.thisObject instanceof ViewGroup)) return;
                            ViewGroup vg = (ViewGroup) param.thisObject;
                            if (ConfigStore.isEnabled("random_pin_pad", false)) {
                                shuffleAosp(vg);
                                scheduleAutoShuffleAosp(vg);
                            } else {
                                applyAospPerm(vg, IDENTITY);
                                stopAutoShuffle();
                            }
                        }
                    });
                    count++;
                }
            } catch (Throwable ignored) {}
        }
        return count;
    }

    private static View[] extractVivoKeys(View pinView, Field[] keyFields) {
        View[] out = new View[10];
        for (int i = 0; i < 10; i++) {
            try {
                Object o = keyFields[i].get(pinView);
                if (!(o instanceof View)) return null;
                out[i] = (View) o;
            } catch (Throwable ignored) {
                return null;
            }
        }
        return out;
    }

    private static int[] captureOriginalVivo(View pinView, Field[] keyFields) {
        Object existing = pinView.getTag(TAG_ORIG_ID_TABLE);
        if (existing instanceof int[] && ((int[]) existing).length == 10) {
            return (int[]) existing;
        }
        View[] keys = extractVivoKeys(pinView, keyFields);
        if (keys == null) return null;
        int[] table = new int[10];
        Arrays.fill(table, View.NO_ID);
        for (int slot = 0; slot < 10; slot++) {
            View k = keys[slot];
            Object td = k.getTag(TAG_ORIG_DIGIT);
            Object ti = k.getTag(TAG_ORIG_ID);
            if (td instanceof Integer && ti instanceof Integer) {
                int d = ((Integer) td).intValue();
                int id = ((Integer) ti).intValue();
                if (d >= 0 && d <= 9 && id != View.NO_ID) {
                    table[d] = id;
                    continue;
                }
            }
            int id = k.getId();
            if (id == View.NO_ID) return null;
            k.setTag(TAG_ORIG_DIGIT, Integer.valueOf(slot));
            k.setTag(TAG_ORIG_ID, Integer.valueOf(id));
            table[slot] = id;
        }
        for (int i = 0; i < 10; i++) {
            if (table[i] == View.NO_ID) return null;
            for (int j = i + 1; j < 10; j++) {
                if (table[i] == table[j]) return null;
            }
        }
        pinView.setTag(TAG_ORIG_ID_TABLE, table);
        return table;
    }

    private static void applyVivoPerm(View pinView, Field[] keyFields, int[] perm) {
        if (perm == null || perm.length != 10) return;
        int[] origIds = captureOriginalVivo(pinView, keyFields);
        if (origIds == null) return;
        View[] keys = extractVivoKeys(pinView, keyFields);
        if (keys == null) return;
        Field sampleTextF = resolveVivoTextField(keys[0]);
        if (sampleTextF == null) return;

        int mask = 0;
        for (int i = 0; i < 10; i++) {
            if (perm[i] < 0 || perm[i] > 9) return;
            mask |= (1 << perm[i]);
        }
        if (mask != 0x3FF) return;

        for (int slot = 0; slot < 10; slot++) {
            View k = keys[slot];
            int digit = perm[slot];
            String ds = Integer.toString(digit);
            k.setId(origIds[digit]);
            try {
                Field df = resolveVivoDigitField(k);
                if (df != null) df.setInt(k, digit);
            } catch (Throwable ignored) {}
            try {
                Field tf = resolveVivoTextField(k);
                Object tv = tf != null ? tf.get(k) : null;
                if (tv instanceof TextView) {
                    CharSequence cur = ((TextView) tv).getText();
                    if (cur == null || !ds.equals(cur.toString())) {
                        ((TextView) tv).setText(ds);
                    }
                }
            } catch (Throwable ignored) {}
            k.setContentDescription(ds);
        }
    }

    private static void shuffleVivo(View pinView, Field[] keyFields) {
        int[] perm = nextPermutation();
        applyVivoPerm(pinView, keyFields, perm);
    }

    private static View findVivoKeyForDigit(View pinView, Field[] keyFields, int digit) {
        int[] origIds = captureOriginalVivo(pinView, keyFields);
        if (origIds == null) return null;
        int targetId = origIds[digit];
        View[] keys = extractVivoKeys(pinView, keyFields);
        if (keys == null) return null;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].getId() == targetId) return keys[i];
        }
        return null;
    }

    private static void collectAospKeys(ViewGroup root, List<View> out) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View c = root.getChildAt(i);
            if ("com.android.keyguard.NumPadKey".equals(c.getClass().getName())) {
                out.add(c);
            } else if (c instanceof ViewGroup) {
                collectAospKeys((ViewGroup) c, out);
            }
        }
    }

    private static void applyAospPerm(ViewGroup root, int[] perm) {
        if (sAospDigitField == null || sAospTextField == null) return;
        List<View> keys = new ArrayList<View>(10);
        collectAospKeys(root, keys);
        if (keys.size() != 10) return;
        View[] ordered = new View[10];
        for (int i = 0; i < keys.size(); i++) {
            View k = keys.get(i);
            Object td = k.getTag(TAG_ORIG_DIGIT);
            int d = -1;
            if (td instanceof Integer) {
                d = ((Integer) td).intValue();
            } else {
                try {
                    d = sAospDigitField.getInt(k);
                    if (d >= 0 && d <= 9) k.setTag(TAG_ORIG_DIGIT, Integer.valueOf(d));
                } catch (Throwable ignored) {}
            }
            if (d < 0 || d > 9) return;
            ordered[d] = k;
        }
        for (int slot = 0; slot < 10; slot++) {
            View k = ordered[slot];
            if (k == null) return;
            int digit = perm[slot];
            String ds = Integer.toString(digit);
            try {
                sAospDigitField.setInt(k, digit);
                Object tv = sAospTextField.get(k);
                if (tv instanceof TextView) ((TextView) tv).setText(ds);
                if (sAospKlondikeField != null) {
                    Object kv = sAospKlondikeField.get(k);
                    if (kv instanceof TextView) ((TextView) kv).setVisibility(View.GONE);
                }
            } catch (Throwable ignored) {}
            k.setContentDescription(ds);
        }
    }

    private static void shuffleAosp(ViewGroup root) {
        applyAospPerm(root, nextPermutation());
    }

    private static int[] nextPermutation() {
        int[] perm = new int[10];
        for (int i = 0; i < 10; i++) perm[i] = i;
        for (int attempt = 0; attempt < 3; attempt++) {
            for (int i = 9; i >= 1; i--) {
                int j = sRandom.nextInt(i + 1);
                int tmp = perm[i];
                perm[i] = perm[j];
                perm[j] = tmp;
            }
            if (!Arrays.equals(perm, IDENTITY)) break;
        }
        return perm;
    }

    private static final class DelayedShuffleRunnable implements Runnable {
        private final View view;
        private final Field[] keyFields;
        DelayedShuffleRunnable(View view, Field[] keyFields) {
            this.view = view;
            this.keyFields = keyFields;
        }
        @Override
        public void run() {
            if (ConfigStore.isEnabled("random_pin_pad", false)
                    && ConfigStore.isEnabled("pin_shuffle_wrong", false)
                    && view.isAttachedToWindow()) {
                shuffleVivo(view, keyFields);
            }
        }
    }
}
