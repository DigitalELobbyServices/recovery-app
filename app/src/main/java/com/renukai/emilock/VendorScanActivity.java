
package com.renukai.emilock;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

public class VendorScanActivity extends AppCompatActivity {

    private GmsBarcodeScanner scanner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        GmsBarcodeScannerOptions options =
                new GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(
                                Barcode.FORMAT_QR_CODE,
                                Barcode.FORMAT_CODE_128,
                                Barcode.FORMAT_CODE_39,
                                Barcode.FORMAT_CODE_93,
                                Barcode.FORMAT_CODABAR,
                                Barcode.FORMAT_EAN_13,
                                Barcode.FORMAT_EAN_8,
                                Barcode.FORMAT_UPC_A,
                                Barcode.FORMAT_UPC_E,
                                Barcode.FORMAT_ITF
                        )
                        .enableAutoZoom()
                        .build();

        scanner = GmsBarcodeScanning.getClient(this, options);

        startVendorScan();
    }

    private void startVendorScan() {

        scanner.startScan()
                .addOnSuccessListener(barcode -> {

                    String scannedCode = barcode.getRawValue();

                    if (scannedCode == null || scannedCode.trim().isEmpty()) {
                        Toast.makeText(
                                this,
                                "Invalid QR / Barcode",
                                Toast.LENGTH_LONG
                        ).show();

                        finish();
                        return;
                    }

                    String vendorKey = scannedCode.trim();
                    new Thread(() -> {
                        EmiServer.VendorKeyStatus status =
                                EmiServer.verifyVendorKeyAndPhone(vendorKey, null).vendorKeyStatus;
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (status == EmiServer.VendorKeyStatus.USED) {
                                Toast.makeText(this, R.string.vendor_key_invalid, Toast.LENGTH_SHORT).show();
                                startVendorScan();
                                return;
                            }

                            Intent result = new Intent();
                            result.putExtra("vendor_key", vendorKey);
                            setResult(RESULT_OK, result);
                            finish();
                        });
                    }, "EMILock-ScannedKeyCheck").start();
                })
                .addOnCanceledListener(() -> {
                    Toast.makeText(
                            this,
                            "Scan Cancelled",
                            Toast.LENGTH_SHORT
                    ).show();

                    finish();
                })
                .addOnFailureListener(error -> {

                    Toast.makeText(
                            this,
                            "Scanner Error: " + error.getMessage(),
                            Toast.LENGTH_LONG
                    ).show();

                    finish();
                });
    }
}
