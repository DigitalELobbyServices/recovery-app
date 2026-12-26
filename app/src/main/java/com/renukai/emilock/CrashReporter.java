package com.renukai.emilock;

import android.util.Log;
import com.google.firebase.crashlytics.FirebaseCrashlytics;

/**
 * Helper class for logging errors, exceptions, and custom diagnostics to Firebase Crashlytics.
 */
public final class CrashReporter {

    private static final String TAG = "EMILock";

    private CrashReporter() {}

    /**
     * Logs a diagnostic message to Crashlytics log buffer.
     */
    public static void log(String message) {
        Log.i(TAG, message);
        try {
            FirebaseCrashlytics.getInstance().log(message);
        } catch (Exception e) {
            Log.w(TAG, "Crashlytics log failed", e);
        }
    }

    /**
     * Reports a non-fatal exception to Firebase Crashlytics.
     */
    public static void recordException(Throwable throwable) {
        if (throwable == null) return;
        Log.e(TAG, "Non-fatal exception recorded: " + throwable.getMessage(), throwable);
        try {
            FirebaseCrashlytics.getInstance().recordException(throwable);
        } catch (Exception e) {
            Log.w(TAG, "Crashlytics recordException failed", e);
        }
    }

    /**
     * Attaches a key-value attribute to Crashlytics reports (e.g., Device Owner status, IMEI, etc.).
     */
    public static void setCustomKey(String key, String value) {
        if (key == null || value == null) return;
        try {
            FirebaseCrashlytics.getInstance().setCustomKey(key, value);
        } catch (Exception e) {
            Log.w(TAG, "Crashlytics setCustomKey failed", e);
        }
    }
}
