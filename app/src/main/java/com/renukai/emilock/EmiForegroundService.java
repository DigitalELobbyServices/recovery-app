
package com.renukai.emilock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

public class EmiForegroundService extends Service {

    private static final String TAG = "EMILock";
    private static final String CHANNEL_ID = "emilock_status_channel";
    private static final int NOTIFICATION_ID = 4101;

    private static final long OFFLINE_TIMER_INTERVAL_MS = 10_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean checking = false;

    private static volatile boolean serviceActive = false;

    static void start(Context context) {
        Context app = context.getApplicationContext();
        try {
            Intent intent = new Intent(app, EmiForegroundService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.startForegroundService(intent);
            } else {
                app.startService(intent);
            }
            serviceActive = true;
            Log.i(TAG, "Foreground service start requested");
        } catch (Exception e) {
            serviceActive = false;
            Log.e(TAG, "Foreground service could not be started", e);
        }
    }

    static void stop(Context context) {
        serviceActive = false;
        Context app = context.getApplicationContext();
        try {
            Intent intent = new Intent(app, EmiForegroundService.class);
            app.stopService(intent);
            Log.i(TAG, "Foreground service stop requested");
        } catch (Exception e) {
            Log.e(TAG, "Foreground service could not be stopped", e);
        }
    }

    static boolean isRunning(Context context) {
        if (serviceActive) {
            return true;
        }

        Context app = context.getApplicationContext();
        android.app.ActivityManager manager =
                (android.app.ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);

        if (manager != null) {
            try {
                for (android.app.ActivityManager.RunningServiceInfo service :
                        manager.getRunningServices(Integer.MAX_VALUE)) {
                    if (EmiForegroundService.class.getName().equals(service.service.getClassName())) {
                        serviceActive = true;
                        return true;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    // Existing server check: every 2 minutes.
    private final Runnable checkTask = new Runnable() {
        @Override
        public void run() {
            if (!isRunning) {
                return;
            }

            if (checking) {
                handler.postDelayed(this, EmiSync.POLL_INTERVAL_MS);
                return;
            }

            checking = true;

            try {
                EmiSync.checkNow(getApplicationContext(), (result, message) -> {
                    checking = false;

                    Log.i(TAG, "Foreground service check: "
                            + result + ", " + message);

                    if (!isStopped()) {
                        handler.removeCallbacks(this);
                        handler.postDelayed(this, EmiSync.POLL_INTERVAL_MS);
                    }
                });
            } catch (Exception e) {
                checking = false;
                Log.e(TAG, "Server status check failed", e);

                if (!isStopped()) {
                    handler.postDelayed(this, EmiSync.POLL_INTERVAL_MS);
                }
            }
        }
    };

    // Independent offline timer: checked every 10 seconds.
    private final Runnable offlineTimerTask = new Runnable() {
        @Override
        public void run() {
            if (!isRunning) {
                return;
            }

            try {
                Context app = getApplicationContext();

                // A fully released device must never be locked by this timer.
                if (!EmiPolicy.isReleased(app)) {

                    EmiGracePeriod.Assessment assessment = EmiPolicy.assessInstallments(app);
                    if (assessment.phase == EmiGracePeriod.Phase.REMINDER
                            || assessment.phase == EmiGracePeriod.Phase.ENFORCE) {
                        EmiSync.updateInstallmentScreen(app, assessment);
                    }

                    boolean offlineExpired = OfflineProtection.checkAndLockIfExpired(app, assessment);

                    if (offlineExpired) {
                        launchOfflineLockIfNeeded();
                    }
                }

            } catch (Exception e) {
                Log.e(TAG, "Offline timer check failed", e);
            }

            if (isRunning) {
                handler.postDelayed(this, OFFLINE_TIMER_INTERVAL_MS);
            }
        }
    };

    private void launchOfflineLockIfNeeded() {

        if (EmiPolicy.isReleased(this)) {
            Log.w(TAG, "Offline lock skipped: device already released");
            return;
        }

        if (LockActivity.isShowing()) {
            Log.i(TAG, "Offline lock: LockActivity already showing");
            return;
        }

        try {
            Intent intent = new Intent(this, LockActivity.class);
            intent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP
            );

            startActivity(intent);

            Log.e(TAG, "Offline timeout expired: LockActivity launch requested");

        } catch (Exception e) {
            Log.e(TAG, "Offline LockActivity launch failed", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        serviceActive = true;
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(NOTIFICATION_ID, buildNotification());
            serviceActive = true;
            isRunning = true;

            // Initialize only if no timer has been saved previously.
            // Existing offline timer will never be reset here.
            OfflineProtection.initialize(getApplicationContext());

            handler.removeCallbacks(checkTask);
            handler.post(checkTask);

            // Start independent 10-second offline timer checks.
            handler.removeCallbacks(offlineTimerTask);
            handler.post(offlineTimerTask);

            Log.i(TAG, "Foreground service started with offline protection");

        } catch (Exception e) {
            serviceActive = false;
            Log.e(TAG, "Could not start foreground service", e);
            stopSelf();
        }

        return START_STICKY;
    }

    private boolean isStopped() {
        return !isRunning;
    }

    private boolean isRunning = true;

    @Override
    public void onDestroy() {
        serviceActive = false;
        isRunning = false;

        handler.removeCallbacks(checkTask);
        handler.removeCallbacks(offlineTimerTask);

        Log.i(TAG, "Foreground service stopped");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        Notification.Builder builder;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }

        return builder
                .setContentTitle("EMILock Protection Active")
                .setContentText("EMI payment status monitoring is active")
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setOngoing(true)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "EMILock Status Monitoring",
                    NotificationManager.IMPORTANCE_LOW
            );

            channel.setDescription(
                    "Notification for EMI payment status monitoring"
            );

            NotificationManager manager =
                    (NotificationManager) getSystemService(
                            Context.NOTIFICATION_SERVICE
                    );

            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }
}
