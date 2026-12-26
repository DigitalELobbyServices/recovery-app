package com.renukai.emilock;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.Intent;
import android.os.Bundle;

import java.util.ArrayList;

public class GetProvisioningModeActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String action = getIntent().getAction();

        // Legacy provisioning support: Android 11 and below
        if (DevicePolicyManager.ACTION_PROVISION_MANAGED_DEVICE.equals(action)) {
            setResult(RESULT_OK);
            finish();
            return;
        }

        // Android 12 and above
        Intent resultIntent = new Intent();

        ArrayList<Integer> allowedModes =
                getIntent().getIntegerArrayListExtra(
                        DevicePolicyManager.EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES
                );

        int fullyManagedMode =
                DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE;

        if (allowedModes != null && !allowedModes.contains(fullyManagedMode)) {
            setResult(RESULT_CANCELED);
            finish();
            return;
        }

        resultIntent.putExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_MODE,
                fullyManagedMode
        );

        setResult(RESULT_OK, resultIntent);
        finish();
    }
}