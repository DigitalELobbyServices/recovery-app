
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

                    String targetPhone = getIntent().getStringExtra("phone_number");
                    Toast.makeText(this, R.string.verifying_vendor_key, Toast.LENGTH_SHORT).show();

                    new Thread(() -> {
                        EmiServer.PhoneRegistrationStatus vendorStatus =
                                EmiServer.verifyVendorKeyAndPhone(scannedCode.trim(), targetPhone);

                        runOnUiThread(() -> {
                            Intent result = new Intent();
                            String resolvedUuid = vendorStatus != null && vendorStatus.vendorKeyUuid != null
                                    && !vendorStatus.vendorKeyUuid.trim().isEmpty()
                                    ? vendorStatus.vendorKeyUuid : scannedCode.trim();
                            result.putExtra("vendor_key", resolvedUuid);
                            if (vendorStatus != null && vendorStatus.vendorUpiUrl != null) {
                                result.putExtra("vendor_upi_url", vendorStatus.vendorUpiUrl);
                            }
                            if (vendorStatus != null && vendorStatus.vendorKeyDbId != null) {
                                result.putExtra("vendor_key_id", vendorStatus.vendorKeyDbId);
                            }
                            if (vendorStatus.customerId != null) result.putExtra("customer_id", vendorStatus.customerId);
                            if (vendorStatus.customerDetails != null) {
                                result.putExtra("customer_details", vendorStatus.customerDetails.toString());
                            }
                            setResult(RESULT_OK, result);
                            finish();
                        });
                    }).start();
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
