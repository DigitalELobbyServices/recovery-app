
package com.renukai.emilock;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

public final class EmiUpdateState {

    private static final String TAG = "EmiUpdateState";

    private static final String PREF_NAME = "emilock_update_state";

    private static final String KEY_STATUS = "install_status";
    private static final String KEY_MESSAGE = "install_message";
    private static final String KEY_VERSION = "install_version";

    public static final String STATUS_NONE = "NONE";
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";

    private EmiUpdateState() {
    }

    private static SharedPreferences getPreferences(Context context) {

        if (context == null) {
            throw new IllegalArgumentException("Context cannot be null");
        }

        return context.getApplicationContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static boolean savePending(Context context, int versionCode) {

        if (versionCode <= 0) {
            Log.e(TAG, "Invalid update version code");
            return false;
        }

        boolean saved = getPreferences(context).edit()
                .putString(KEY_STATUS, STATUS_PENDING)
                .putString(KEY_MESSAGE, "Installation in progress")
                .putInt(KEY_VERSION, versionCode)
                .commit();

        if (!saved) {
            Log.e(TAG, "Failed to save pending installation state");
        }

        return saved;
    }

    public static boolean saveSuccess(Context context, int versionCode) {

        if (versionCode <= 0) {
            Log.e(TAG, "Invalid successful update version code");
            return false;
        }

        boolean saved = getPreferences(context).edit()
                .putString(KEY_STATUS, STATUS_SUCCESS)
                .putString(KEY_MESSAGE, "Update installed successfully")
                .putInt(KEY_VERSION, versionCode)
                .commit();

        if (!saved) {
            Log.e(TAG, "Failed to save successful installation state");
        }

        return saved;
    }

    public static boolean saveFailure(Context context, String message) {

        String failureMessage = (message == null || message.trim().isEmpty())
                ? "Installation failed"
                : message.trim();

        boolean saved = getPreferences(context).edit()
                .putString(KEY_STATUS, STATUS_FAILED)
                .putString(KEY_MESSAGE, failureMessage)
                .commit();

        if (!saved) {
            Log.e(TAG, "Failed to save installation failure state");
        }

        return saved;
    }

    public static String getStatus(Context context) {

        return getPreferences(context)
                .getString(KEY_STATUS, STATUS_NONE);
    }

    public static String getMessage(Context context) {

        return getPreferences(context)
                .getString(KEY_MESSAGE, "No installation result");
    }

    public static int getVersion(Context context) {

        return getPreferences(context)
                .getInt(KEY_VERSION, 0);
    }

    public static boolean clear(Context context) {

        boolean cleared = getPreferences(context)
                .edit()
                .clear()
                .commit();

        if (!cleared) {
            Log.e(TAG, "Failed to clear update state");
        }

        return cleared;
    }
}
