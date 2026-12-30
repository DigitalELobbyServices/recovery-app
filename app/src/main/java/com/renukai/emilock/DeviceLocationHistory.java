package com.renukai.emilock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/**
 * Tracks the device's background location (latitude, longitude, accuracy, provider, timestamp)
 * for the management/vendor dashboard.
 */
public final class DeviceLocationHistory {

    private static final String TAG = "EMILock";
    private static final String PREFS = "location_activity_prefs";
    private static final String KEY_ENABLED = "location_tracking_enabled";

    private DeviceLocationHistory() {}

    public static boolean isTrackingEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, true);
    }

    public static void setTrackingEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static boolean hasPermission(Context context) {
        Context app = context.getApplicationContext();
        boolean fine = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean coarse = app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        return fine || coarse;
    }

    public static boolean isEnabled(Context context) {
        // Location tracking works for both Newly Purchased (Device Owner) and Already Owned devices
        // as long as tracking is enabled and location permission is granted.
        return isTrackingEnabled(context) && hasPermission(context);
    }

    @SuppressLint("MissingPermission")
    public static Location getLastKnownLocation(Context context) {
        if (!isEnabled(context)) {
            return null;
        }
        Context app = context.getApplicationContext();
        LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            return null;
        }

        Location bestLocation = null;
        try {
            List<String> providers = lm.getProviders(true);
            if (providers != null) {
                for (String provider : providers) {
                    Location l = lm.getLastKnownLocation(provider);
                    if (l == null) {
                        continue;
                    }
                    if (bestLocation == null || l.getTime() > bestLocation.getTime()
                            || (l.getTime() == bestLocation.getTime() && l.getAccuracy() < bestLocation.getAccuracy())) {
                        bestLocation = l;
                    }
                }
            }
        } catch (SecurityException e) {
            Log.w(TAG, "Location permission denied while reading location", e);
        } catch (RuntimeException e) {
            Log.w(TAG, "Location provider unavailable", e);
        }

        return bestLocation;
    }

    static void addCoordinates(Context context, JSONObject payload) throws JSONException {
        Location location = getLastKnownLocation(context);
        if (location != null) {
            payload.put("latitude", String.format(Locale.US, "%.7f", location.getLatitude()));
            payload.put("longitude", String.format(Locale.US, "%.7f", location.getLongitude()));
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}