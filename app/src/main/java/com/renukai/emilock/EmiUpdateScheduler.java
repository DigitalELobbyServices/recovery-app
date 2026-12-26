
package com.renukai.emilock;

import android.content.Context;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

public final class EmiUpdateScheduler {

    private static final String PERIODIC_WORK_NAME =
            "emilock_automatic_update";

    private static final String STARTUP_WORK_NAME =
            "emilock_startup_update_check";

    private static final String RECONCILIATION_WORK_NAME =
            "emilock_update_reconciliation";

    private EmiUpdateScheduler() {
        // Prevent object creation
    }

    private static Constraints networkConstraints() {
        return new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();
    }

    public static void schedule(Context context) {

        Context appContext = context.getApplicationContext();

        PeriodicWorkRequest updateRequest =
                new PeriodicWorkRequest.Builder(
                        EmiUpdateWorker.class,
                        15,
                        TimeUnit.MINUTES
                )
                        .setConstraints(networkConstraints())
                        .build();

        WorkManager.getInstance(appContext)
                .enqueueUniquePeriodicWork(
                        PERIODIC_WORK_NAME,
                        ExistingPeriodicWorkPolicy.UPDATE,
                        updateRequest
                );
    }

    public static void scheduleStartupCheck(Context context) {

        Context appContext = context.getApplicationContext();

        OneTimeWorkRequest startupRequest =
                new OneTimeWorkRequest.Builder(
                        EmiUpdateWorker.class
                )
                        .setConstraints(networkConstraints())
                        .build();

        WorkManager.getInstance(appContext)
                .enqueueUniqueWork(
                        STARTUP_WORK_NAME,
                        ExistingWorkPolicy.KEEP,
                        startupRequest
                );
    }

    public static void scheduleReconciliation(Context context) {

        Context appContext = context.getApplicationContext();

        OneTimeWorkRequest reconciliationRequest =
                new OneTimeWorkRequest.Builder(
                        EmiUpdateWorker.class
                )
                        .setConstraints(networkConstraints())
                        .setInitialDelay(1, TimeUnit.MINUTES)
                        .build();

        WorkManager.getInstance(appContext)
                .enqueueUniqueWork(
                        RECONCILIATION_WORK_NAME,
                        ExistingWorkPolicy.REPLACE,
                        reconciliationRequest
                );
    }
}
