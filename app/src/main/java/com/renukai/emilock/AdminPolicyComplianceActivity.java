package com.renukai.emilock;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

public class AdminPolicyComplianceActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Complete the provisioning compliance step.
        // Existing EMI payment and lock logic remains unchanged.

        Intent resultIntent = new Intent();
        setResult(RESULT_OK, resultIntent);
        finish();
    }
}