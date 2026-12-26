
package com.renukai.emilock;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class EmiAutoUpdater {

    private static final String TAG = "EmiAutoUpdater";

    private static final ExecutorService EXECUTOR =
            Executors.newSingleThreadExecutor();

    private static final Handler MAIN_HANDLER =
            new Handler(Looper.getMainLooper());

    private EmiAutoUpdater() {
        // Utility class
    }

    public interface Listener {

        void onUpdateAvailable(
                EmiUpdateServer.UpdateInfo updateInfo,
                int currentVersion
        );

        void onNoUpdate(int currentVersion);

        void onError(String message);
    }

    public static void checkForUpdate(
            Context context,
            Listener listener
    ) {

        if (context == null || listener == null) {
            return;
        }

        Context appContext = context.getApplicationContext();

        EXECUTOR.execute(() -> {

            try {

                // Step 1: Read installed app version
                PackageInfo packageInfo =
                        appContext.getPackageManager()
                                .getPackageInfo(
                                        appContext.getPackageName(),
                                        0
                                );

                int currentVersion = packageInfo.versionCode;

                Log.i(TAG,
                        "Current app version: " + currentVersion);

                // Step 2: Fetch latest version from GitHub Releases
                EmiUpdateServer.UpdateInfo updateInfo =
                        EmiUpdateServer.fetchLatestUpdate();

                Log.i(TAG,
                        "Server version: " + updateInfo.versionCode);

                // Step 3: Compare versions
                if (updateInfo.versionCode > currentVersion) {

                    Log.i(TAG, "New update available");

                    MAIN_HANDLER.post(() ->
                            listener.onUpdateAvailable(
                                    updateInfo,
                                    currentVersion
                            )
                    );

                } else {

                    Log.i(TAG, "App is already up to date");

                    MAIN_HANDLER.post(() ->
                            listener.onNoUpdate(currentVersion)
                    );
                }

            } catch (Exception e) {

                Log.e(TAG,
                        "Update check failed",
                        e);

                String errorMessage = e.getMessage();

                if (errorMessage == null ||
                        errorMessage.trim().isEmpty()) {
                    errorMessage = "Unable to check for updates";
                }

                final String message = errorMessage;

                MAIN_HANDLER.post(() ->
                        listener.onError(message)
                );
            }
        });
    }
}
