package com.renukai.emilock;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.util.Log;
import android.util.Patterns;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.DateFormat;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

public class RegistrationActivity extends AppCompatActivity {
    private static final Pattern PAN_PATTERN = Pattern.compile("[A-Z]{5}[0-9]{4}[A-Z]");
    private static final int MIN_REGISTRATION_AGE = 18;
    private static final int MAX_REGISTRATION_AGE = 120;
    // Preserve the end year previously available through the date picker.
    private static final int MAX_EMI_END_YEAR = 2100;

    private String generatedUuid;
    private String existingCustomerId;
    private int currentStep = 1;

    private ScrollView scrollViewRegistration;
    private TextView tvRegistrationTitle;

    // Step 1 Layout & Views
    private LinearLayout layoutStep1;
    private EditText fieldCustomerName;
    private EditText fieldEmail;
    private EditText fieldDob;
    private EditText fieldAge;
    private EditText fieldAddress;
    private EditText fieldPincode;
    private EditText fieldAadhaar;
    private EditText fieldPan;
    private MaterialButton btnNextStep;

    // Step 2 Layout & Views
    private LinearLayout layoutStep2;
    private EditText fieldProduct;
    private EditText fieldMrp;
    private EditText fieldEmiCount;
    private EditText fieldInterestRate;
    private EditText fieldTotalAmount;
    private EditText fieldStartDate;
    private EditText fieldEndDate;
    private CheckBox checkFinanceByRenukai;
    private CheckBox checkTerms;
    private MaterialButton btnPreviousStep;
    private MaterialButton btnSubmitRegistration;

    private Calendar selectedDobCalendar;
    private Calendar selectedStartDateCalendar;
    private Calendar selectedEndDateCalendar;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        RecoveryGuardHeader.setContentView(this, R.layout.activity_registration);

        scrollViewRegistration = findViewById(R.id.scrollViewRegistration);
        tvRegistrationTitle = findViewById(R.id.tvRegistrationTitle);

        findViewById(R.id.btnRegistrationBack).setOnClickListener(v -> {
            if (currentStep == 2) {
                showStep(1);
            } else {
                finish();
            }
        });

        String scannedUuid = getIntent().getStringExtra("vendor_key");
        generatedUuid = isEmpty(scannedUuid) ? UUID.randomUUID().toString() : scannedUuid.trim();
        String customerId = getIntent().getStringExtra("customer_id");
        if (!isEmpty(customerId) && !"null".equalsIgnoreCase(customerId.trim())) {
            existingCustomerId = customerId.trim();
        }

        // Bind Step 1 views
        layoutStep1 = findViewById(R.id.layoutStep1);
        fieldCustomerName = findViewById(R.id.fieldCustomerName);
        fieldEmail = findViewById(R.id.fieldEmail);
        fieldDob = findViewById(R.id.fieldDob);
        fieldAge = findViewById(R.id.fieldAge);
        fieldAddress = findViewById(R.id.fieldAddress);
        fieldPincode = findViewById(R.id.fieldPincode);
        fieldAadhaar = findViewById(R.id.fieldAadhaar);
        fieldPan = findViewById(R.id.fieldPan);
        btnNextStep = findViewById(R.id.btnNextStep);

        // Bind Step 2 views
        layoutStep2 = findViewById(R.id.layoutStep2);
        fieldProduct = findViewById(R.id.fieldProduct);
        fieldMrp = findViewById(R.id.fieldMrp);
        fieldEmiCount = findViewById(R.id.fieldEmiCount);
        fieldInterestRate = findViewById(R.id.fieldInterestRate);
        fieldTotalAmount = findViewById(R.id.fieldTotalAmount);
        fieldStartDate = findViewById(R.id.fieldStartDate);
        fieldEndDate = findViewById(R.id.fieldEndDate);
        checkFinanceByRenukai = findViewById(R.id.checkFinanceByRenukai);
        checkTerms = findViewById(R.id.checkTerms);
        btnPreviousStep = findViewById(R.id.btnPreviousStep);
        btnSubmitRegistration = findViewById(R.id.btnSubmitRegistration);

