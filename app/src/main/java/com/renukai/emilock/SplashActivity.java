package com.renukai.emilock;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.util.concurrent.atomic.AtomicBoolean;

public class SplashActivity extends AppCompatActivity {

    private static final long MAX_SPLASH_BUFFER_TIMEOUT_MS = 8000L;

    private final AtomicBoolean isChecking = new AtomicBoolean(false);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable timeoutRunnable;
    private TextView tvSplashStatus;
    private AlertDialog noInternetDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);

        tvSplashStatus = findViewById(R.id.tvSplashStatus);
        EmiPushNotificationService.createChannel(this);

        EmiPolicy.enforceUninstallProtection(this);
        EmiPolicy.grantRequiredPermissions(this);
        EmiForegroundService.start(this);
        EmiUpdateScheduler.schedule(this);
        EmiUpdateScheduler.scheduleStartupCheck(this);

        performInitialSync();
    }

    private void performInitialSync() {
        if (tvSplashStatus != null) {
            tvSplashStatus.setText(R.string.connecting);
        }

        if (timeoutRunnable != null) {
            handler.removeCallbacks(timeoutRunnable);
        }

        isChecking.set(true);

        timeoutRunnable = () -> handleSyncResult(EmiServer.Result.ERROR, "Timeout");
        handler.postDelayed(timeoutRunnable, MAX_SPLASH_BUFFER_TIMEOUT_MS);

        EmiSync.checkNow(this, (result, message) -> {
            if (isChecking.get()) {
                handleSyncResult(result, message);
            }
        });
    }

    private void handleSyncResult(EmiServer.Result result, String message) {
        if (!isChecking.compareAndSet(true, false)) {
            return;
        }

        if (timeoutRunnable != null) {
            handler.removeCallbacks(timeoutRunnable);
        }

        if (isFinishing() || isDestroyed()) {
            return;
        }

        boolean hasInternet = NetworkUtils.isInternetAvailable(this);

        if (hasInternet) {
            if (tvSplashStatus != null) {
                tvSplashStatus.setText("Sync Completed");
            }
            navigateNext();
        } else {
            showNoInternetPopup();
        }
    }

    private void showNoInternetPopup() {
        if (isFinishing() || isDestroyed()) return;

        if (noInternetDialog != null && noInternetDialog.isShowing()) {
            return;
        }

        noInternetDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.no_internet_title)
                .setMessage(R.string.no_internet_message)
                .setCancelable(false)
                .setPositiveButton(R.string.retry, (dialog, which) -> {
                    dialog.dismiss();
                    performInitialSync();
                })
                .show();
    }

    private void navigateNext() {
        if (isFinishing() || isDestroyed()) {
            return;
        }

        if (EmiPolicy.isRegistered(this)) {
            startActivity(new Intent(this, ProfileActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            finish();
            return;
        }

        startActivity(new Intent(this, WelcomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (timeoutRunnable != null) {
            handler.removeCallbacks(timeoutRunnable);
        }
        if (noInternetDialog != null && noInternetDialog.isShowing()) {
            noInternetDialog.dismiss();
        }
    }
}