package com.haicu256.originos5.companion.hooks;

import android.media.AudioAttributes;
import android.media.AudioManager;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;

/**
 * Multi-App Concurrent Audio Playback (system_server, OriginOS 5):
 * - FocusRequester#handleFocusLossFromGain (services.jar): keeps background streams on stack.
 * - VivoAudioFocusPolicy#checkStopForPreMusicApp (vivo-media.jar): blocks Vivo synthetic PAUSE key.
 * Always yields to same-app track switching, calls, ringtones, alarms, and recording.
 */
public final class MultiAudioHooks {
    private static final String PHONE_CALL_CLIENT_ID = "AudioFocus_For_Phone_Ring_And_Calls";

    private static volatile Field sFrPackage;
    private static volatile Field sFrUid;
    private static volatile Field sFrClientId;
    private static volatile Field sFrAttr;
    private static volatile Field sFrController;
    private static volatile Field sFrLossReceived;
    private static volatile Field sFrLossNotified;
    private static volatile Field sMfcRingOrCall;

    private static volatile Method sVapGetTopFocus;
    private static volatile Method sVapGetPreMusic;
    private static volatile Field sVapSetMode;

    private MultiAudioHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;
        count += initFocusRequester(cl);
        count += initVivoAudioFocusPolicy(cl);
        return count;
    }

    private static int initFocusRequester(ClassLoader cl) {
        int count = 0;
        try {
            Class<?> frCls = XposedHelpers.findClassIfExists("com.android.server.audio.FocusRequester", cl);
            if (frCls == null) {
                XposedBridge.log(HookEntry.TAG + "SKIP missing class: FocusRequester");
                return 0;
            }
            sFrPackage = findField(frCls, "mPackageName");
            sFrUid = findField(frCls, "mCallingUid");
            sFrClientId = findField(frCls, "mClientId");
            sFrAttr = findField(frCls, "mAttributes");
            sFrController = findField(frCls, "mFocusController");
            sFrLossReceived = findField(frCls, "mFocusLossReceived");
            sFrLossNotified = findField(frCls, "mFocusLossWasNotified");

            Class<?> mfcCls = XposedHelpers.findClassIfExists("com.android.server.audio.MediaFocusControl", cl);
            if (mfcCls != null) {
                sMfcRingOrCall = findField(mfcCls, "mRingOrCallActive");
            }

            FocusLossHook cb = new FocusLossHook();
            Method[] methods = frCls.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if ("handleFocusLossFromGain".equals(m.getName()) && m.getParameterTypes().length == 3) {
                    XposedBridge.hookMethod(m, cb);
                    count++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR MultiAudio FocusRequester: " + t);
        }
        return count;
    }

    private static int initVivoAudioFocusPolicy(ClassLoader cl) {
        int count = 0;
        try {
            Class<?> vapCls = XposedHelpers.findClassIfExists(
                    "com.vivo.vivoaudiopolicy.audio.focus.VivoAudioFocusPolicy", cl);
            if (vapCls == null) {
                XposedBridge.log(HookEntry.TAG + "SKIP missing class: VivoAudioFocusPolicy");
                return 0;
            }
            try {
                Method mTop = vapCls.getDeclaredMethod("getTopAudioFocusInfo");
                mTop.setAccessible(true);
                sVapGetTopFocus = mTop;
            } catch (Throwable ignored) {}
            try {
                Method mPre = vapCls.getDeclaredMethod("getPreMusicAppFocusInfo");
                mPre.setAccessible(true);
                sVapGetPreMusic = mPre;
            } catch (Throwable ignored) {}
            sVapSetMode = findField(vapCls, "mSetModeFocusInfo");

            Method twoArg = null;
            Method oneArg = null;
            Method[] methods = vapCls.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if ("checkStopForPreMusicApp".equals(m.getName())) {
                    int pc = m.getParameterTypes().length;
                    if (pc == 2) twoArg = m;
                    else if (pc == 1) oneArg = m;
                }
            }
            Method target = (twoArg != null) ? twoArg : oneArg;
            if (target != null) {
                XposedBridge.hookMethod(target, new VivoStopPreMusicHook());
                count++;
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR MultiAudio VivoAudioFocusPolicy: " + t);
        }
        return count;
    }

    static boolean isCallOrAlarmUsage(int usage) {
        return usage == AudioAttributes.USAGE_VOICE_COMMUNICATION
                || usage == AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING
                || usage == AudioAttributes.USAGE_ALARM
                || usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE;
    }

    static boolean isPkgAllowedForMultiAudio(String pkg) {
        Set<String> list = ConfigStore.getPkgList("multi_audio_pkgs", null);
        if (list.isEmpty()) return true;
        return pkg != null && list.contains(pkg);
    }

    static Field findField(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (Throwable ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    private static final class FocusLossHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("multi_audio_focus", false)) return;
            if (param.args == null || param.args.length < 2) return;
            Object gainObj = param.args[0];
            Object frWinner = param.args[1];
            Object frLoser = param.thisObject;
            if (!(gainObj instanceof Integer) || frWinner == null || frLoser == null) return;

            int focusGain = ((Integer) gainObj).intValue();
            if (!ConfigStore.isEnabled("multi_audio_no_duck", false)
                    && focusGain == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK) {
                return;
            }

            try {
                String loserPkg = sFrPackage != null ? (String) sFrPackage.get(frLoser) : null;
                String winnerPkg = sFrPackage != null ? (String) sFrPackage.get(frWinner) : null;
                int loserUid = sFrUid != null ? sFrUid.getInt(frLoser) : -1;
                int winnerUid = sFrUid != null ? sFrUid.getInt(frWinner) : -1;

                // Same app switching tracks/videos must still stop its previous stream
                if ((loserUid > 0 && winnerUid == loserUid)
                        || (loserPkg != null && !loserPkg.isEmpty() && loserPkg.equals(winnerPkg))) {
                    return;
                }

                // Always allow phone calls, VoIP calls, ringtones & alarms to pause music
                String winnerClientId = sFrClientId != null ? (String) sFrClientId.get(frWinner) : null;
                if (PHONE_CALL_CLIENT_ID.equals(winnerClientId)) {
                    return;
                }
                Object attrObj = sFrAttr != null ? sFrAttr.get(frWinner) : null;
                if (attrObj instanceof AudioAttributes) {
                    if (isCallOrAlarmUsage(((AudioAttributes) attrObj).getUsage())) {
                        return;
                    }
                }
                Object controller = sFrController != null ? sFrController.get(frLoser) : null;
                if (controller != null && sMfcRingOrCall != null && sMfcRingOrCall.getBoolean(controller)) {
                    return;
                }

                if (!isPkgAllowedForMultiAudio(loserPkg)) {
                    return;
                }

                if (sFrLossReceived != null && sFrLossNotified != null) {
                    if (sFrLossReceived.getInt(frLoser) == 0) {
                        sFrLossNotified.setBoolean(frLoser, false);
                    }
                }
                param.setResult(Boolean.FALSE);
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class VivoStopPreMusicHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("multi_audio_focus", false)) return;
            if (param.thisObject == null) return;

            if (param.args != null && param.args.length >= 2 && Boolean.TRUE.equals(param.args[1])) {
                return;
            }
            if (isPolicyInCall(param.thisObject)) {
                return;
            }

            Set<String> list = ConfigStore.getPkgList("multi_audio_pkgs", null);
            if (!list.isEmpty()) {
                String prePkg = extractPreMusicPkg(param.thisObject);
                if (prePkg == null || !list.contains(prePkg)) {
                    return;
                }
            }
            param.setResult(Boolean.FALSE);
        }

        private static boolean isPolicyInCall(Object policy) {
            try {
                if (sVapGetTopFocus != null) {
                    Object top = sVapGetTopFocus.invoke(policy);
                    if (top != null) {
                        Object same = XposedHelpers.callMethod(top, "hasSameClient", PHONE_CALL_CLIENT_ID);
                        if (Boolean.TRUE.equals(same)) return true;
                    }
                }
            } catch (Throwable ignored) {}
            try {
                if (sVapSetMode != null) {
                    Object modeInfo = sVapSetMode.get(policy);
                    if (modeInfo != null) {
                        Object mObj = XposedHelpers.callMethod(modeInfo, "getMode");
                        if (mObj instanceof Integer) {
                            int mode = ((Integer) mObj).intValue();
                            if (mode == AudioManager.MODE_IN_CALL
                                    || mode == AudioManager.MODE_IN_COMMUNICATION
                                    || mode == AudioManager.MODE_RINGTONE) {
                                return true;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
            return false;
        }

        private static String extractPreMusicPkg(Object policy) {
            try {
                if (sVapGetPreMusic != null) {
                    Object pre = sVapGetPreMusic.invoke(policy);
                    if (pre != null) {
                        Object pkg = XposedHelpers.callMethod(pre, "getPkgName");
                        if (pkg instanceof String) return (String) pkg;
                    }
                }
            } catch (Throwable ignored) {}
            return null;
        }
    }
}
