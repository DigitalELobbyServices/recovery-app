
package com.renukai.emilock;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

final class EmiSync {

    interface Listener {
        void onResult(EmiServer.Result result, String message);
    }

    static final long POLL_INTERVAL_MS = 2 * 60 * 1000L;

    private static final String TAG = "EMILock";

    private static final AtomicLong SEQ = new AtomicLong();
    private static final ReentrantLock REQUEST_LOCK = new ReentrantLock();

    private static final Object WAITERS_LOCK = new Object();
    private static boolean inFlight = false;

    private static final List<Listener> waiters = new ArrayList<>();

    private static volatile long debugPausedUntil = 0;
    private static long nextInstallmentScreenLaunch;

    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());

    private EmiSync() {
    }

    static long nextSeq() {
        return SEQ.incrementAndGet();
    }

    static void checkNow(Context context, Listener listener) {

        final Context app = context.getApplicationContext();

        synchronized (WAITERS_LOCK) {

            if (listener != null) {
                waiters.add(listener);
            }

            if (inFlight) {
                return;
            }

            inFlight = true;
        }

        new Thread(() -> {

            REQUEST_LOCK.lock();

            try {
                EmiServer.Response response = checkServer(app);
                MAIN.post(() -> notifyWaiters(response.result, response.message));

            } catch (Exception e) {

                Log.e(TAG, "Foreground check failed", e);

                MAIN.post(() -> notifyWaiters(
                        EmiServer.Result.ERROR,
                        "Unable to check payment status"
                ));

            } finally {
                REQUEST_LOCK.unlock();
            }

        }, "EMILock-StatusCheck").start();
    }

    static EmiServer.Response checkBlocking(Context context) {

        REQUEST_LOCK.lock();

        try {
            return checkServer(context.getApplicationContext());

        } catch (Exception e) {

            Log.e(TAG, "Worker check failed", e);

            return new EmiServer.Response(
                    EmiServer.Result.ERROR,
                    EmiServer.PolicyStatus.UNKNOWN,
                    "Unable to check payment status"
            );

        } finally {
            REQUEST_LOCK.unlock();
        }
    }

    private static void notifyWaiters(
            EmiServer.Result result,
            String message) {

        List<Listener> copy;

        synchronized (WAITERS_LOCK) {
            inFlight = false;
            copy = new ArrayList<>(waiters);
            waiters.clear();
        }

        for (Listener listener : copy) {
            try {
                listener.onResult(result, message);
            } catch (Exception e) {
                Log.e(TAG, "Listener callback failed", e);
            }
        }
    }

    private static void notifyUIUpdate() {
        MAIN.post(() -> {
            MainActivity mainActivity = MainActivity.getInstance();
            if (mainActivity != null) {
                mainActivity.updateDashboardUI();
            }
            LockActivity lockActivity = LockActivity.getInstance();
            if (lockActivity != null) {
                lockActivity.updateTrackingUI();
            }
            ProfileActivity profileActivity = ProfileActivity.getInstance();
            if (profileActivity != null) {
                profileActivity.refreshProfileUI();
            }
        });
    }

    private static EmiServer.Response checkServer(Context app) {
        if (!EmiPolicy.isRegistered(app)) {
            return new EmiServer.Response(EmiServer.Result.NOT_REGISTERED,
                    EmiServer.PolicyStatus.UNKNOWN, app.getString(R.string.emi_registration_required));
        }

        EmiPolicy.setLastCheckTime(app, System.currentTimeMillis());
        return checkRegisteredLoan(app);
    }

    private static EmiServer.Response checkRegisteredLoan(Context app) {
        String generation = EmiPolicy.profileGeneration(app);
        String uuid = EmiPolicy.getProfileUuid(app);
        long request = nextSeq();
        EmiServer.LoanLookup loan = EmiServer.fetchLoanDetails(app, uuid);
        boolean refreshed = EmiPolicy.updateEmiScheduleFromRawJson(app, generation, request, loan.details);
        if (refreshed) onLoanScheduleRefreshed(app, generation, request);
        if (loan.presence == EmiServer.CustomerPresence.PRESENT) {
            new Thread(() -> CallLogHistory.reportIfChanged(app, generation, loan.customerUuid),
                    "EMILock-CallLogReport").start();
        }
        if (EmiPolicy.latestLoanScheduleRequest(app, generation) < request) {
            return new EmiServer.Response(EmiServer.Result.ERROR, EmiServer.PolicyStatus.UNKNOWN,
                    app.getString(R.string.emi_schedule_unavailable));
        }

        if (EmiPolicy.isLoanFullyPaid(app)) {
            return new EmiServer.Response(EmiServer.Result.PAID, EmiServer.PolicyStatus.COMPLETE,
                    app.getString(R.string.congratulations_completed));
        }
        EmiGracePeriod.Phase phase = EmiPolicy.assessInstallments(app).phase;
        if (phase == EmiGracePeriod.Phase.UNKNOWN) {
            return new EmiServer.Response(EmiServer.Result.ERROR, EmiServer.PolicyStatus.UNKNOWN,
                    app.getString(R.string.emi_schedule_unavailable));
        }
        if (phase == EmiGracePeriod.Phase.CURRENT) {
            return new EmiServer.Response(EmiServer.Result.PAID, EmiServer.PolicyStatus.PENDING,
                    app.getString(R.string.emi_no_overdue_installments));
        }
        return new EmiServer.Response(EmiServer.Result.PENDING, EmiServer.PolicyStatus.PENDING,
                app.getString(R.string.status_pending_message));
    }

    static void onLoanScheduleRefreshed(Context app, String generation, long request) {
        if (EmiPolicy.latestLoanScheduleRequest(app, generation) != request) return;
        OfflineProtection.recordSuccessfulServerResponse(app);
        MAIN.post(() -> {
            if (EmiPolicy.latestLoanScheduleRequest(app, generation) != request) return;
            EmiGracePeriod.Assessment assessment = EmiPolicy.assessInstallments(app);
            EmiPolicy.recoverLegacyReleaseForOverdueLoan(app, assessment);
            if (!EmiPolicy.isReleased(app)) {
                applyLoanPolicy(app, generation, request, assessment);
            }
            notifyUIUpdate();
        });
    }

    private static void applyLoanPolicy(Context app, String generation, long request,
                                       EmiGracePeriod.Assessment assessment) {
        if (EmiPolicy.isLoanFullyPaid(app) && SystemClock.elapsedRealtime() >= debugPausedUntil
                && EmiPolicy.releaseFullyPaidLoan(app, generation, request)) {
            Log.i(TAG, "Final release completed after all installments were verified paid");
            LockActivity screen = LockActivity.getInstance();
            if (screen != null) screen.finishAfterPolicyRelease();
        } else if (EmiPolicy.latestLoanScheduleRequest(app, generation) == request) {
            EmiPolicy.applyPolicyStatus(app, EmiServer.Result.PENDING, EmiServer.PolicyStatus.PENDING);
            updateInstallmentScreen(app, assessment);
        }
    }

    static void evaluateIndividualEmis(Context context) {
        Context app = context.getApplicationContext();
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> evaluateIndividualEmis(app));
            return;
        }
        updateInstallmentScreen(app, EmiPolicy.assessInstallments(app));
    }

    // Called on the main thread by the monitor and when the loan schedule refreshes.
    static void updateInstallmentScreen(Context app, EmiGracePeriod.Assessment assessment) {
        if (!EmiPolicy.isRegistered(app) || EmiPolicy.isReleased(app)
                || SystemClock.elapsedRealtime() < debugPausedUntil) return;

        LockActivity screen = LockActivity.getInstance();
        switch (assessment.phase) {
            case REMINDER:
                if (EmiPolicy.isPending(app)) EmiPolicy.setPending(app, false);
                if (screen != null) {
                    screen.showGraceReminder(assessment);
                    if (screen.isPaymentScreenResumed()) {
                        screen.showInstallmentPayment(assessment, false);
                        return;
                    }
                }
                if (!EmiPolicy.wasGraceReminderShown(app, assessment.today)) {
                    launchInstallmentScreen(app);
                }
                break;
            case ENFORCE:
                if (!EmiPolicy.isPending(app)) EmiPolicy.enterPending(app);
                if (screen != null) {
                    screen.enforceAfterGrace();
                    if (screen.isPaymentScreenResumed()) {
                        screen.showInstallmentPayment(assessment, false);
                        return;
                    }
                }
                launchInstallmentScreen(app);
                break;
            case CURRENT:
                if (OfflineProtection.isLocked(app)) return;
                if (screen != null) {
                    LockActivity.requestUnlockIfShowing();
                } else if (EmiPolicy.isPending(app)) {
                    EmiPolicy.setPending(app, false);
                }
                break;
            case UNKNOWN:
                break;
        }
    }

    private static void launchInstallmentScreen(Context app) {
        if (RecoveryKeyScanActivity.isReleaseScannerInLockTask(app)) return;

        long now = SystemClock.elapsedRealtime();
        if (now < nextInstallmentScreenLaunch) return;
        nextInstallmentScreenLaunch = now + 2_000L;
        try {
            Intent intent = new Intent(app, LockActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            app.startActivity(intent);
        } catch (RuntimeException e) {
            Log.e(TAG, "Could not open EMI payment screen", e);
        }
    }

    static void pauseAutoLock(long millis) {
        debugPausedUntil = SystemClock.elapsedRealtime() + millis;
    }
}
