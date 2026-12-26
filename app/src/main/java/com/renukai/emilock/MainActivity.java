package com.renukai.emilock;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

public class MainActivity extends AppCompatActivity {

    private static volatile java.lang.ref.WeakReference<MainActivity> currentActivity;

    private TextView tvDeviceOwnerStatus;
    private TextView tvUninstallStatus;
    private TextView tvServiceStatus;
    private TextView tvLastCheckTime;
    private TextView tvStatus;
    private Button btnCheck;
    private Button btnTestPending;
    private Button btnTestPaid;
    private Button btnScanBy;

    private ActivityResultLauncher<Intent> vendorScanLauncher;

    static MainActivity getInstance() {
        java.lang.ref.WeakReference<MainActivity> ref = currentActivity;
        MainActivity a = ref == null ? null : ref.get();
        return (a != null && !a.isFinishing() && !a.isDestroyed()) ? a : null;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        currentActivity = new java.lang.ref.WeakReference<>(this);
        setContentView(R.layout.activity_main);

        vendorScanLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK
                            && result.getData() != null) {

                        String vendorKey = result.getData()
                                .getStringExtra("vendor_key");

                        if (vendorKey != null && !vendorKey.trim().isEmpty()) {
                            Intent next = new Intent(MainActivity.this, DeviceStatusActivity.class);
                            next.putExtra("vendor_key", vendorKey.trim());
                            startActivity(next);
                        }
                    }
                }
        );

        if (savedInstanceState == null) {
            String scannedVendorKey = getIntent().getStringExtra("vendor_key");
            if (scannedVendorKey != null && !scannedVendorKey.trim().isEmpty()) {
                Toast.makeText(
                        this,
                        "Scanned Vendor Key: " + scannedVendorKey,
                        Toast.LENGTH_SHORT
                ).show();
            }
        }

        tvDeviceOwnerStatus = findViewById(R.id.tvDeviceOwnerStatus);
        tvUninstallStatus = findViewById(R.id.tvUninstallStatus);
        tvServiceStatus = findViewById(R.id.tvServiceStatus);
        tvLastCheckTime = findViewById(R.id.tvLastCheckTime);
        tvStatus = findViewById(R.id.tvStatus);
        btnCheck = findViewById(R.id.btnCheck);
        btnTestPending = findViewById(R.id.btnTestPending);
        btnTestPaid = findViewById(R.id.btnTestPaid);
        btnScanBy = findViewById(R.id.btnScanBy);

        // Local test buttons exist only in debug builds.
        if ((getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) {
            btnTestPending.setVisibility(android.view.View.GONE);
            btnTestPaid.setVisibility(android.view.View.GONE);
        }

        tvStatus.setText(R.string.status_not_checked);
        tvStatus.setTextColor(Color.BLACK);

        btnCheck.setOnClickListener(v -> checkEMIStatus());

        btnTestPending.setOnClickListener(
                v -> showLocalStatus("pending"));

        btnTestPaid.setOnClickListener(
                v -> showLocalStatus("paid"));

        btnScanBy.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this,
                    VendorScanActivity.class);
            vendorScanLauncher.launch(intent);
        });

        EmiPolicy.enforceUninstallProtection(this);
        EmiPolicy.grantRequiredPermissions(this);
        requestLocationPermissionIfNeeded();
        EmiScheduler.schedule(this);

        // Automatic app update schedule
        EmiUpdateScheduler.schedule(this);
        EmiUpdateScheduler.scheduleStartupCheck(this);

        EmiForegroundService.start(this);

        updateDashboardUI();
        new Handler(Looper.getMainLooper()).postDelayed(this::updateDashboardUI, 500);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (redirectIfPending()) {
            return;
        }
        EmiPolicy.enforceUninstallProtection(this);
        EmiForegroundService.start(this);
        EmiPoller.start(this, this);
        updateDashboardUI();
        new Handler(Looper.getMainLooper()).postDelayed(this::updateDashboardUI, 500);
    }

    private void requestLocationPermissionIfNeeded() {
        if (!EmiPolicy.isDeviceOwner(this) && !DeviceLocationHistory.hasPermission(this)) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                requestPermissions(new String[]{
                        android.Manifest.permission.ACCESS_FINE_LOCATION,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION
                }, 101);
            }
        }
    }

    void updateDashboardUI() {
        boolean isOwner = EmiPolicy.isDeviceOwner(this);
        tvDeviceOwnerStatus.setText("Device Owner: " + (isOwner ? "Active (Configured)" : "Not Configured"));
        tvDeviceOwnerStatus.setTextColor(isOwner ? Color.rgb(0, 128, 0) : Color.RED);

        boolean isBlocked = EmiPolicy.isUninstallBlocked(this);
        if (tvUninstallStatus != null) {
            tvUninstallStatus.setText("Uninstall Protection: " + (isBlocked ? "Active (Uninstall Blocked)" : "Inactive (Uninstall Allowed)"));
            tvUninstallStatus.setTextColor(isBlocked ? Color.rgb(0, 128, 0) : Color.RED);
        }

        boolean serviceRunning = EmiForegroundService.isRunning(this);
        tvServiceStatus.setText("Background Service: " + (serviceRunning ? "Running" : "Stopped"));
        tvServiceStatus.setTextColor(serviceRunning ? Color.rgb(0, 128, 0) : Color.GRAY);

        String lastCheck = EmiPolicy.getFormattedLastCheckTime(this);
        tvLastCheckTime.setText("Last API Check: " + lastCheck);
    }

    private boolean redirectIfPending() {
        if (EmiPolicy.isRegistered(this)) {
            EmiSync.evaluateIndividualEmis(this);
            return false;
        }
        if (EmiPolicy.isPending(this) && !EmiPolicy.isReleased(this)) {
            if (LockActivity.isShowing()) {
                finish();
                return true;
            }
            Intent intent = new Intent(this, LockActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
            return true;
        }
        return false;
    }

    @Override
    protected void onPause() {
        EmiPoller.stop(this);
        super.onPause();
    }

    private void checkEMIStatus() {
        btnCheck.setEnabled(false);
        tvStatus.setText(R.string.status_checking);
        tvStatus.setTextColor(Color.BLACK);
        EmiSync.checkNow(this, (result, message) -> {
            try {
                if (result == EmiServer.Result.PENDING) {
                    tvStatus.setText(
                            getString(R.string.status_pending)
                                    + "\n\n"
                                    + getString(R.string.status_pending_message)
                    );
                    tvStatus.setTextColor(Color.RED);
                } else if (result == EmiServer.Result.PAID) {
                    tvStatus.setText(
                            getString(R.string.status_paid)
                                    + "\n\n"
                                    + getString(R.string.status_paid_message)
                    );
                    tvStatus.setTextColor(Color.rgb(0, 128, 0));
                } else {
                    tvStatus.setText(
                            getString(R.string.status_error, message)
                    );
                    tvStatus.setTextColor(Color.RED);
                }
                updateDashboardUI();
            } finally {
                btnCheck.setEnabled(true);
            }
        });
    }

    private void showLocalStatus(String status) {
        if (status.equalsIgnoreCase("pending")) {

            EmiPolicy.enterPending(this);

            tvStatus.setText(
                    getString(R.string.status_pending)
                            + "\n\n"
                            + getString(
                            R.string.status_pending_message
                    )
            );

            tvStatus.setTextColor(Color.RED);

            Intent intent = new Intent(
                    MainActivity.this,
                    LockActivity.class
            );

            startActivity(intent);

        } else if (status.equalsIgnoreCase("paid")) {

            // Paid + Pending: Unlock screen without releasing Device Owner management
            EmiPolicy.setPending(this, false);
            EmiPolicy.setReleased(this, false);
            EmiPolicy.enforceUninstallProtection(this);

            if (LockActivity.isShowing()) {
                LockActivity.requestUnlockIfShowing(false);
            }

            tvStatus.setText(
                    getString(R.string.status_paid)
                            + "\n\n"
                            + getString(
                            R.string.status_paid_message
                    )
            );

            tvStatus.setTextColor(Color.rgb(0, 128, 0));
            updateDashboardUI();
        }
    }
}
