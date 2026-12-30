package com.renukai.emilock;

import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.lang.ref.WeakReference;
import java.text.NumberFormat;
import java.util.Locale;

public class LockActivity extends AppCompatActivity {

    static final String EXTRA_LOCAL_LOCK_TEST = "local_lock_test";

    private static final String TAG = "EMILock";
    private static final long CHECK_UI_TIMEOUT_MS = 20_000L;

    private static volatile WeakReference<LockActivity> current;

    private TextView tvPaymentMessage;
    private Button btnCheckPayment;
    private Button btnGraceBack;
    private TextView tvLockSubtitle;
    private View paymentDetails;
    private TextView tvOverdueInstallments;
    private TextView tvPaymentQrStatus;
    private ImageView paymentQr;
    private int qrRequest;
    private boolean qrLoading;
    private String qrUrl;
    private String qrProfileGeneration;
    private ProgressBar progressChecking;
    private boolean graceMode;
    private boolean resumed;
    private long displayedGraceDeadline = Long.MIN_VALUE;
    private boolean unlocking = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    static LockActivity getInstance() {
        WeakReference<LockActivity> ref = current;
        LockActivity a = ref == null ? null : ref.get();
        return (a != null && !a.isFinishing() && !a.isDestroyed()) ? a : null;
    }

    static boolean isShowing() {
        WeakReference<LockActivity> ref = current;
        LockActivity a = ref == null ? null : ref.get();

        return a != null && !a.isFinishing() && !a.isDestroyed();
    }

    static boolean requestUnlockIfShowing() {

        WeakReference<LockActivity> ref = current;
        final LockActivity a = ref == null ? null : ref.get();

        if (a == null || a.isFinishing() || a.isDestroyed()) {
            return false;
        }

        new Handler(Looper.getMainLooper()).post(a::unlockNow);

        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        current = new WeakReference<>(this);

        setContentView(R.layout.activity_lock);

        tvPaymentMessage = findViewById(R.id.tvPaymentMessage);
        btnCheckPayment = findViewById(R.id.btnCheckPayment);
        btnGraceBack = findViewById(R.id.btnGraceBack);
        tvLockSubtitle = findViewById(R.id.tvLockSubtitle);
        paymentDetails = findViewById(R.id.lockPaymentDetails);
        tvOverdueInstallments = findViewById(R.id.tvOverdueInstallments);
        tvPaymentQrStatus = findViewById(R.id.tvPaymentQrStatus);
        paymentQr = findViewById(R.id.imgPaymentQr);
        progressChecking = findViewById(R.id.progressChecking);

        btnCheckPayment.setOnClickListener(v -> checkPayment());
        findViewById(R.id.btnConnectToInternet).setOnClickListener(v -> openInternetSettings());
        btnGraceBack.setOnClickListener(v -> dismissGraceReminder());

        EmiForegroundService.start(this);

        getOnBackPressedDispatcher().addCallback(this,
                new OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {
                        dismissGraceReminder();
                    }
                });

        Log.w(TAG, "LockActivity created");

