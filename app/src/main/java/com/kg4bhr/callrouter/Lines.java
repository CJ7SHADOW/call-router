package com.kg4bhr.callrouter;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.util.Log;

/** Helpers shared by the routing service and the "Call with…" picker. */
public final class Lines {
    private static final String TAG = "CallRouter";

    private Lines() {}

    private static boolean sameApp(PhoneAccountHandle a, PhoneAccountHandle b) {
        return a != null && b != null && a.getComponentName().equals(b.getComponentName());
    }

    /** The SIM (T-Mobile) calling account. */
    public static PhoneAccountHandle cellAccount(Context ctx, PhoneAccountHandle initial) {
        PhoneAccountHandle gw = new Prefs(ctx).groundwireAccount();
        if (initial != null && !sameApp(initial, gw)) return initial;
        TelecomManager tm = ctx.getSystemService(TelecomManager.class);
        try {
            PhoneAccountHandle def = tm.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL);
            if (def != null && !sameApp(def, gw)) return def;
            for (PhoneAccountHandle h : tm.getCallCapablePhoneAccounts()) {
                if (sameApp(h, gw)) continue;
                PhoneAccount a = null;
                try { a = tm.getPhoneAccount(h); } catch (RuntimeException ignored) { }
                String pkg = h.getComponentName().getPackageName();
                if ((a != null && a.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION))
                        || pkg.equals("com.android.phone") || pkg.startsWith("com.android.services.telephony")) {
                    return h;
                }
            }
        } catch (SecurityException e) {
            Log.w(TAG, "no permission to list accounts", e);
        }
        return null;
    }

    /** Place a call on a specific account, skipping routing for it. */
    public static boolean placeOn(Context ctx, String number, PhoneAccountHandle account) {
        if (account == null) return false;
        Bundle extras = new Bundle();
        extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account);
        new Prefs(ctx).markHandoff();
        try {
            ctx.getSystemService(TelecomManager.class).placeCall(Uri.fromParts("tel", number, null), extras);
            return true;
        } catch (SecurityException e) {
            Log.w(TAG, "placeCall denied", e);
            new Prefs(ctx).clearHandoff();
            return false;
        }
    }

    /**
     * Hold call volume at its minimum while a dial-in call works through the Voice menu, then restore it.
     * Starts when the call actually connects (the call's audio path, e.g. Bluetooth, only exists then)
     * and re-applies every half second in case the audio moves to another device.
     * Each "," in the dial string is a pause of about 3 seconds.
     */
    public static void quietDuringMenu(Context ctx, String dial) {
        if (!new Prefs(ctx).gvQuiet()) return;
        int commas = 0;
        for (char ch : dial.toCharArray()) if (ch == ',') commas++;
        final long holdMs = commas * 3000L + 1500L;
        final Context app = ctx.getApplicationContext();
        final android.media.AudioManager am = app.getSystemService(android.media.AudioManager.class);
        final android.telephony.TelephonyManager tm = app.getSystemService(android.telephony.TelephonyManager.class);
        final int stream = android.media.AudioManager.STREAM_VOICE_CALL;
        final Handler h = new Handler(Looper.getMainLooper());

        final class Quiet extends android.telephony.TelephonyCallback
                implements android.telephony.TelephonyCallback.CallStateListener {
            boolean started, done;
            int old = -1;
            long endAt;

            @Override public void onCallStateChanged(int state) {
                if (state == android.telephony.TelephonyManager.CALL_STATE_OFFHOOK && !started) {
                    started = true;
                    endAt = android.os.SystemClock.uptimeMillis() + holdMs;
                    old = am.getStreamVolume(stream);
                    hold();
                } else if (state == android.telephony.TelephonyManager.CALL_STATE_IDLE && started) {
                    finish();
                }
            }

            void hold() {
                if (done) return;
                if (android.os.SystemClock.uptimeMillis() >= endAt) { finish(); return; }
                int now = am.getStreamVolume(stream);
                int min = am.getStreamMinVolume(stream);
                if (now > min) {
                    if (now != min && old < now) old = now; // audio moved to a louder device; restore to that
                    try { am.setStreamVolume(stream, min, 0); } catch (SecurityException ignored) { }
                }
                h.postDelayed(this::hold, 500);
            }

            void finish() {
                if (done) return;
                done = true;
                try { tm.unregisterTelephonyCallback(this); } catch (RuntimeException ignored) { }
                if (old >= 0) {
                    try { am.setStreamVolume(stream, old, 0); } catch (SecurityException ignored) { }
                }
            }
        }

        final Quiet q = new Quiet();
        try {
            tm.registerTelephonyCallback(app.getMainExecutor(), q);
        } catch (SecurityException e) {
            Log.w(TAG, "no phone-state permission; can't lower menu volume", e);
            return;
        }
        // Give up if the call never connects.
        h.postDelayed(() -> { if (!q.started) q.finish(); }, 30_000);
    }

    /** Give a call a moment to start, then open the app carrying it (needs "Display over other apps"). */
    public static void bringToFront(Context ctx, String pkg) {
        final Context app = ctx.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!Settings.canDrawOverlays(app)) return;
            Intent i = app.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try { app.startActivity(i); } catch (RuntimeException e) { Log.w(TAG, "couldn't open " + pkg, e); }
        }, 1200);
    }
}
