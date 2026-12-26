package com.renukai.emilock;

import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class EmiUpdateInstaller {

    private static final String TAG = "EmiUpdateInstaller";

    private static final String PACKAGE_NAME =
            "com.renukai.emilock";

    private static final String EXTRA_VERSION_CODE =
            "emilock_update_version_code";

    private static final String EXTRA_SESSION_ID =
            "emilock_update_session_id";

    private static final ExecutorService EXECUTOR =
            Executors.newSingleThreadExecutor();

    private static final ConcurrentHashMap<Integer, InstallListener>
            LISTENERS = new ConcurrentHashMap<>();

    private EmiUpdateInstaller() {
    }

    public interface InstallListener {
        void onSuccess();
        void onFailure(String message);
    }

    public static void install(
            Context context,
            File apkFile,
            InstallListener listener
    ) {

        if (context == null || apkFile == null || listener == null) {
            notifyFailure(listener, "Invalid installation arguments");
            return;
        }

        Context appContext = context.getApplicationContext();

        if (appContext == null) {
            appContext = context;
        }

        final Context applicationContext = appContext;

        try {

            EXECUTOR.execute(() -> {

                int sessionId = -1;
                boolean commitStarted = false;

                try {

                    // 1. Verify Device Owner

                    DevicePolicyManager dpm =
                            (DevicePolicyManager)
                                    applicationContext.getSystemService(
                                            Context.DEVICE_POLICY_SERVICE
                                    );

                    if (dpm == null
                            || !dpm.isDeviceOwnerApp(PACKAGE_NAME)) {

                        throw new SecurityException(
                                "EMILock is not Device Owner"
                        );
                    }

                    // 2. Verify APK file

                    if (!apkFile.exists()
                            || !apkFile.isFile()
                            || apkFile.length() <= 0) {

                        throw new Exception("Invalid APK file");
                    }

                    // 3. Get Package Manager

                    PackageManager pm =
                            applicationContext.getPackageManager();

                    int packageFlags =
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                                    ? PackageManager.GET_SIGNING_CERTIFICATES
                                    : PackageManager.GET_SIGNATURES;

                    // 4. Read APK information

                    PackageInfo apkInfo =
                            pm.getPackageArchiveInfo(
                                    apkFile.getAbsolutePath(),
                                    packageFlags
                            );

                    if (apkInfo == null
                            || !PACKAGE_NAME.equals(apkInfo.packageName)) {

                        throw new SecurityException(
                                "APK package name mismatch"
                        );
                    }

                    // 5. Read installed application information

                    PackageInfo installedInfo =
                            pm.getPackageInfo(
                                    PACKAGE_NAME,
                                    packageFlags
                            );

                    long newVersion = getVersionCode(apkInfo);
                    long currentVersion = getVersionCode(installedInfo);

                    if (newVersion <= currentVersion) {
                        throw new SecurityException(
                                "APK version is not newer"
                        );
                    }

                    if (newVersion > Integer.MAX_VALUE) {
                        throw new SecurityException(
                                "APK version code exceeds supported range"
                        );
                    }

                    // 6. Verify signing certificate

                    Set<String> apkSignatures =
                            getSigningCertificates(apkInfo);

                    Set<String> installedSignatures =
                            getSigningCertificates(installedInfo);

                    if (apkSignatures.isEmpty()
                            || !apkSignatures.equals(installedSignatures)) {

                        throw new SecurityException(
                                "APK signing certificate mismatch"
                        );
                    }

                    // 7. Create installation session

                    PackageInstaller packageInstaller =
                            pm.getPackageInstaller();

                    PackageInstaller.SessionParams params =
                            new PackageInstaller.SessionParams(
                                    PackageInstaller.SessionParams
                                            .MODE_FULL_INSTALL
                            );

                    params.setAppPackageName(PACKAGE_NAME);
                    params.setSize(apkFile.length());

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {

                        params.setRequireUserAction(
                                PackageInstaller.SessionParams
                                        .USER_ACTION_NOT_REQUIRED
                        );
                    }

                    sessionId =
                            packageInstaller.createSession(params);

                    // 8. Copy APK into installation session

                    try (PackageInstaller.Session session =
                                 packageInstaller.openSession(sessionId)) {

                        try (FileInputStream input =
                                     new FileInputStream(apkFile);

                             OutputStream output =
                                     session.openWrite(
                                             "emilock_update.apk",
                                             0,
                                             apkFile.length()
                                     )) {

                            byte[] buffer = new byte[8192];
                            int count;

                            while ((count = input.read(buffer)) != -1) {
                                output.write(buffer, 0, count);
                            }

                            session.fsync(output);
                        }

                        // 9. Prepare installation result receiver

                        Intent intent = new Intent(
                                applicationContext,
                                InstallResultReceiver.class
                        );

                        intent.setAction(
                                applicationContext.getPackageName()
                                        + ".UPDATE_INSTALL_RESULT"
                        );

                        intent.putExtra(
                                EXTRA_VERSION_CODE,
                                (int) newVersion
                        );

                        intent.putExtra(
                                EXTRA_SESSION_ID,
                                sessionId
                        );

                        int pendingFlags =
                                PendingIntent.FLAG_UPDATE_CURRENT;

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            pendingFlags |= PendingIntent.FLAG_MUTABLE;
                        }

                        PendingIntent pendingIntent =
                                PendingIntent.getBroadcast(
                                        applicationContext,
                                        sessionId,
                                        intent,
                                        pendingFlags
                                );

                        // 10. Save pending state before commit

                        boolean pendingSaved =
                                EmiUpdateState.savePending(
                                        applicationContext,
                                        (int) newVersion
                                );

                        if (!pendingSaved) {
                            throw new Exception(
                                    "Could not save installation pending state"
                            );
                        }

                        LISTENERS.put(sessionId, listener);

                        // 11. Commit installation

                        session.commit(
                                pendingIntent.getIntentSender()
                        );

                        commitStarted = true;
                    }

                    Log.i(
                            TAG,
                            "Installation session committed: " + sessionId
                    );

                    // PackageInstaller session now contains APK data.

                    if (apkFile.exists() && !apkFile.delete()) {
                        Log.w(
                                TAG,
                                "Temporary APK file could not be deleted"
                        );
                    }

                } catch (Exception e) {

                    Log.e(
                            TAG,
                            "Installation preparation failed",
                            e
                    );

                    if (sessionId >= 0 && !commitStarted) {

                        LISTENERS.remove(sessionId);

                        try {
                            applicationContext
                                    .getPackageManager()
                                    .getPackageInstaller()
                                    .abandonSession(sessionId);

                        } catch (Exception abandonError) {

                            Log.w(
                                    TAG,
                                    "Could not abandon installation session",
                                    abandonError
                            );
                        }
                    }

                    String errorMessage = e.getMessage();

                    if (errorMessage == null
                            || errorMessage.trim().isEmpty()) {

                        errorMessage = "Installation preparation failed";
                    }

                    EmiUpdateState.saveFailure(
                            applicationContext,
                            errorMessage
                    );

                    notifyFailure(listener, errorMessage);

                    if (apkFile.exists() && !apkFile.delete()) {
                        Log.w(
                                TAG,
                                "Failed APK file could not be deleted"
                        );
                    }
                }
            });

        } catch (Exception e) {

            Log.e(TAG, "Could not start installation executor", e);

            EmiUpdateState.saveFailure(
                    applicationContext,
                    "Could not start installation: " + e.getMessage()
            );

            notifyFailure(listener, "Could not start installation");

            if (apkFile.exists() && !apkFile.delete()) {
                Log.w(TAG, "Temporary APK cleanup failed");
            }
        }
    }

    private static long getVersionCode(PackageInfo info) {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return info.getLongVersionCode();
        }

        return info.versionCode;
    }

    private static Set<String> getSigningCertificates(
            PackageInfo info
    ) throws Exception {

        Signature[] signatures;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {

            if (info.signingInfo == null) {
                throw new SecurityException(
                        "Signing information missing"
                );
            }

            signatures =
                    info.signingInfo.getApkContentsSigners();

        } else {

            //noinspection deprecation
            signatures = info.signatures;
        }

        if (signatures == null || signatures.length == 0) {
            throw new SecurityException(
                    "APK has no signing certificate"
            );
        }

        Set<String> result = new TreeSet<>();

        for (Signature signature : signatures) {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(signature.toByteArray());

            StringBuilder hex = new StringBuilder();

            for (byte b : hash) {
                hex.append(
                        String.format("%02x", b & 0xff)
                );
            }

            result.add(hex.toString());
        }

        return result;
    }

    private static Intent getConfirmationIntent(Intent resultIntent) {

        if (Build.VERSION.SDK_INT >= 33) {

            return resultIntent.getParcelableExtra(
                    Intent.EXTRA_INTENT,
                    Intent.class
            );
        }

        //noinspection deprecation
        return resultIntent.getParcelableExtra(Intent.EXTRA_INTENT);
    }

    private static void launchUserConfirmation(
            Context context,
            Intent resultIntent
    ) throws Exception {

        Intent confirmationIntent =
                getConfirmationIntent(resultIntent);

        if (confirmationIntent == null) {
            throw new Exception(
                    "Android confirmation screen was not provided"
            );
        }

        confirmationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        context.startActivity(confirmationIntent);

        Log.i(
                TAG,
                "Android installation confirmation requested"
        );
    }

    private static void notifyFailure(
            InstallListener listener,
            String message
    ) {

        if (listener != null) {

            try {
                listener.onFailure(
                        message == null
                                ? "Installation failed"
                                : message
                );

            } catch (Exception e) {
                Log.e(TAG, "Failure callback error", e);
            }
        }
    }

    private static void scheduleReconciliationSafely(Context context) {
        try {
            EmiUpdateScheduler.scheduleReconciliation(context);
            Log.i(TAG, "Update reconciliation scheduled");
        } catch (Exception e) {
            Log.e(TAG, "Could not schedule reconciliation", e);
        }
    }

    private static void notifySuccess(int sessionId) {

        InstallListener listener = LISTENERS.remove(sessionId);

        if (listener != null) {

            try {
                listener.onSuccess();

            } catch (Exception e) {
                Log.e(TAG, "Success callback error", e);
            }
        }
    }

    private static void notifySessionFailure(
            int sessionId,
            String message
    ) {

        InstallListener listener = LISTENERS.remove(sessionId);

        notifyFailure(listener, message);
    }

    public static class InstallResultReceiver
            extends BroadcastReceiver {

        @Override
        public void onReceive(Context context, Intent intent) {

            if (context == null || intent == null) {
                Log.e(TAG, "Invalid installation result broadcast");
                return;
            }

            int status = intent.getIntExtra(
                    PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE
            );

            String message = intent.getStringExtra(
                    PackageInstaller.EXTRA_STATUS_MESSAGE
            );

            int sessionId = intent.getIntExtra(
                    EXTRA_SESSION_ID,
                    -1
            );

            // 12. Installation successful

            if (status == PackageInstaller.STATUS_SUCCESS) {

                int versionCode = intent.getIntExtra(
                        EXTRA_VERSION_CODE,
                        0
                );

                if (versionCode <= 0) {

                    Log.e(
                            TAG,
                            "Successful installation has invalid version"
                    );

                    EmiUpdateState.saveFailure(
                            context,
                            "Invalid version in installation result"
                    );

                    notifySessionFailure(
                            sessionId,
                            "Invalid version in installation result"
                    );

                    return;
                }

                boolean saved = EmiUpdateState.saveSuccess(
                        context,
                        versionCode
                );

                if (!saved) {

                    Log.e(
                            TAG,
                            "Could not save successful update state"
                    );

                    notifySessionFailure(
                            sessionId,
                            "Could not save successful update state"
                    );

                    return;
                }

                Log.i(TAG, "APK installation successful");

                scheduleReconciliationSafely(context);

                notifySuccess(sessionId);

                return;
            }

            // 13. Android requires user confirmation

            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {

                try {

                    launchUserConfirmation(context, intent);

                    // Do not mark as failed.
                    // Android will send the final installation result
                    // after the user accepts or rejects confirmation.

                    Log.i(
                            TAG,
                            "Installation is waiting for user confirmation"
                    );

                    return;

                } catch (Exception e) {

                    Log.e(
                            TAG,
                            "Could not open installation confirmation",
                            e
                    );

                    message =
                            "Android requires confirmation, but the "
                                    + "confirmation screen could not be opened.";
                }
            }

            if (message == null || message.trim().isEmpty()) {
                message = "Installation failed with status: " + status;
            }

            Log.e(TAG, "Installation failed: " + message);

            EmiUpdateState.saveFailure(context, message);

            scheduleReconciliationSafely(context);

            notifySessionFailure(sessionId, message);
        }
    }
}