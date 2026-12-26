package com.renukai.emilock;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.CallLog;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Reports the latest call timestamp and number during sync, and includes its type
 * when submitting a loan.
 */
public final class CallLogHistory {

    private static final String TAG = "EMILock";
    private static final String PREFS = "call_activity_prefs";
    private static final String KEY_CONSENT = "consent_given";
    private static final String KEY_CONSENT_AT = "consent_at";
    private static final String KEY_LAST_REPORTED_TIME = "last_reported_call_at";
    private static final String KEY_LAST_REPORTED_NUMBER = "last_reported_call_number";

    private static final AtomicBoolean UPLOAD_IN_PROGRESS = new AtomicBoolean(false);

    private CallLogHistory() {}

    public static boolean hasConsent(Context context) {
        return prefs(context).getBoolean(KEY_CONSENT, false);
    }

    public static void setConsent(Context context, boolean granted) {
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.putBoolean(KEY_CONSENT, granted);
        if (granted) {
            editor.putLong(KEY_CONSENT_AT, System.currentTimeMillis());
        } else {
            editor.remove(KEY_CONSENT_AT);
            editor.remove(KEY_LAST_REPORTED_TIME);
            editor.remove(KEY_LAST_REPORTED_NUMBER);
        }
        editor.apply();
    }

    public static boolean hasPermission(Context context) {
        return context.getApplicationContext()
                .checkSelfPermission(Manifest.permission.READ_CALL_LOG)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isEnabled(Context context) {
        // Call log tracking runs ONLY on newly purchased / Device Owner managed devices
        if (!EmiPolicy.isDeviceOwner(context)) {
            return false;
        }
        if (hasPermission(context) && !prefs(context).contains(KEY_CONSENT)) {
            setConsent(context, true);
        }
        return hasConsent(context) && hasPermission(context);
    }

    /** The latest call log entry. */
    public static final class LastCallInfo {
        public final long timestamp;
        public final String number;
        private final int type;

        private LastCallInfo(long timestamp, String number, int type) {
            this.timestamp = timestamp;
            this.number = number != null ? number : "";
            this.type = type;
        }
    }

    /**
     * Reads the last call's timestamp and phone number.
     * @return LastCallInfo or null if disabled, empty, or unreadable.
     */
    public static LastCallInfo readLastCallInfo(Context context) {
        if (!isEnabled(context)) {
            return null;
        }
        String[] columns = {CallLog.Calls.DATE, CallLog.Calls.NUMBER, CallLog.Calls.TYPE};
        try (Cursor cursor = context.getApplicationContext().getContentResolver().query(
                CallLog.Calls.CONTENT_URI,
                columns,
                null,
                null,
                CallLog.Calls.DATE + " DESC")) {

            if (cursor != null && cursor.moveToFirst()) {
                long date = cursor.getLong(0);
                String number = cursor.getString(1);
                if (date > 0 && number != null && !number.trim().isEmpty()) {
                    return new LastCallInfo(date, number.trim(), cursor.getInt(2));
                }
            }
        } catch (SecurityException e) {
            Log.w(TAG, "READ_CALL_LOG permission revoked or denied", e);
        } catch (RuntimeException e) {
            Log.w(TAG, "CallLog content provider unavailable", e);
        }
        return null;
    }

    static JSONObject loanCallLog(LastCallInfo call) throws JSONException {
        if (call == null) return null;

        JSONObject callLog = new JSONObject();
        callLog.put("last_call", callTypeLabel(call.type));
        callLog.put("phone", call.number);
        callLog.put("reported_at", formatTimestamp(System.currentTimeMillis()));
        return callLog;
    }

    private static String formatTimestamp(long timestamp) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("Asia/Kolkata"));
        return format.format(new Date(timestamp));
    }

    private static String callTypeLabel(int type) {
        switch (type) {
            case CallLog.Calls.INCOMING_TYPE:
                return "Incoming call";
            case CallLog.Calls.OUTGOING_TYPE:
                return "Outgoing call";
            case CallLog.Calls.MISSED_TYPE:
                return "Missed call";
            case CallLog.Calls.REJECTED_TYPE:
                return "Rejected call";
            case CallLog.Calls.BLOCKED_TYPE:
                return "Blocked call";
            case CallLog.Calls.VOICEMAIL_TYPE:
                return "Voicemail";
            case CallLog.Calls.ANSWERED_EXTERNALLY_TYPE:
                return "Answered externally";
            default:
                return "Unknown call";
        }
    }

    static void reportIfChanged(Context context, String generation, String confirmedCustomerUuid) {
        if (!UPLOAD_IN_PROGRESS.compareAndSet(false, true)) return;

        try {
            if (!generation.equals(EmiPolicy.profileGeneration(context))) return;
            LastCallInfo call = readLastCallInfo(context);
            if (call == null) return;

            String customerUuid = EmiPolicy.resolveCallLogCustomer(
                    context, generation, confirmedCustomerUuid, call.timestamp);
            if (customerUuid.isEmpty()) return;

            JSONObject payload = new JSONObject();
            payload.put("customers_id", customerUuid);
            payload.put("last_call", formatTimestamp(call.timestamp));
            payload.put("incoming_phone", call.number);
            payload.put("reported_at", formatTimestamp(System.currentTimeMillis()));
            DeviceLocationHistory.addCoordinates(context, payload);

            String token = EmiPolicy.getAuthToken(context);
            if (!generation.equals(EmiPolicy.profileGeneration(context)) || !isEnabled(context)) return;
            if (EmiServer.uploadCallActivity(payload, token)) {
                EmiPolicy.recordCallLogUpload(context, generation, call.timestamp);
            }
        } catch (JSONException | RuntimeException e) {
            Log.w(TAG, "Could not report call activity", e);
        } finally {
            UPLOAD_IN_PROGRESS.set(false);
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}