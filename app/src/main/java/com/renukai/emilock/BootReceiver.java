
package com.renukai.emilock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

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

        EmiSync.evaluateIndividualEmis(context);
    }
}