        if ((getApplicationInfo().flags
                & ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && isEmulator()) {

            Button debugExit = new Button(this);
            debugExit.setText("DEBUG ONLY (testing): Release & Exit");

            debugExit.setOnClickListener(v -> {

                EmiSync.pauseAutoLock(60_000L);

                boolean released = EmiPolicy.releaseLock(this);

                if (released) {
                    stopLockTaskSafely();
                    finish();
                } else {
                    tvPaymentMessage.setText(
                            "Debug release failed. Device remains locked."
                    );
                }
            });

            addContentView(
                    debugExit,
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL
                    )
            );
        }
    }

    private void openInternetSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && launchSystemSettings(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) {
            return;
        }
        if (lockState() == ActivityManager.LOCK_TASK_MODE_NONE
                && launchSystemSettings(Settings.ACTION_WIRELESS_SETTINGS)) {
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.lock_connect_to_internet)
                .setMessage(R.string.lock_internet_settings_unavailable)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private boolean launchSystemSettings(String action) {
        Intent intent = new Intent(action);
        ResolveInfo settings = getPackageManager().resolveActivity(intent,
                PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY);
        if (settings == null || settings.activityInfo == null || !settings.activityInfo.exported) {
            return false;
        }
        intent.setClassName(settings.activityInfo.packageName, settings.activityInfo.name);
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(TAG, "Could not open the internet settings from the payment screen", e);
            return false;
        }
    }

    private void checkPayment() {
        showInstallmentPayment(EmiPolicy.assessInstallments(this), true);
        btnCheckPayment.setEnabled(false);
        if (progressChecking != null) {
            progressChecking.setVisibility(View.VISIBLE);
        }
        tvPaymentMessage.setText("Checking EMI status...");

        Runnable checkTimeout = () -> {
            if (!isFinishing() && !isDestroyed() && !unlocking
                    && !btnCheckPayment.isEnabled()) {
                if (progressChecking != null) {
                    progressChecking.setVisibility(View.GONE);
                }
                tvPaymentMessage.setText(
                        "No server response yet. Your current lock state is unchanged. "
                                + "Check the internet connection and try again."
                );
                btnCheckPayment.setEnabled(true);
            }
        };
        mainHandler.postDelayed(checkTimeout, CHECK_UI_TIMEOUT_MS);

        EmiSync.checkNow(this, (result, message) -> {

            mainHandler.removeCallbacks(checkTimeout);

            if (progressChecking != null) {
                progressChecking.setVisibility(View.GONE);
            }

            if (isFinishing() || isDestroyed()) {
                return;
            }

            tvPaymentMessage.setText(message);

            if (!unlocking && !isFinishing() && !isDestroyed()) {
                btnCheckPayment.setEnabled(true);
            }
        });
    }

    private void unlockNow() {

        if (unlocking || isFinishing() || isDestroyed()) {
            return;
        }
        if (EmiPolicy.isReleased(this)) {
            finishAfterPolicyRelease();
            return;
        }

        if (EmiPolicy.assessInstallments(this).phase == EmiGracePeriod.Phase.ENFORCE) {
            return;
        }

        if (!graceMode && OfflineProtection.isLocked(this)) {
            showUnlockFailure(
                    "Offline protection is active. Waiting for a valid server response."
            );
            return;
        }

        unlocking = true;

        EmiPolicy.setPending(this, false);
        EmiPolicy.enforceUninstallProtection(this);
        Log.w(TAG, "Phone unlocked; management protection retained");

        stopLockTaskSafely();

        finish();
    }

    void finishAfterPolicyRelease() {
        stopLockTaskSafely();
        finish();
    }

    private static boolean isEmulator() {
        String hw = Build.HARDWARE;
        return "ranchu".equals(hw) || "goldfish".equals(hw);
    }

    private void showUnlockFailure(String message) {
        tvPaymentMessage.setText(message);
        unlocking = false;
        btnCheckPayment.setEnabled(true);
    }

    private void stopLockTaskSafely() {
        try {
            stopLockTask();
        } catch (RuntimeException e) {
            Log.w(TAG, "stopLockTask failed", e);
        }
    }

    void updateTrackingUI() {
        // Tracking UI status card removed from screen layout. Background tracking services continue running uninterrupted.
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (EmiPolicy.isReleased(this)) {
            finishAfterPolicyRelease();
            return;
        }

        boolean localLockTest = isUnregisteredLockTest();
        if (!EmiPolicy.isRegistered(this) && !localLockTest) {
            finishAfterPolicyRelease();
            return;
        }

        resumed = true;
        RecoveryKeyScanActivity.bindDeviceReleaseButton(this);
        EmiGracePeriod.Assessment assessment = EmiPolicy.assessInstallments(this);
        boolean installmentLock = assessment.phase == EmiGracePeriod.Phase.ENFORCE;
        boolean allowSavedLock = !assessment.protectsAccess();
        boolean savedLock = allowSavedLock && (EmiPolicy.isPending(this) || OfflineProtection.isLocked(this));
        if (assessment.phase == EmiGracePeriod.Phase.REMINDER) {
            showGraceReminder(assessment);
        } else if (installmentLock || savedLock) {
            if (installmentLock && !EmiPolicy.isPending(this)) {
                EmiPolicy.enterPending(this);
            }
            showEnforcedMode();
            if (localLockTest) btnGraceBack.setVisibility(View.VISIBLE);
            enableLockTask();
        } else {
            if (lockState() != ActivityManager.LOCK_TASK_MODE_NONE) stopLockTaskSafely();
            finish();
            return;
        }

        showInstallmentPayment(assessment, false);
        EmiForegroundService.start(this);
        EmiPoller.start(this, this);
    }

    @Override
    protected void onPause() {
        resumed = false;
        EmiPoller.stop(this);
        super.onPause();
    }

    boolean isPaymentScreenResumed() {
        return resumed;
    }

    void showGraceReminder(EmiGracePeriod.Assessment assessment) {
        if (!graceMode) {
            graceMode = true;
            if (lockState() != ActivityManager.LOCK_TASK_MODE_NONE) stopLockTaskSafely();
            getWindow().getDecorView().setSystemUiVisibility(0);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            btnGraceBack.setVisibility(View.VISIBLE);
        }
        if (displayedGraceDeadline != assessment.enforceAt) {
            displayedGraceDeadline = assessment.enforceAt;
            tvLockSubtitle.setText(assessment.enforceAt > 0
                    ? getString(R.string.emi_grace_reminder_deadline,
                            EmiGracePeriod.formatDeadline(assessment.enforceAt))
                    : getString(R.string.emi_grace_reminder_no_deadline));
        }
        if (resumed) EmiPolicy.markGraceReminderShown(this, assessment.today);
    }

    void enforceAfterGrace() {
        if (!graceMode) return;
        showEnforcedMode();
        if (resumed) enableLockTask();
    }

    private void showEnforcedMode() {
        graceMode = false;
        displayedGraceDeadline = Long.MIN_VALUE;
        btnGraceBack.setVisibility(View.GONE);
        tvLockSubtitle.setText(R.string.emi_payment_lock_subtitle);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        );
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private boolean isUnregisteredLockTest() {
        return !EmiPolicy.isRegistered(this)
                && (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && getIntent().getBooleanExtra(EXTRA_LOCAL_LOCK_TEST, false);
    }

    private void dismissGraceReminder() {
        if (isUnregisteredLockTest()) {
            EmiPolicy.setPending(this, false);
            finishAfterPolicyRelease();
            return;
        }

        if (!graceMode) return;
        EmiGracePeriod.Assessment assessment = EmiPolicy.assessInstallments(this);
        if (assessment.phase == EmiGracePeriod.Phase.ENFORCE) {
            EmiSync.updateInstallmentScreen(getApplicationContext(), assessment);
            return;
        }
        finish();
    }


    void showInstallmentPayment(EmiGracePeriod.Assessment assessment, boolean retryQr) {
        if (assessment.triggeringInstallments.isEmpty()) {
            if (paymentDetails.getVisibility() != View.GONE) {
                paymentDetails.setVisibility(View.GONE);
                qrRequest++;
                qrLoading = false;
                qrUrl = null;
                paymentQr.setVisibility(View.GONE);
                paymentQr.setImageDrawable(null);
            }
            return;
        }

        paymentDetails.setVisibility(View.VISIBLE);
        NumberFormat rupees = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"));
        StringBuilder installments = new StringBuilder();
        for (EmiGracePeriod.Installment emi : assessment.triggeringInstallments) {
            String label = emi.number.isEmpty()
                    ? getString(R.string.overdue_installment_unnumbered)
                    : getString(R.string.overdue_installment_number, emi.number);
            if (installments.length() > 0) installments.append("\n\n");
            installments.append(emi.dueAt > 0
                    ? getString(R.string.overdue_installment_date, label,
                            EmiGracePeriod.formatDueDate(emi.dueAt))
                    : label);

            String amountLabel;
            if (emi.amountDue != null) {
                amountLabel = getString(R.string.overdue_installment_amount_due, rupees.format(emi.amountDue));
            } else if (emi.scheduledAmount != null) {
                amountLabel = getString(R.string.overdue_installment_scheduled_amount,
                        rupees.format(emi.scheduledAmount));
            } else {
                amountLabel = getString(R.string.overdue_installment_amount_unavailable);
            }
            installments.append('\n').append(amountLabel);
        }
        String text = installments.toString();
        if (!text.contentEquals(tvOverdueInstallments.getText())) tvOverdueInstallments.setText(text);

        renderPaymentQr(retryQr);
    }

    private void renderPaymentQr(boolean retry) {
        String url = EmiPolicy.getProfileVendorUpiUrl(this);
        String generation = EmiPolicy.profileGeneration(this);
        boolean samePayment = url.equals(qrUrl) && generation.equals(qrProfileGeneration);
        if (samePayment && (!retry || qrLoading)) return;

        int request = ++qrRequest;
        qrUrl = url;
        qrProfileGeneration = generation;
        paymentQr.setVisibility(View.GONE);
        paymentQr.setImageDrawable(null);
        if (url.isEmpty()) {
            qrLoading = false;
            tvPaymentQrStatus.setText(R.string.emi_payment_qr_unavailable);
            return;
        }

        qrLoading = true;
        tvPaymentQrStatus.setText(R.string.emi_payment_qr_loading);
        new Thread(() -> {
            VendorUpiQr qr = VendorUpiQr.fromUrl(url);
            mainHandler.post(() -> {
                if (request != qrRequest || isFinishing() || isDestroyed()
                        || !generation.equals(EmiPolicy.profileGeneration(this))
                        || !url.equals(EmiPolicy.getProfileVendorUpiUrl(this))) return;

                qrLoading = false;
                if (qr == null) {
                    tvPaymentQrStatus.setText(R.string.emi_payment_qr_unavailable);
                    return;
                }
                paymentQr.setImageBitmap(qr.bitmap);
                paymentQr.setVisibility(View.VISIBLE);
                tvPaymentQrStatus.setText(getString(R.string.emi_payment_qr_instruction, qr.payee));
            });
        }, "EMILock-VendorPaymentQR").start();
    }

    private int lockState() {

        ActivityManager am = (ActivityManager)
                getSystemService(Context.ACTIVITY_SERVICE);

        return am == null
                ? ActivityManager.LOCK_TASK_MODE_NONE
                : am.getLockTaskModeState();
    }

    private void enableLockTask() {

        if (!EmiPolicy.isPending(this)) {
            return;
        }

        EmiPolicy.applyPendingRestrictions(this);

        if (!EmiPolicy.isDeviceOwner(this)) {
            Log.w(TAG, "Not device owner; lockTask mode skipped");
            return;
        }

        DevicePolicyManager dpm =
                (DevicePolicyManager) getSystemService(
                        Context.DEVICE_POLICY_SERVICE
                );

        ComponentName admin = new ComponentName(
                this, EMIDeviceAdminReceiver.class
        );

        if (dpm == null || !dpm.isDeviceOwnerApp(getPackageName())) {
            Log.e(TAG, "enableLockTask: Device Owner unavailable");
            return;
        }

        try {
            dpm.setLockTaskPackages(
                    admin, new String[]{getPackageName()}
            );

            Log.w(TAG, "LockTask permitted="
                    + dpm.isLockTaskPermitted(getPackageName()));

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                dpm.setLockTaskFeatures(
                        admin,
                        DevicePolicyManager.LOCK_TASK_FEATURE_NONE
                );
            }

            int state = lockState();

            if (state == ActivityManager.LOCK_TASK_MODE_NONE) {
                startLockTask();

                new Handler(Looper.getMainLooper()).postDelayed(
                        () -> Log.w(
                                TAG,
                                "LockTask verification state=" + lockState()
                        ),
                        1000
                );
            }

        } catch (RuntimeException e) {
            Log.e(TAG, "Lock task failed", e);
        }
    }
}
