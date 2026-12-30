package com.renukai.emilock;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;

import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class RecoveryKeyScanActivity extends AppCompatActivity {
    static final String EXTRA_USED_VENDOR_KEY = "used_vendor_key";
    private static final String EXTRA_DEVICE_RELEASE = "device_release";
    private static final String EXTRA_FROM_PAYMENT_SCREEN = "from_payment_screen";
    private static WeakReference<RecoveryKeyScanActivity> scannerInPaymentTask;

    private boolean deviceRelease;
    private PreviewView cameraPreview;
    private TextView scanCaption;
    private ExecutorService cameraExecutor;
    private final AtomicBoolean handlingCode = new AtomicBoolean(false);
    private String rejectedCameraKey;
    private ActivityResultLauncher<String> cameraPermissionLauncher;
    private ActivityResultLauncher<String> imagePickerLauncher;

    static void bindDeviceReleaseButton(Activity activity) {
        View button = activity.findViewById(R.id.btnScanDeviceRelease);
        boolean deviceOwner = EmiPolicy.isDeviceOwner(activity);
        button.setVisibility(deviceOwner ? View.VISIBLE : View.GONE);
        button.setOnClickListener(deviceOwner ? view -> {
            if (!EmiPolicy.isDeviceOwner(activity)) {
                view.setVisibility(View.GONE);
                return;
            }
            Intent intent = new Intent(activity, RecoveryKeyScanActivity.class)
                    .putExtra(EXTRA_DEVICE_RELEASE, true)
                    .putExtra(EXTRA_FROM_PAYMENT_SCREEN, activity instanceof LockActivity);
            activity.startActivity(intent);
        } : null);
    }

    static boolean isReleaseScannerInLockTask(Context context) {
        RecoveryKeyScanActivity scanner = scannerInPaymentTask == null
                ? null : scannerInPaymentTask.get();
        if (scanner == null || scanner.isFinishing()) return false;

        ActivityManager manager = context.getSystemService(ActivityManager.class);
        LockActivity paymentScreen = LockActivity.getInstance();
        return manager != null && manager.getLockTaskModeState() == ActivityManager.LOCK_TASK_MODE_LOCKED
                && paymentScreen != null && paymentScreen.getTaskId() == scanner.getTaskId();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        deviceRelease = getIntent().getBooleanExtra(EXTRA_DEVICE_RELEASE, false);
        if (deviceRelease && !EmiPolicy.isDeviceOwner(this)) {
            finish();
            return;
        }

        RecoveryGuardHeader.setContentView(this, R.layout.activity_recovery_key_scan);
        cameraPreview = findViewById(R.id.cameraPreview);
        scanCaption = findViewById(R.id.scanCaption);
        cameraExecutor = Executors.newSingleThreadExecutor();

        if (!deviceRelease && savedInstanceState == null
                && getIntent().getBooleanExtra(EXTRA_USED_VENDOR_KEY, false)) {
            Toast.makeText(this, R.string.vendor_key_invalid, Toast.LENGTH_SHORT).show();
        }

        cameraPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) {
                        cameraPreview.setVisibility(View.VISIBLE);
                        startCamera();
                    } else {
                        int message = deviceRelease ? R.string.device_release_camera_permission
                                : R.string.camera_permission_required;
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                    }
                });

        imagePickerLauncher = registerForActivityResult(
                new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri != null) {
                        processQrFromImageUri(uri);
                    }
                });

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        findViewById(R.id.btnStartScan).setOnClickListener(v -> openCamera());
        View uploadQr = findViewById(R.id.btnUploadQr);
        if (deviceRelease) {
            TextView title = findViewById(R.id.scanTitle);
            title.setText(R.string.scan_device_release_qr);
            scanCaption.setText(R.string.align_device_release_qr);
            uploadQr.setVisibility(View.GONE);
            if (savedInstanceState == null || hasCameraPermission()) {
                cameraPreview.post(this::openCamera);
            }
        } else {
            uploadQr.setOnClickListener(v -> imagePickerLauncher.launch("image/*"));
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (deviceRelease && !EmiPolicy.isDeviceOwner(this)) {
            finish();
        } else if (deviceRelease && getIntent().getBooleanExtra(EXTRA_FROM_PAYMENT_SCREEN, false)) {
            scannerInPaymentTask = new WeakReference<>(this);
        }
    }

    @Override
    protected void onStop() {
        if (scannerInPaymentTask != null && scannerInPaymentTask.get() == this) {
            scannerInPaymentTask = null;
        }
        super.onStop();
    }

    private boolean hasCameraPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void openCamera() {
        if (isFinishing() || isDestroyed()) return;
        if (hasCameraPermission()) {
            cameraPreview.setVisibility(View.VISIBLE);
            startCamera();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    private void processQrFromImageUri(Uri uri) {
        if (!handlingCode.compareAndSet(false, true)) {
            return;
        }
        Toast.makeText(this, R.string.processing_qr_image, Toast.LENGTH_SHORT).show();

        try {
            InputImage image = InputImage.fromFilePath(this, uri);
            BarcodeScanning.getClient().process(image)
                    .addOnSuccessListener(barcodes -> {
                        String foundCode = null;
                        for (Barcode barcode : barcodes) {
                            if (barcode.getRawValue() != null && !barcode.getRawValue().trim().isEmpty()) {
                                foundCode = barcode.getRawValue();
                                break;
                            }
                        }
                        if (foundCode != null) {
                            checkScannedKey(foundCode.trim());
                        } else {
                            Toast.makeText(this, R.string.no_qr_found_in_image, Toast.LENGTH_LONG).show();
                            handlingCode.set(false);
                        }
                    })
                    .addOnFailureListener(error -> {
                        Toast.makeText(this, R.string.qr_image_read_failed, Toast.LENGTH_LONG).show();
                        handlingCode.set(false);
                    });
        } catch (Exception e) {
            Toast.makeText(this, R.string.qr_image_read_failed, Toast.LENGTH_LONG).show();
            handlingCode.set(false);
        }
    }

    private void checkScannedKey(String vendorKey) {
        if (isFinishing() || isDestroyed()) return;
        if (!NetworkUtils.checkInternetOrShowDialog(this)) {
            rejectedCameraKey = vendorKey;
            handlingCode.set(false);
            return;
        }

        scanCaption.setText(R.string.verifying_vendor_key);
        new Thread(() -> {
            EmiServer.VendorKeyStatus status = EmiServer.verifyVendorKeyAndPhone(vendorKey, null).vendorKeyStatus;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (status == EmiServer.VendorKeyStatus.USED) {
                    rejectedCameraKey = vendorKey;
                    scanCaption.setText(R.string.align_recovery_key_qr);
                    handlingCode.set(false);
                    Toast.makeText(this, R.string.vendor_key_invalid, Toast.LENGTH_SHORT).show();
                    return;
                }

                Intent intent = new Intent(this, DeviceStatusActivity.class);
                intent.putExtra("vendor_key", vendorKey);
                startActivity(intent);
                finish();
            });
        }, "EMILock-ScannedKeyCheck").start();
    }

    private void confirmDeviceRelease(String code) {
        if (isFinishing() || isDestroyed()) return;
        if (!EmiPolicy.isDeviceOwner(this)) {
            finish();
            return;
        }

        if (!EmiServer.hasDeviceReleaseEndpoint()) {
            resumeReleaseScan(code, R.string.device_release_not_configured);
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.device_release_confirm_title)
                .setMessage(R.string.device_release_confirm_message)
                .setPositiveButton(R.string.device_release_confirm_button,
                        (dialog, which) -> verifyDeviceRelease(code))
                .setNegativeButton(android.R.string.cancel,
                        (dialog, which) -> resumeReleaseScan(code, R.string.align_device_release_qr))
                .setOnCancelListener(dialog -> resumeReleaseScan(code, R.string.align_device_release_qr))
                .show();
    }

    private void verifyDeviceRelease(String code) {
        scanCaption.setText(R.string.device_release_verifying);
        Context app = getApplicationContext();
        String generation = EmiPolicy.profileGeneration(app);
        new Thread(() -> {
            boolean authorized = EmiServer.authorizeDeviceRelease(app, code);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!EmiPolicy.isDeviceOwner(this)) {
                    finish();
                    return;
                }

                if (!authorized || !generation.equals(EmiPolicy.profileGeneration(this))
                        || !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) {
                    resumeReleaseScan(code, R.string.device_release_not_authorized);
                    return;
                }

                if (!EmiPolicy.releaseLock(this) || EmiPolicy.isDeviceOwner(this)) {
                    resumeReleaseScan(code, R.string.device_release_failed);
                    return;
                }

                Toast.makeText(this, R.string.device_release_complete, Toast.LENGTH_LONG).show();
                LockActivity paymentScreen = LockActivity.getInstance();
                if (paymentScreen != null) paymentScreen.finishAfterPolicyRelease();
                finish();
            });
        }, "EMILock-DeviceRelease").start();
    }

    private void resumeReleaseScan(String code, int message) {
        rejectedCameraKey = code;
        scanCaption.setText(message);
        handlingCode.set(false);
    }

    private void startCamera() {
        ProcessCameraProvider.getInstance(this).addListener(() -> {
            try {
                ProcessCameraProvider provider = ProcessCameraProvider.getInstance(this).get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(cameraPreview.getSurfaceProvider());

                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                analysis.setAnalyzer(cameraExecutor, imageProxy -> {
                    if (handlingCode.get()) {
                        imageProxy.close();
                        return;
                    }
                    android.media.Image mediaImage = imageProxy.getImage();
                    if (mediaImage == null) {
                        imageProxy.close();
                        return;
                    }
                    InputImage image = InputImage.fromMediaImage(
                            mediaImage, imageProxy.getImageInfo().getRotationDegrees());
                    BarcodeScanning.getClient().process(image)
                            .addOnSuccessListener(barcodes -> {
                                for (Barcode barcode : barcodes) {
                                    String rawCode = barcode.getRawValue();
                                    if (barcode.getFormat() == Barcode.FORMAT_QR_CODE
                                            && rawCode != null
                                            && !rawCode.trim().isEmpty()) {
                                        String code = rawCode.trim();
                                        if (!code.equals(rejectedCameraKey)
                                                && handlingCode.compareAndSet(false, true)) {
                                            if (deviceRelease) {
                                                confirmDeviceRelease(code);
                                            } else {
                                                checkScannedKey(code);
                                            }
                                        }
                                        return;
                                    }
                                }
                                rejectedCameraKey = null;
                            })
                            .addOnFailureListener(error -> { })
                            .addOnCompleteListener(task -> imageProxy.close());
                });

                provider.unbindAll();
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);
            } catch (Exception error) {
                Toast.makeText(this, R.string.camera_start_failed, Toast.LENGTH_LONG).show();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (cameraExecutor != null) cameraExecutor.shutdown();
    }
}