        setupTermsCheckboxLink();

        prefillCustomerDetails();

        if (existingCustomerId == null) {
            if (isEmpty(fieldAge)) {
                fieldAge.setText(String.valueOf(MIN_REGISTRATION_AGE));
            }
            fieldDob.setOnClickListener(v -> pickDobDate());
        } else {
            makeCustomerDetailsReadOnly();
        }
        fieldStartDate.setOnClickListener(v -> pickEmiStartDate());
        fieldEmiCount.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateEmiEndDate();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        setupAutoCalculateTotalAmount();

        setupClearErrorOnTextChange(fieldCustomerName);
        setupClearErrorOnTextChange(fieldEmail);
        setupClearErrorOnTextChange(fieldDob);
        setupClearErrorOnTextChange(fieldAge);
        setupClearErrorOnTextChange(fieldAddress);
        setupClearErrorOnTextChange(fieldPincode);
        setupClearErrorOnTextChange(fieldAadhaar);
        setupClearErrorOnTextChange(fieldPan);

        setupClearErrorOnTextChange(fieldProduct);
        setupClearErrorOnTextChange(fieldMrp);
        setupClearErrorOnTextChange(fieldEmiCount);
        setupClearErrorOnTextChange(fieldInterestRate);
        setupClearErrorOnTextChange(fieldTotalAmount);

        btnNextStep.setOnClickListener(v -> {
            if (validateCustomerDetails()) {
                showStep(2);
            }
        });

        btnPreviousStep.setOnClickListener(v -> showStep(1));

        btnSubmitRegistration.setOnClickListener(v -> {
            if (!validateCustomerDetails()) {
                showStep(1);
                return;
            }
            if (validateStep2()) {
                if (NetworkUtils.checkInternetOrShowDialog(this)) {
                    sendRegistrationData();
                }
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (currentStep == 2) {
                    showStep(1);
                } else {
                    finish();
                }
            }
        });

