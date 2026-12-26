package com.renukai.emilock;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

public final class OverlayPermissionHelper {

    private OverlayPermissionHelper() {
    }

    public static boolean hasPermission(Activity activity) {
        return Settings.canDrawOverlays(activity);
    }

    public static void requestPermission(Activity activity) {
        if (hasPermission(activity)) {
            return;
        }

        Intent intent = new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + activity.getPackageName())
        );

        activity.startActivity(intent);
    }
}
