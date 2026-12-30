package com.renukai.emilock;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.EditText;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class RegistrationActivityTest {
    @Test
    public void existingCustomerReviewsReadOnlyDetailsAndContinuesToFinance() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent intent = new Intent(context, RegistrationActivity.class)
                .putExtra("customer_id", "00000000-0000-4000-8000-000000000001")
                .putExtra("customer_details",
                        "{\"name\":\"Example customer\",\"dob\":\"1990-01-01\",\"panno\":null}");

        try (ActivityScenario<RegistrationActivity> scenario = ActivityScenario.launch(intent)) {
            scenario.onActivity(activity -> {
                EditText name = activity.findViewById(R.id.fieldCustomerName);
                assertEquals("Example customer", name.getText().toString());
                for (int id : new int[]{R.id.fieldCustomerName, R.id.fieldEmail, R.id.fieldDob,
                        R.id.fieldAge, R.id.fieldAddress, R.id.fieldPincode, R.id.fieldAadhaar,
                        R.id.fieldPan}) {
                    assertFalse(activity.findViewById(id).isEnabled());
                }
                assertFalse(activity.findViewById(R.id.fieldDob).hasOnClickListeners());

                EditText pan = activity.findViewById(R.id.fieldPan);
                assertEquals("", pan.getText().toString());
                assertEquals(activity.getString(R.string.details_unavailable), pan.getHint().toString());

                activity.findViewById(R.id.btnNextStep).performClick();
                assertEquals(View.VISIBLE, activity.findViewById(R.id.layoutStep2).getVisibility());
                assertTrue(activity.findViewById(R.id.fieldProduct).isEnabled());
            });
        }
    }

    @Test
    public void newCustomerCanStillEnterDetails() {
        try (ActivityScenario<RegistrationActivity> scenario =
                     ActivityScenario.launch(RegistrationActivity.class)) {
            scenario.onActivity(activity -> {
                EditText name = activity.findViewById(R.id.fieldCustomerName);
                EditText age = activity.findViewById(R.id.fieldAge);
                EditText pan = activity.findViewById(R.id.fieldPan);
                assertTrue(name.isEnabled());
                assertTrue(pan.isEnabled());
                assertTrue(pan.isFocusableInTouchMode());
                assertNotNull(pan.getKeyListener());
                assertTrue(activity.findViewById(R.id.fieldDob).hasOnClickListeners());
                assertEquals("18", age.getText().toString());
            });
        }
    }
}
