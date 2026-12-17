package com.kg4bhr.callrouter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;

/**
 * Short foreground service: holds call volume at minimum while the Google Voice menu plays,
 * then puts it back. Being in the foreground keeps Android from freezing the app mid-call.
 */
public class QuietService extends Service {
    static final String EXTRA_HOLD_MS = "holdMs";
    static volatile boolean running;

    private static final int STREAM = AudioManager.STREAM_VOICE_CALL;
    private final Handler h = new Handler(Looper.getMainLooper());
    private AudioManager am;
    private TelephonyManager tm;
    private Prefs prefs;
    private Listener listener;
    private long holdMs, endAt;
    private boolean started, done;
    private int old = -1;

    private final class Listener extends TelephonyCallback implements TelephonyCallback.CallStateListener {
        @Override public void onCallStateChanged(int state) {
            if (state == TelephonyManager.CALL_STATE_OFFHOOK && !started) {
                started = true;
                endAt = SystemClock.uptimeMillis() + holdMs;
                old = am.getStreamVolume(STREAM);
                prefs.setPendingVolume(old);
                hold();
            } else if (state == TelephonyManager.CALL_STATE_IDLE && started) {
                finish();
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        if (running) return START_NOT_STICKY; // already quieting a call
        running = true;
        am = getSystemService(AudioManager.class);
        tm = getSystemService(TelephonyManager.class);
        prefs = new Prefs(this);
        holdMs = intent == null ? 9000 : intent.getLongExtra(EXTRA_HOLD_MS, 9000);
        listener = new Listener();
        try {
            tm.registerTelephonyCallback(getMainExecutor(), listener);
        } catch (SecurityException e) {
            finish();
            return START_NOT_STICKY;
        }
        h.postDelayed(() -> { if (!started) finish(); }, 30_000); // call never connected
        h.postDelayed(this::finish, 120_000);                     // hard stop, whatever happens
        return START_NOT_STICKY;
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("dialin", "Google Voice dial-in",
                NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "dialin")
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle("Connecting through Google Voice…")
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
        } else {
            startForeground(7, n);
        }
    }

    private void hold() {
        if (done) return;
        if (SystemClock.uptimeMillis() >= endAt) { finish(); return; }
        int now = am.getStreamVolume(STREAM);
        int min = am.getStreamMinVolume(STREAM);
        if (now > min) {
            old = now; // audio moved (e.g. to Bluetooth) and picked up that device's level; restore to it
            prefs.setPendingVolume(old);
            try { am.setStreamVolume(STREAM, min, 0); } catch (SecurityException ignored) { }
        }
        h.postDelayed(this::hold, 400);
    }

    private void finish() {
        if (done) return;
        done = true;
        h.removeCallbacksAndMessages(null);
        if (listener != null) {
            try { tm.unregisterTelephonyCallback(listener); } catch (RuntimeException ignored) { }
        }
        if (old >= 0) {
            try { am.setStreamVolume(STREAM, old, 0); } catch (SecurityException ignored) { }
        }
        if (prefs != null) prefs.setPendingVolume(-1);
        running = false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onTimeout(int startId, int fgsType) { finish(); } // short-service time limit (API 35+)

    @Override
    public void onTimeout(int startId) { finish(); } // API 34

    @Override
    public void onDestroy() { finish(); super.onDestroy(); }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
