
package com.renukai.emilock;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

final class OfflineProtection {

    private static final String TAG = "EMILock_Offline";

    private static final String PREFS = "emilock_offline_protection";

    private static final String KEY_LAST_SUCCESS = "last_success_time";
    private static final String KEY_OFFLINE_SINCE = "offline_since";
    private static final String KEY_LOCKED = "offline_locked";
    private static final String KEY_LOCKED_TIMEOUT_MS = "offline_locked_timeout_ms";

    static final long GRACE_PERIOD_MS = 48L * 60L * 60L * 1000L;

    private OfflineProtection() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * Initializes the offline timer without resetting an existing timer.
     * Call when the monitoring service starts.
     */
    static synchronized void initialize(Context context) {
        if (!EmiPolicy.isRegistered(context)) return;

        SharedPreferences p = prefs(context);

        long lastSuccess = p.getLong(KEY_LAST_SUCCESS, 0L);
        long offlineSince = p.getLong(KEY_OFFLINE_SINCE, 0L);

        if (lastSuccess == 0L && offlineSince == 0L) {
            p.edit()
                    .putLong(KEY_OFFLINE_SINCE, System.currentTimeMillis())
                    .commit();

            Log.w(TAG, "First offline timer initialized");
        }
    }

    /**
     * Reset the offline timer after successful registration or a verified loan schedule refresh.
     */
    static synchronized void recordSuccessfulServerResponse(Context context) {

        long now = System.currentTimeMillis();

        prefs(context).edit()
                .putLong(KEY_LAST_SUCCESS, now)
                .putLong(KEY_OFFLINE_SINCE, 0L)
                .putBoolean(KEY_LOCKED, false)
                .commit();

        Log.i(TAG, "Successful server response. Offline timer reset.");
    }

    /**
     * Checks whether 48 hours have passed since the last successful
     * server response, or since the first check if no success exists.
     *
     * Repeated failures never reset this timer.
     */
    static synchronized boolean checkAndLockIfExpired(
            Context context, EmiGracePeriod.Assessment assessment) {
        if (!EmiPolicy.isRegistered(context)) return false;

        SharedPreferences p = prefs(context);
        if (assessment.protectsAccess()) {
            if (p.getBoolean(KEY_LOCKED, false)) p.edit().putBoolean(KEY_LOCKED, false).apply();
            return false;
        }

        long now = System.currentTimeMillis();

        long lastSuccess = p.getLong(KEY_LAST_SUCCESS, 0L);

        long startTime;

        if (lastSuccess > 0L) {
            startTime = lastSuccess;
        } else {
            startTime = p.getLong(KEY_OFFLINE_SINCE, 0L);

            if (startTime == 0L) {
                startTime = now;

                p.edit()
                        .putLong(KEY_OFFLINE_SINCE, startTime)
                        .commit();
            }
        }

        // Handle a device clock moving backwards.
        if (now < startTime) {
            startTime = now;

            if (lastSuccess > 0L) {
                p.edit().putLong(KEY_LAST_SUCCESS, now).commit();
            } else {
                p.edit().putLong(KEY_OFFLINE_SINCE, now).commit();
            }

            Log.w(TAG, "Device clock moved backwards");
        }

        long elapsed = now - startTime;
        boolean locked = p.getBoolean(KEY_LOCKED, false);
        boolean lockedForCurrentTimeout = locked
                && p.getLong(KEY_LOCKED_TIMEOUT_MS, 0L) == GRACE_PERIOD_MS;

        if (elapsed >= GRACE_PERIOD_MS) {
            if (!lockedForCurrentTimeout) {
                p.edit()
                        .putBoolean(KEY_LOCKED, true)
                        .putLong(KEY_LOCKED_TIMEOUT_MS, GRACE_PERIOD_MS)
                        .commit();

                Log.e(TAG, "Offline grace period expired. Offline lock enabled.");
            }

            return true;
        }

        // A lock saved under the old timeout must meet the new threshold.
        if (locked && !lockedForCurrentTimeout) {
            p.edit().putBoolean(KEY_LOCKED, false).apply();
        }
        return lockedForCurrentTimeout;
    }

    static synchronized boolean isLocked(Context context) {
        if (!EmiPolicy.isRegistered(context)) return false;

        SharedPreferences p = prefs(context);
        return p.getBoolean(KEY_LOCKED, false)
                && (p.getLong(KEY_LOCKED_TIMEOUT_MS, 0L) == GRACE_PERIOD_MS
                || getRemainingTime(context) == 0L);
    }

    static long getRemainingTime(Context context) {

        SharedPreferences p = prefs(context);

        long lastSuccess = p.getLong(KEY_LAST_SUCCESS, 0L);

        long startTime = lastSuccess > 0L
                ? lastSuccess
                : p.getLong(KEY_OFFLINE_SINCE, 0L);

        if (startTime == 0L) {
            return GRACE_PERIOD_MS;
        }

        long elapsed = Math.max(0L, System.currentTimeMillis() - startTime);

        return Math.max(0L, GRACE_PERIOD_MS - elapsed);
    }
}
