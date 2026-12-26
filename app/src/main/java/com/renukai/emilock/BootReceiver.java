
package com.renukai.emilock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }

        // Schedule EMI status monitoring
        EmiScheduler.schedule(context);

        // Schedule automatic APK updates after boot
        EmiUpdateScheduler.schedule(context);
        EmiUpdateScheduler.scheduleStartupCheck(context);

        // Start EMI foreground monitoring service
        EmiForegroundService.start(context);

        if (EmiPolicy.isRegistered(context)) {
            EmiSync.evaluateIndividualEmis(context);
            return;
        }

        boolean pending = EmiPolicy.isPending(context)
                && !EmiPolicy.isReleased(context);

        Log.w("EMILock", "boot: pending=" + pending);

        if (pending) {
            Intent lockIntent = new Intent(context, LockActivity.class);
            lockIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP
            );

            context.startActivity(lockIntent);
            Log.w("EMILock", "boot: LockActivity start requested");
        }
    }
}
