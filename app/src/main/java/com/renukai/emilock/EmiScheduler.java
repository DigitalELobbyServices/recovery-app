package com.renukai.emilock;

import android.content.Context;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

/** Schedules the background checks. Safe to call many times. */
final class EmiScheduler {

    private static final String PERIODIC = "emi_status_periodic";
    private static final String ONCE = "emi_status_once";

    /** Android does not allow a shorter repeat time than 15 minutes. */
    private static final long PERIOD_MINUTES = 15;

    private EmiScheduler() {
    }

    static void schedule(Context context) {
        Context app = context.getApplicationContext();
        WorkManager workManager = WorkManager.getInstance(app);

        Constraints needsNetwork = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        // Repeats about every 15 minutes, whenever a network is available.
        PeriodicWorkRequest periodic = new PeriodicWorkRequest.Builder(
                EmiCheckWorker.class, PERIOD_MINUTES, TimeUnit.MINUTES)
                .setConstraints(needsNetwork)
                .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build();
        workManager.enqueueUniquePeriodicWork(
                PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic);

        // One extra check as soon as a network is available
        // (for example after the network comes back or after a restart).
        OneTimeWorkRequest once = new OneTimeWorkRequest.Builder(
                EmiCheckWorker.class)
                .setConstraints(needsNetwork)
                .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build();
        workManager.enqueueUniqueWork(
                ONCE, ExistingWorkPolicy.KEEP, once);
    }

    static void cancel(Context context) {
        Context app = context.getApplicationContext();
        try {
            WorkManager workManager = WorkManager.getInstance(app);
            workManager.cancelUniqueWork(PERIODIC);
            workManager.cancelUniqueWork(ONCE);
            android.util.Log.i("EMILock", "Background scheduler cancelled");
        } catch (Exception e) {
            android.util.Log.e("EMILock", "Could not cancel background scheduler", e);
        }
    }
}