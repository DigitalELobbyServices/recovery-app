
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

    private static final Object STATE_LOCK = new Object();
    private static final Object WAITERS_LOCK = new Object();

    private static long lastApplied = 0;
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
                long seq = nextSeq();

                EmiServer.Response response = EmiServer.fetchBlocking();
                refreshLoanScheduleFromServer(app);

                final long requestSeq = seq;
                final EmiServer.Response finalResponse = response;

                MAIN.post(() -> {
                    applyResult(app, finalResponse, requestSeq);

                    notifyWaiters(
                            finalResponse.result,
                            finalResponse.message
                    );
                });

            } catch (Exception e) {

                Log.e(TAG, "Foreground check failed", e);
                CrashReporter.recordException(e);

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
            long seq = nextSeq();
            final Context app = context.getApplicationContext();

            EmiServer.Response response = EmiServer.fetchBlocking();
            refreshLoanScheduleFromServer(app);

            final long requestSeq = seq;
            final EmiServer.Response finalResponse = response;

            MAIN.post(() -> applyResult(
                    app,
                    finalResponse,
                    requestSeq
            ));

            return response;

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

    private static void applyResult(
            Context context,
            EmiServer.Response response,
            long seq) {

        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> applyResult(context, response, seq));
            return;
        }

        if (response == null || response.result == null) {
            Log.e(TAG, "Invalid server response; state unchanged");
            return;
        }

        synchronized (STATE_LOCK) {
            if (seq <= lastApplied) {
                Log.w(TAG, "Stale response ignored: " + seq);
                return;
            }

            lastApplied = seq;
        }

        EmiPolicy.setLastCheckTime(context, System.currentTimeMillis());

        // Only the loan schedule identifies which individual installments were paid.
        if (response.result == EmiServer.Result.PAID
                && response.policyStatus == EmiServer.PolicyStatus.COMPLETE
                && !EmiPolicy.hasServerSchedule(context)) {
            EmiPolicy.updateEmiStatusOnPayment(context, response.result.name(), response.policyStatus.name());
        }

        notifyUIUpdate();

        Log.w(TAG, "Server EMI status: " + response.result);
        Log.w(TAG, "Server policy status: " + response.policyStatus);

        // ERROR: Existing state must remain unchanged.
        if (response.result == EmiServer.Result.ERROR) {
            Log.w(TAG, "EMI ERROR: existing state unchanged");
            return;
        }
        // Valid PAID or PENDING response resets the offline timer.
        OfflineProtection.recordSuccessfulServerResponse(context);

        EmiServer.PolicyStatus policyStatus =
                response.policyStatus == null
                        ? EmiServer.PolicyStatus.UNKNOWN
                        : response.policyStatus;

        if (policyStatus == EmiServer.PolicyStatus.PENDING && EmiPolicy.isReleased(context)) {
            EmiGracePeriod.Assessment assessment = EmiPolicy.assessInstallments(context);
            if (EmiPolicy.recoverLegacyReleaseForOverdueLoan(context, assessment)) {
                Log.i(TAG, "Cleared an unscoped release flag for the active overdue loan");
                updateInstallmentScreen(context, assessment);
            }
        }

        // PENDING EMI must never accept COMPLETE policy status.
        if (response.result == EmiServer.Result.PENDING) {

            if (policyStatus != EmiServer.PolicyStatus.UNKNOWN) {
                boolean applied = EmiPolicy.applyPolicyStatus(
                        context,
                        response.result,
                        policyStatus
                );

                Log.w(TAG, "Pending policy applied: " + applied);
            }

            // The session status alone does not establish an installment's grace deadline.
            return;
        }

        // PAID EMI.
        if (response.result == EmiServer.Result.PAID) {

            if (policyStatus == EmiServer.PolicyStatus.COMPLETE) {
                if (EmiPolicy.hasServerSchedule(context)
                        && EmiPolicy.assessInstallments(context).phase != EmiGracePeriod.Phase.CURRENT) {
                    Log.i(TAG, "Waiting for the loan schedule before final release");
                    return;
                }
                boolean policyApplied = EmiPolicy.applyPolicyStatus(
                        context,
                        EmiServer.Result.PAID,
                        EmiServer.PolicyStatus.COMPLETE
                );

                if (!policyApplied) {
                    Log.e(TAG, "Final release rejected: policy update failed");
                    return;
                }

                onPaidComplete(context);
                return;
            }

            if (policyStatus == EmiServer.PolicyStatus.PENDING) {

                boolean policyApplied = EmiPolicy.applyPolicyStatus(
                        context,
                        EmiServer.Result.PAID,
                        EmiServer.PolicyStatus.PENDING
                );

                if (!policyApplied) {
                    Log.e(TAG, "Paid unlock stopped: uninstall protection failed");
                    return;
                }

            } else {
                Log.w(TAG, "Paid but policy status UNKNOWN; management retained");
            }

            // A known per-installment schedule decides when the screen can close.
            if (!EmiPolicy.hasServerSchedule(context)) {
                onPaidWithoutRelease(context);
            }
        }
    }

    private static void onPaidWithoutRelease(Context context) {

        if (SystemClock.elapsedRealtime() < debugPausedUntil) {
            Log.w(TAG, "Paid: unlock skipped because debug pause is active");
            return;
        }

        Log.w(TAG, "Paid: unlocking phone without releasing management");

        EmiPolicy.setPending(context, false);
        EmiPolicy.setReleased(context, false);
        EmiPolicy.enforceUninstallProtection(context);

        if (LockActivity.requestUnlockIfShowing(false)) {
            return;
        }
    }

    private static void onPaidComplete(Context context) {

        if (SystemClock.elapsedRealtime() < debugPausedUntil) {
            Log.w(TAG, "Paid+COMPLETE: release skipped because debug pause is active");
            return;
        }

        Log.w(TAG, "Paid + COMPLETE: final policy release requested");

        if (LockActivity.requestUnlockIfShowing(true)) {
            return;
        }

        boolean released = EmiPolicy.releaseLock(context);

        if (!released) {
            Log.e(TAG, "Final policy release failed");
        }
    }

    static void refreshLoanScheduleFromServer(Context context) {
        Context app = context.getApplicationContext();
        if (!EmiPolicy.isRegistered(app)) return;
        String generation = EmiPolicy.profileGeneration(app);
        String uuid = EmiPolicy.getProfileUuid(app);
        if (uuid.trim().isEmpty()) return;
        long scheduleRequest = nextSeq();

        new Thread(() -> {
            EmiServer.LoanLookup loan = EmiServer.fetchLoanDetails(app, uuid);
            if (EmiPolicy.updateEmiScheduleFromRawJson(app, generation, scheduleRequest, loan.details)) {
                onLoanScheduleRefreshed(app);
                MAIN.post(EmiSync::notifyUIUpdate);
            }
            if (loan.presence == EmiServer.CustomerPresence.PRESENT) {
                CallLogHistory.reportIfChanged(app, generation, loan.customerUuid);
            }
        }, "EMILock-LoanScheduleRefresh").start();
    }

    static void onLoanScheduleRefreshed(Context context) {
        OfflineProtection.recordSuccessfulServerResponse(context);
        if ((context.getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            EmiGracePeriod.Assessment assessment = EmiPolicy.assessInstallments(context);
            Log.i(TAG, "Loan schedule decision: " + assessment.phase
                    + ", released=" + EmiPolicy.isReleased(context)
                    + ", pending=" + EmiPolicy.isPending(context));
        }
        evaluateIndividualEmis(context);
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
                    LockActivity.requestUnlockIfShowing(false);
                } else if (EmiPolicy.isPending(app)) {
                    EmiPolicy.setPending(app, false);
                }
                break;
            case UNKNOWN:
                break;
        }
    }

    private static void launchInstallmentScreen(Context app) {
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

    static void handleResult(
            Context context,
            EmiServer.Result result,
            long seq) {

        MAIN.post(() -> applyResult(
                context.getApplicationContext(),
                new EmiServer.Response(
                        result,
                        EmiServer.PolicyStatus.UNKNOWN,
                        ""
                ),
                seq
        ));
    }

    static void pauseAutoLock(long millis) {
        debugPausedUntil = SystemClock.elapsedRealtime() + millis;
    }
}
