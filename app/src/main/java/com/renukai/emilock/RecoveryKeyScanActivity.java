package com.renukai.emilock;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class RecoveryKeyScanActivity extends AppCompatActivity {
    private PreviewView cameraPreview;
    private TextView scanCaption;
    private ExecutorService cameraExecutor;
    private final AtomicBoolean handlingCode = new AtomicBoolean(false);
    private ActivityResultLauncher<String> cameraPermissionLauncher;
    private ActivityResultLauncher<String> imagePickerLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_recovery_key_scan);
        cameraPreview = findViewById(R.id.cameraPreview);
        scanCaption = findViewById(R.id.scanCaption);
        cameraExecutor = Executors.newSingleThreadExecutor();

        cameraPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) {
                        cameraPreview.setVisibility(android.view.View.VISIBLE);
                        startCamera();
                    }
                    else Toast.makeText(this, R.string.camera_permission_required, Toast.LENGTH_LONG).show();
                });

        imagePickerLauncher = registerForActivityResult(
                new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri != null) {
                        processQrFromImageUri(uri);
                    }
                });

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        findViewById(R.id.btnStartScan).setOnClickListener(v -> {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED) {
                cameraPreview.setVisibility(android.view.View.VISIBLE);
                startCamera();
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
            }
        });

        findViewById(R.id.btnUploadQr).setOnClickListener(v -> imagePickerLauncher.launch("image/*"));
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
                            if (!NetworkUtils.checkInternetOrShowDialog(this)) {
                                handlingCode.set(false);
                                return;
                            }
                            String rawCode = foundCode;
                            Intent intent = new Intent(this, DeviceStatusActivity.class);
                            intent.putExtra("vendor_key", rawCode.trim());
                            startActivity(intent);
                            finish();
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
                                            && !rawCode.trim().isEmpty()
                                            && handlingCode.compareAndSet(false, true)) {
                                        runOnUiThread(() -> {
                                            Intent intent = new Intent(this, DeviceStatusActivity.class);
                                            intent.putExtra("vendor_key", rawCode.trim());
                                            startActivity(intent);
                                            finish();
                                        });
                                        break;
                                    }
                                }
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