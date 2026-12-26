package com.renukai.emilock;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public class EmiUpdateWorker extends Worker {

    private static final String TAG = "EmiUpdateWorker";

    private static final long INSTALL_TIMEOUT_MINUTES = 2;
    private static final ReentrantLock UPDATE_LOCK = new ReentrantLock();

    public EmiUpdateWorker(
            @NonNull Context context,
            @NonNull WorkerParameters workerParams) {

        super(context, workerParams);
    }

    @NonNull
    @Override
    public Result doWork() {
        if (!UPDATE_LOCK.tryLock()) {
            Log.i(TAG, "Another update check is already running");
            return Result.success();
        }
        try {
            return checkForUpdate();
        } finally {
            UPDATE_LOCK.unlock();
        }
    }

    private Result checkForUpdate() {
        Context context = getApplicationContext();

        File apkFile = null;
        boolean installerOwnsApk = false;

        try {

            // 1. Read installed version

            long currentVersion = getInstalledVersion(context);

            Log.i(TAG, "Installed version: " + currentVersion);

            // 2. Check previous installation state

            String installStatus = EmiUpdateState.getStatus(context);

            if (EmiUpdateState.STATUS_PENDING.equals(installStatus)) {

                int targetVersion = EmiUpdateState.getVersion(context);

                if (targetVersion <= 0) {

                    Log.e(TAG, "Invalid pending update version");

                    EmiUpdateState.saveFailure(
                            context,
                            "Invalid pending update version"
                    );

                    if (!EmiUpdateState.clear(context)) {
                        return Result.retry();
                    }

                } else if (currentVersion >= targetVersion) {

                    Log.i(TAG, "Previous update verified");

                    if (!EmiUpdateState.saveSuccess(
                            context,
                            targetVersion)) {

                        return Result.retry();
                    }

                    if (!EmiUpdateState.clear(context)) {
                        return Result.retry();
                    }

                } else {

                    Log.i(
                            TAG,
                            "Installation is still pending. Waiting for Android."
                    );

                    // Never start a duplicate installation.

                    return Result.success();
                }
            }

            // 3. Check previous successful installation

            else if (EmiUpdateState.STATUS_SUCCESS.equals(installStatus)) {

                int completedVersion = EmiUpdateState.getVersion(context);

                if (completedVersion > 0
                        && currentVersion >= completedVersion) {

                    Log.i(TAG, "Previous update already verified");

                    if (!EmiUpdateState.clear(context)) {
                        return Result.retry();
                    }

                } else {

                    Log.w(
                            TAG,
                            "Saved success does not match installed version"
                    );

                    return Result.retry();
                }
            }

            // 4. Do not immediately retry a failed installation

            else if (EmiUpdateState.STATUS_FAILED.equals(installStatus)) {

                Log.w(
                        TAG,
                        "Previous installation failed: "
                                + EmiUpdateState.getMessage(context)
                );

                if (!EmiUpdateState.clear(context)) {
                    return Result.retry();
                }

                // Wait for the next periodic update check.
                return Result.success();
            }

            // 5. Fetch latest update information

            EmiUpdateServer.UpdateInfo updateInfo =
                    EmiUpdateServer.fetchLatestUpdate();

            if (updateInfo == null) {

                throw new Exception(
                        "Update server returned empty response"
                );
            }

            Log.i(TAG, "Server version: " + updateInfo.versionCode);

            // 6. Check for a newer version

            if (updateInfo.versionCode <= currentVersion) {

                Log.i(TAG, "No new update available");

                return Result.success();
            }

            // 7. Download APK and verify SHA-256

            apkFile = EmiUpdateDownloader.download(
                    context,
                    updateInfo
            );

            if (apkFile == null
                    || !apkFile.exists()
                    || apkFile.length() <= 0) {

                throw new Exception(
                        "Downloaded APK file is invalid"
                );
            }

            Log.i(TAG, "APK download and checksum verified");

            // 8. Start installation

            CountDownLatch installLatch = new CountDownLatch(1);

            EmiUpdateInstaller.install(
                    context,
                    apkFile,
                    new EmiUpdateInstaller.InstallListener() {

                        @Override
                        public void onSuccess() {

                            Log.i(TAG, "Installer reported success");

                            installLatch.countDown();
                        }

                        @Override
                        public void onFailure(String message) {

                            Log.e(
                                    TAG,
                                    "Installation failed: " + message
                            );

                            installLatch.countDown();
                        }
                    }
            );

            // Ownership transfer after installer call returns
            installerOwnsApk = true;

            // 9. Wait for Android installation result

            boolean completed = installLatch.await(
                    INSTALL_TIMEOUT_MINUTES,
                    TimeUnit.MINUTES
            );

            if (!completed) {

                Log.w(
                        TAG,
                        "Installation result not received within timeout"
                );

                String pendingStatus =
                        EmiUpdateState.getStatus(context);

                long installedVersion = getInstalledVersion(context);

                if (EmiUpdateState.STATUS_PENDING.equals(pendingStatus)
                        && installedVersion < updateInfo.versionCode) {

                    Log.i(
                            TAG,
                            "Installation remains pending. Waiting for Android."
                    );

                    return Result.success();
                }

                if (installedVersion >= updateInfo.versionCode) {

                    Log.i(TAG, "Target version is installed");

                    return Result.success();
                }

                if (EmiUpdateState.STATUS_FAILED.equals(pendingStatus)) {

                    Log.e(TAG, "Installation failed; waiting for next check");

                    return Result.success();
                }

                return Result.retry();
            }

            // 10. Verify persistent installation status

            String finalStatus = EmiUpdateState.getStatus(context);

            long installedVersion = getInstalledVersion(context);

            Log.i(
                    TAG,
                    "Version after installation: " + installedVersion
            );

            if (EmiUpdateState.STATUS_SUCCESS.equals(finalStatus)
                    && installedVersion >= updateInfo.versionCode) {

                Log.i(
                        TAG,
                        "Update successfully installed and verified"
                );

                return Result.success();
            }

            if (EmiUpdateState.STATUS_FAILED.equals(finalStatus)) {

                Log.e(
                        TAG,
                        "Installation failed: "
                                + EmiUpdateState.getMessage(context)
                );

                // Do not create an immediate retry loop.
                return Result.success();
            }

            if (EmiUpdateState.STATUS_PENDING.equals(finalStatus)) {

                Log.i(TAG, "Installation is still pending");

                return Result.success();
            }

            Log.w(TAG, "Installation is not yet confirmed");

            return Result.retry();

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            Log.e(TAG, "Update worker interrupted", e);

            return Result.retry();

        } catch (Exception e) {

            Log.e(TAG, "Update process failed", e);

            return Result.retry();

        } finally {

            // Delete only files not handed to the installer.

            if (!installerOwnsApk
                    && apkFile != null
                    && apkFile.exists()) {

                //noinspection ResultOfMethodCallIgnored
                apkFile.delete();
            }
        }
    }

    private long getInstalledVersion(Context context) throws Exception {

        PackageInfo installedInfo =
                context.getPackageManager().getPackageInfo(
                        context.getPackageName(),
                        0
                );

        if (android.os.Build.VERSION.SDK_INT >= 28) {
            return installedInfo.getLongVersionCode();
        }

        return installedInfo.versionCode;
    }
}