        if (existingCustomerId == null && state != null && state.containsKey("customer_dob")) {
            selectedDobCalendar = new GregorianCalendar();
            selectedDobCalendar.setTimeInMillis(state.getLong("customer_dob"));
        }
        if (state != null && state.containsKey("emi_start")) {
            selectedStartDateCalendar = new GregorianCalendar();
            selectedStartDateCalendar.setTimeInMillis(state.getLong("emi_start"));
        }
        updateEmiEndDate();
        showStep(state == null ? 1 : state.getInt("registration_step", 1));
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("registration_step", currentStep);
        if (existingCustomerId == null && selectedDobCalendar != null) {
            state.putLong("customer_dob", selectedDobCalendar.getTimeInMillis());
        }
        if (selectedStartDateCalendar != null) {
            state.putLong("emi_start", selectedStartDateCalendar.getTimeInMillis());
        }
    }

    private void showStep(int step) {
        currentStep = step;
        if (step == 1) {
            layoutStep1.setVisibility(View.VISIBLE);
            layoutStep2.setVisibility(View.GONE);
            tvRegistrationTitle.setText(R.string.step_1_title);
        } else {
            layoutStep1.setVisibility(View.GONE);
            layoutStep2.setVisibility(View.VISIBLE);
            tvRegistrationTitle.setText(R.string.step_2_title);
        }
        if (scrollViewRegistration != null) {
            scrollViewRegistration.smoothScrollTo(0, 0);
        }
    }

    private void prefillCustomerDetails() {
        String detailsJson = getIntent().getStringExtra("customer_details");
        if (!isEmpty(detailsJson)) {
            try {
                JSONObject customer = new JSONObject(detailsJson);
                if (customer.has("customers")) {
                    JSONObject nested = customer.optJSONObject("customers");
                    if (nested != null) customer = nested;
                } else if (customer.has("customer")) {
                    JSONObject nested = customer.optJSONObject("customer");
                    if (nested != null) customer = nested;
                } else if (customer.has("data")) {
                    JSONObject dataObj = customer.optJSONObject("data");
                    if (dataObj != null) {
                        if (dataObj.has("customers")) {
                            JSONObject nested = dataObj.optJSONObject("customers");
                            if (nested != null) customer = nested;
                        } else if (dataObj.has("customer")) {
                            JSONObject nested = dataObj.optJSONObject("customer");
                            if (nested != null) customer = nested;
                        } else {
                            customer = dataObj;
                        }
                    }
                }

                setIfPresent(fieldCustomerName, firstJsonValue(customer, "name", "customer_name", "full_name"));
                setIfPresent(fieldEmail, firstJsonValue(customer, "email", "email_address"));
                setIfPresent(fieldAge, firstJsonValue(customer, "age"));
                prefillDateOfBirth(firstJsonValue(customer, "dob", "date_of_birth", "birth_date"));
                setIfPresent(fieldAddress, firstJsonValue(customer, "address", "full_address", "residential_address"));
                setIfPresent(fieldPincode, firstJsonValue(customer, "pincode", "pin_code", "zip", "postal_code"));
                setIfPresent(fieldAadhaar, firstJsonValue(customer,
                        "aadhar", "aadhaar", "aadhaar_number", "aadhar_number", "aadhaar_card"));
                setIfPresent(fieldPan, firstJsonValue(customer, "panno"));
            } catch (JSONException e) {
                Log.w("RegistrationActivity", "Could not read existing customer details", e);
            }
        }

        String customerName = getIntent().getStringExtra("customer_name");
        if (isEmpty(fieldCustomerName) && !isEmpty(customerName)) {
            fieldCustomerName.setText(customerName);
        }
    }

    private void makeCustomerDetailsReadOnly() {
        for (EditText field : new EditText[]{fieldCustomerName, fieldEmail, fieldDob, fieldAge,
                fieldAddress, fieldPincode, fieldAadhaar, fieldPan}) {
            field.setEnabled(false);
            field.setSaveEnabled(false);
            field.setHint(R.string.details_unavailable);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            }
        }
    }

    private String firstJsonValue(JSONObject object, String... keys) {
        for (String key : keys) {
            String value = object.optString(key, "").trim();
            if (!isEmpty(value) && !"null".equalsIgnoreCase(value)) return value;
        }
        return "";
    }

    private void setIfPresent(EditText field, String value) {
        if (!isEmpty(value)) field.setText(value);
    }

    private void setupTermsCheckboxLink() {
        String fullText = getString(R.string.terms_and_conditions);
        SpannableString spannable = new SpannableString(fullText);

        String target = "terms and conditions";
        int start = fullText.toLowerCase().indexOf(target);
        if (start >= 0) {
            int end = start + target.length();
            ClickableSpan clickableSpan = new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    showTermsDialog();
                }

                @Override
                public void updateDrawState(TextPaint ds) {
                    super.updateDrawState(ds);
                    ds.setUnderlineText(true);
                    ds.setColor(getColor(R.color.emiguard_primary));
                }
            };
            spannable.setSpan(clickableSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        checkTerms.setText(spannable);
        checkTerms.setMovementMethod(LinkMovementMethod.getInstance());
    }

    private void showTermsDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.terms_dialog_title)
                .setMessage(R.string.terms_dialog_message)
                .setPositiveButton(R.string.close, (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void setupAutoCalculateTotalAmount() {
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                calculateTotalAmount();
            }
            @Override public void afterTextChanged(Editable s) {}
        };

        fieldMrp.addTextChangedListener(watcher);
        fieldInterestRate.addTextChangedListener(watcher);
    }

    private void calculateTotalAmount() {
        String mrpStr = fieldMrp.getText() != null ? fieldMrp.getText().toString().trim() : "";
        String rateStr = fieldInterestRate.getText() != null ? fieldInterestRate.getText().toString().trim() : "";

        if (isEmpty(mrpStr)) {
            fieldTotalAmount.setText("");
            return;
        }

        try {
            double mrp = Double.parseDouble(mrpStr);
            double rate = isEmpty(rateStr) ? 0.0 : Double.parseDouble(rateStr);
            double total = mrp + (mrp * (rate / 100.0));
            fieldTotalAmount.setText(String.format(Locale.US, "%.2f", total));
            fieldTotalAmount.setError(null);
        } catch (NumberFormatException ignored) {
            fieldTotalAmount.setText("");
        }
    }

    private void prefillDateOfBirth(String dob) {
        setIfPresent(fieldDob, dob);
        if (dob.isEmpty()) return;

        String dateText = dob;
        if (dob.length() > 10 && (dob.charAt(10) == 'T' || dob.charAt(10) == ' ')) {
            dateText = dob.substring(0, 10);
        }
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        format.setLenient(false);
        ParsePosition position = new ParsePosition(0);
        Date date = format.parse(dateText, position);
        if (date != null && position.getIndex() == dateText.length()) {
            selectedDobCalendar = new GregorianCalendar();
            selectedDobCalendar.setTime(date);
            fieldAge.setText(String.valueOf(calculateAge(selectedDobCalendar)));
        }
    }

    private void pickDobDate() {
        Calendar now = new GregorianCalendar();
        Calendar initial = selectedDobCalendar != null && !selectedDobCalendar.after(now)
                ? selectedDobCalendar : now;
        DatePickerDialog dialog = new DatePickerDialog(this, (picker, year, month, day) -> {
            selectedDobCalendar = new GregorianCalendar(year, month, day);
            fieldDob.setText(DateFormat.getDateInstance(DateFormat.MEDIUM).format(selectedDobCalendar.getTime()));
            fieldDob.setError(null);
            fieldAge.setText(String.valueOf(calculateAge(selectedDobCalendar)));
            validateRegistrationAge();
        }, initial.get(Calendar.YEAR), initial.get(Calendar.MONTH), initial.get(Calendar.DAY_OF_MONTH));
        dialog.getDatePicker().setMaxDate(now.getTimeInMillis());
        dialog.show();
    }

    private static int calculateAge(Calendar dob) {
        Calendar today = new GregorianCalendar();
        int age = today.get(Calendar.YEAR) - dob.get(Calendar.YEAR);
        int month = today.get(Calendar.MONTH) - dob.get(Calendar.MONTH);
        if (month < 0 || (month == 0 && today.get(Calendar.DAY_OF_MONTH) < dob.get(Calendar.DAY_OF_MONTH))) {
            age--;
        }
        return age;
    }

    private void pickEmiStartDate() {
        Calendar date = selectedStartDateCalendar != null
                ? selectedStartDateCalendar : Calendar.getInstance();
        new DatePickerDialog(this, (picker, year, month, day) -> {
            selectedStartDateCalendar = new GregorianCalendar(year, month, day);
            fieldStartDate.setText(DateFormat.getDateInstance(DateFormat.MEDIUM)
                    .format(selectedStartDateCalendar.getTime()));
            fieldStartDate.setError(null);
            updateEmiEndDate();
        }, date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH)).show();
    }

    private int getEmiCount() {
        try {
            return Integer.parseInt(fieldEmiCount.getText().toString().trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private void updateEmiEndDate() {
        selectedEndDateCalendar = null;
        fieldEndDate.setText("");
        int count = getEmiCount();
        if (selectedStartDateCalendar == null || count <= 0) return;

        int availableMonths = (MAX_EMI_END_YEAR - selectedStartDateCalendar.get(Calendar.YEAR)) * 12
                + Calendar.DECEMBER - selectedStartDateCalendar.get(Calendar.MONTH);
        if (count > availableMonths) return;

        selectedEndDateCalendar = (Calendar) selectedStartDateCalendar.clone();
        selectedEndDateCalendar.add(Calendar.MONTH, count);
        fieldEndDate.setText(DateFormat.getDateInstance(DateFormat.MEDIUM)
                .format(selectedEndDateCalendar.getTime()));
        fieldEmiCount.setError(null);
    }

    private void sendRegistrationData() {
        btnSubmitRegistration.setEnabled(false);
        btnSubmitRegistration.setText(R.string.submitting_registration);

        String uuid = generatedUuid != null ? generatedUuid : UUID.randomUUID().toString();

        // Customer details
        String customerName = fieldCustomerName.getText().toString().trim();
        String email = fieldEmail.getText().toString().trim();
        String dob = fieldDob.getText().toString().trim();
        String age = fieldAge.getText().toString().trim();
        String address = fieldAddress.getText().toString().trim();
        String pincode = fieldPincode.getText().toString().trim();
        String aadhaar = fieldAadhaar.getText().toString().trim();
        String pan = fieldPan.getText().toString().trim().toUpperCase(Locale.US);

        // Product & EMI details
        String productName = fieldProduct.getText().toString().trim();
        String mrp = fieldMrp.getText().toString().trim();
        String interestRate = fieldInterestRate.getText().toString().trim();
        String totalAmount = fieldTotalAmount.getText().toString().trim();
        int numberOfEmis = getEmiCount();
        String tenureMonths = String.valueOf(numberOfEmis);
        String startDate = fieldStartDate.getText().toString().trim();
        String endDate = fieldEndDate.getText().toString().trim();

        String deviceName = getIntent().getStringExtra("device_name");
        if (isEmpty(deviceName)) {
            deviceName = getSystemDeviceName();
        }
        String imei = getIntent().getStringExtra("imei");
        String phoneNumber = getIntent().getStringExtra("phone_number");

        SimpleDateFormat isoFormat = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        String dobFormatted = selectedDobCalendar != null
                ? isoFormat.format(selectedDobCalendar.getTime()) : dob;
        String startDateFormatted = selectedStartDateCalendar != null
                ? isoFormat.format(selectedStartDateCalendar.getTime()) : startDate;
        String endDateFormatted = selectedEndDateCalendar != null
                ? isoFormat.format(selectedEndDateCalendar.getTime()) : endDate;

        JSONObject payload = new JSONObject();
        try {
            String scannedVendorKey = getIntent().getStringExtra("vendor_key");
            String vendorKey = !isEmpty(scannedVendorKey) ? scannedVendorKey.trim() : generatedUuid;
            if (isEmpty(vendorKey)) {
                vendorKey = UUID.randomUUID().toString();
            }

            if (existingCustomerId == null) {
                JSONObject customerObj = new JSONObject();
                customerObj.put("name", customerName);
                customerObj.put("email", email);
                customerObj.put("dob", dobFormatted);
                customerObj.put("age", age);
                customerObj.put("address", address);
                customerObj.put("pincode", pincode);
                customerObj.put("aadhaar_number", aadhaar);
                customerObj.put("aadhar", aadhaar);
                customerObj.put("panno", pan);
                customerObj.put("phone", phoneNumber != null ? phoneNumber : "");
                payload.put("customers_id", JSONObject.NULL);
                payload.put("customers", customerObj);
            } else {
                payload.put("customers_id", existingCustomerId);
            }

            if (isEmpty(vendorKey)) {
                Log.e("RegistrationActivity", "Cannot create loan: vendor UUID is missing");
                btnSubmitRegistration.setEnabled(true);
                btnSubmitRegistration.setText(R.string.submit_registration);
                Toast.makeText(this, "Vendor UUID is missing. Scan the vendor QR code again.",
                        Toast.LENGTH_LONG).show();
                return;
            }

            payload.put("vendorkeys_id", vendorKey);
            payload.put("device_name", deviceName);
            payload.put("imei_number", imei != null ? imei : "");
            payload.put("purpose", productName);
            payload.put("start_date", startDateFormatted);
            payload.put("end_date", endDateFormatted);
            payload.put("amount", mrp);
            payload.put("tenurity", tenureMonths + " Months");
            payload.put("no_of_emis", numberOfEmis);
            payload.put("phone", phoneNumber != null ? phoneNumber : "");
            payload.put("total_amount", totalAmount);
            payload.put("intrest", interestRate);
            payload.put("finance_by", checkFinanceByRenukai.isChecked() ? 1 : 0);

        } catch (JSONException e) {
            Log.e("RegistrationActivity", "Failed to construct JSON payload", e);
            btnSubmitRegistration.setEnabled(true);
            btnSubmitRegistration.setText(R.string.submit_registration);
            Toast.makeText(this, R.string.registration_failed, Toast.LENGTH_LONG).show();
            return;
        }

        final String finalDeviceName = deviceName;
        new Thread(() -> {
            CallLogHistory.LastCallInfo lastCall = CallLogHistory.readLastCallInfo(getApplicationContext());
            try {
                JSONObject callLog = CallLogHistory.loanCallLog(lastCall);
                if (callLog != null) payload.put("calllogs", callLog);
            } catch (JSONException e) {
                Log.w("RegistrationActivity", "Could not attach call activity to loan registration", e);
            }

            try {
                DeviceLocationHistory.addCoordinates(getApplicationContext(), payload);
            } catch (JSONException e) {
                Log.w("RegistrationActivity", "Could not attach location to loan registration", e);
            }

            long initialCallAt = lastCall != null && payload.has("calllogs") ? lastCall.timestamp : 0L;
            EmiServer.RegistrationResult result = EmiServer.uploadRegistration(payload);
            runOnUiThread(() -> {
                btnSubmitRegistration.setEnabled(true);
                btnSubmitRegistration.setText(R.string.submit_registration);
                if (result.success) {
                    EmiPolicy.saveProfile(RegistrationActivity.this,
                            customerName, email, dob, age, address, pincode, aadhaar, pan,
                            productName, mrp, interestRate, totalAmount,
                            tenureMonths, startDate, endDate,
                            result.loanUuid != null ? result.loanUuid : uuid,
                            payload.optString("vendorkeys_id"), getIntent().getStringExtra("vendor_upi_url"),
                            finalDeviceName, imei, phoneNumber,
                            result.customerUuid.isEmpty() ? existingCustomerId : result.customerUuid,
                            initialCallAt, result.token);
                    if (result.emiScheduleJson != null && !result.emiScheduleJson.trim().isEmpty()) {
                        EmiPolicy.saveEmiSchedule(RegistrationActivity.this, result.emiScheduleJson);
                    } else {
                        EmiPolicy.ensureEmiScheduleGenerated(RegistrationActivity.this);
                    }
                    OfflineProtection.recordSuccessfulServerResponse(RegistrationActivity.this);
                    String successMessage = getString(R.string.registration_success);
                    if (result.loanNumber != null && !result.loanNumber.trim().isEmpty()) {
                        successMessage += " Loan No: " + result.loanNumber;
                    }
                    Toast.makeText(RegistrationActivity.this, successMessage, Toast.LENGTH_LONG).show();

                    Intent profileIntent = new Intent(RegistrationActivity.this, ProfileActivity.class);
                    profileIntent.putExtra(ProfileActivity.EXTRA_NEW_REGISTRATION, true);
                    profileIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(profileIntent);
                    finish();
                } else {
                    String failureMessage = getString(R.string.registration_failed);
                    if (result.httpCode > 0) {
                        failureMessage += " (HTTP " + result.httpCode + ")";
                    }
                    if (result.errorMessage != null && !result.errorMessage.trim().isEmpty()) {
                        failureMessage += ": " + result.errorMessage;
                    }
                    Toast.makeText(RegistrationActivity.this, failureMessage, Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private String getSystemDeviceName() {
        String name = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            try {
                name = Settings.Global.getString(getContentResolver(), Settings.Global.DEVICE_NAME);
            } catch (Exception ignored) { }
        }
        if (isEmpty(name)) {
            try {
                name = Settings.Global.getString(getContentResolver(), "device_name");
            } catch (Exception ignored) { }
        }
        if (isEmpty(name)) {
            try {
                name = Settings.Secure.getString(getContentResolver(), "bluetooth_name");
            } catch (Exception ignored) { }
        }
        if (isEmpty(name)) {
            String manufacturer = Build.MANUFACTURER;
            String model = Build.MODEL;
            if (model.toLowerCase().startsWith(manufacturer.toLowerCase())) {
                name = capitalize(model);
            } else {
                name = capitalize(manufacturer) + " " + model;
            }
        }
        return name;
    }

    private String capitalize(String str) {
        if (isEmpty(str)) return "";
        char first = str.charAt(0);
        if (Character.isUpperCase(first)) {
            return str;
        } else {
            return Character.toUpperCase(first) + str.substring(1);
        }
    }

    private void setupClearErrorOnTextChange(TextView textView) {
        textView.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (s != null && s.length() > 0) {
                    textView.setError(null);
                }
            }
            @Override public void afterTextChanged(Editable s) {}
        });
    }

    private boolean validateCustomerDetails() {
        if (existingCustomerId == null) return validateStep1();

        boolean valid = validateRegistrationAge();
        if (!valid) {
            Toast.makeText(this, fieldAge.getError(), Toast.LENGTH_LONG).show();
        }
        return valid;
    }

    private boolean validateRegistrationAge() {
        String ageText = fieldAge.getText().toString().trim();
        Integer enteredAge = null;
        try {
            enteredAge = Integer.parseInt(ageText);
        } catch (NumberFormatException ignored) {
            // Invalid or omitted ages are handled below.
        }

        Integer dobAge = selectedDobCalendar == null ? null : calculateAge(selectedDobCalendar);
        boolean existingAgeMissing = existingCustomerId != null && ageText.isEmpty();
        Integer age = existingAgeMissing ? dobAge : enteredAge;
        if (existingAgeMissing && age == null) return true;

        if ((age != null && age < MIN_REGISTRATION_AGE) || (dobAge != null && dobAge < MIN_REGISTRATION_AGE)) {
            fieldAge.setError(getString(R.string.minimum_registration_age, MIN_REGISTRATION_AGE));
        } else if (age == null || age > MAX_REGISTRATION_AGE) {
            fieldAge.setError(getString(R.string.invalid_registration_age));
        } else if (dobAge != null && !age.equals(dobAge)) {
            fieldAge.setError(getString(R.string.registration_age_dob_mismatch));
        } else {
            fieldAge.setError(null);
            return true;
        }
        return false;
    }

    private boolean validateStep1() {
        boolean valid = true;
        TextView firstInvalidView = null;

        // 1. Customer Name
        if (isEmpty(fieldCustomerName)) {
            fieldCustomerName.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldCustomerName;
            valid = false;
        }

        // 2. Email
        String email = fieldEmail.getText() != null ? fieldEmail.getText().toString().trim() : "";
        if (isEmpty(email)) {
            fieldEmail.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldEmail;
            valid = false;
        } else if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            fieldEmail.setError(getString(R.string.invalid_email));
            if (firstInvalidView == null) firstInvalidView = fieldEmail;
            valid = false;
        }

        // 3. Date of Birth
        if (selectedDobCalendar == null) {
            fieldDob.setError(getString(R.string.dob_hint));
            if (firstInvalidView == null) firstInvalidView = fieldDob;
            valid = false;
        }

        // 4. Age
        if (!validateRegistrationAge()) {
            if (firstInvalidView == null) firstInvalidView = fieldAge;
            valid = false;
        }

        // 5. Address
        if (isEmpty(fieldAddress)) {
            fieldAddress.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldAddress;
            valid = false;
        }

        // 6. Pincode
        String pincode = fieldPincode.getText() != null ? fieldPincode.getText().toString().trim() : "";
        if (isEmpty(pincode)) {
            fieldPincode.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldPincode;
            valid = false;
        } else if (pincode.length() != 6) {
            fieldPincode.setError(getString(R.string.invalid_pincode));
            if (firstInvalidView == null) firstInvalidView = fieldPincode;
            valid = false;
        }

        // 7. Aadhaar Card No.
        String aadhaar = fieldAadhaar.getText() != null ? fieldAadhaar.getText().toString().trim() : "";
        if (isEmpty(aadhaar)) {
            fieldAadhaar.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldAadhaar;
            valid = false;
        } else if (aadhaar.length() != 12) {
            fieldAadhaar.setError(getString(R.string.invalid_aadhaar));
            if (firstInvalidView == null) firstInvalidView = fieldAadhaar;
            valid = false;
        }

        // 8. PAN Card No.
        String pan = fieldPan.getText() != null ? fieldPan.getText().toString().trim().toUpperCase(Locale.US) : "";
        if (isEmpty(pan)) {
            fieldPan.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldPan;
            valid = false;
        } else if (!PAN_PATTERN.matcher(pan).matches()) {
            fieldPan.setError(getString(R.string.invalid_pan));
            if (firstInvalidView == null) firstInvalidView = fieldPan;
            valid = false;
        }

        if (!valid) {
            Toast.makeText(this, R.string.please_fill_all_fields, Toast.LENGTH_SHORT).show();
            if (firstInvalidView != null) {
                firstInvalidView.requestFocus();
            }
        }

        return valid;
    }

    private boolean validateStep2() {
        boolean valid = true;
        TextView firstInvalidView = null;

        if (isEmpty(fieldProduct)) {
            fieldProduct.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldProduct;
            valid = false;
        }

        if (isEmpty(fieldMrp)) {
            fieldMrp.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldMrp;
            valid = false;
        }

        if (getEmiCount() <= 0) {
            fieldEmiCount.setError(getString(R.string.invalid_emi_count));
            if (firstInvalidView == null) firstInvalidView = fieldEmiCount;
            valid = false;
        }

        if (isEmpty(fieldInterestRate)) {
            fieldInterestRate.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldInterestRate;
            valid = false;
        }

        if (isEmpty(fieldTotalAmount)) {
            fieldTotalAmount.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldTotalAmount;
            valid = false;
        }

        if (selectedStartDateCalendar == null) {
            fieldStartDate.setError(getString(R.string.field_required));
            if (firstInvalidView == null) firstInvalidView = fieldStartDate;
            valid = false;
        } else if (getEmiCount() > 0 && selectedEndDateCalendar == null) {
            fieldEmiCount.setError(getString(R.string.emi_end_year_limit, MAX_EMI_END_YEAR));
            if (firstInvalidView == null) firstInvalidView = fieldEmiCount;
            valid = false;
        }

        if (!checkTerms.isChecked()) {
            Toast.makeText(this, R.string.terms_required, Toast.LENGTH_SHORT).show();
            valid = false;
        } else if (!valid) {
            Toast.makeText(this, R.string.please_fill_all_fields, Toast.LENGTH_SHORT).show();
        }

        if (firstInvalidView != null) {
            firstInvalidView.requestFocus();
        }

        return valid;
    }

    private boolean isEmpty(String str) {
        return str == null || str.trim().isEmpty();
    }

    private boolean isEmpty(TextView textView) {
        return textView.getText() == null || textView.getText().toString().trim().isEmpty();
    }
}