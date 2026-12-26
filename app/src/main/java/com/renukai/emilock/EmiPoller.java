package com.renukai.emilock;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/** Checks the server immediately and at the configured interval while visible. */
final class EmiPoller {

    private static final Handler HANDLER =
            new Handler(Looper.getMainLooper());
    private static Runnable task;
    private static Object owner;

    private EmiPoller() {
    }

    /** Call from onResume (main thread). */
    static void start(Object newOwner, Context context) {
        start(newOwner, context, null);
    }

    static void start(Object newOwner, Context context, Runnable onPoll) {
        stopInternal();
        owner = newOwner;
        final Context app = context.getApplicationContext();

        task = new Runnable() {
            @Override
            public void run() {
                EmiSync.checkNow(app, null);
                if (onPoll != null) onPoll.run();
                HANDLER.postDelayed(this, EmiSync.POLL_INTERVAL_MS);
            }
        };
        HANDLER.post(task);
    }

    /** Call from onPause. Only stops the poller if this owner started it. */
    static void stop(Object oldOwner) {
        if (owner == oldOwner) {
            stopInternal();
        }
    }

    private static void stopInternal() {
        if (task != null) {
            HANDLER.removeCallbacks(task);
        }
        task = null;
        owner = null;
    }
}