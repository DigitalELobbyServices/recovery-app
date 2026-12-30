package com.renukai.emilock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class DeviceStatusActivity extends AppCompatActivity {
    private LinearLayout simContainer;
    private View cardManualInput;
    private View containerManualPhone;
    private EditText fieldManualPhone;
    private View containerManualImei;
    private EditText fieldManualImei;
    private MaterialButton btnDetailsSubmit;

    private ActivityResultLauncher<String[]> permissionLauncher;
    private ActivityResultLauncher<Intent> vendorScanLauncher;
    private String detectedImei;
    private String detectedPhone;
    private int selectedSubscriptionId = SubscriptionManager.INVALID_SUBSCRIPTION_ID;
    private String submittedImei;
    private String submittedPhone;
    private final List<RadioButton> phoneChoiceButtons = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        RecoveryGuardHeader.setContentView(this, R.layout.activity_device_status);
        findViewById(R.id.btnStatusBack).setOnClickListener(v -> finish());
        simContainer = findViewById(R.id.simSlotsContainer);

        cardManualInput = findViewById(R.id.cardManualInput);
        containerManualPhone = findViewById(R.id.containerManualPhone);
        fieldManualPhone = findViewById(R.id.fieldManualPhone);
        containerManualImei = findViewById(R.id.containerManualImei);
        fieldManualImei = findViewById(R.id.fieldManualImei);
        btnDetailsSubmit = findViewById(R.id.btnDetailsSubmit);

        if (state != null) {
            selectedSubscriptionId = state.getInt("selected_subscription_id",
                    SubscriptionManager.INVALID_SUBSCRIPTION_ID);
            submittedImei = state.getString("submitted_imei");
            submittedPhone = state.getString("submitted_phone");
        }

        final String model = getSystemDeviceName();
        ((TextView) findViewById(R.id.tvDeviceName)).setText(model);

        vendorScanLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        String vendorKey = result.getData().getStringExtra("vendor_key");
                        if (!empty(vendorKey)) {
                            verifyKeyAndContinue(model, vendorKey, submittedPhone, submittedImei);
                        }
                    }
                }
        );

        btnDetailsSubmit.setOnClickListener(v -> submitDetails(model));

        permissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                grants -> {
                    showSimDetails();
                    if (cardManualInput.getVisibility() != View.VISIBLE) return;
                    for (String permission : permissionsForDetection()) {
                        if (Boolean.FALSE.equals(grants.get(permission))
                                && !shouldShowRequestPermissionRationale(permission)) {
                            showPhonePermissionSettings();
                            break;
                        }
                    }
                });

        if (state == null) requestPhonePermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        showSimDetails();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("selected_subscription_id", selectedSubscriptionId);
        state.putString("submitted_imei", submittedImei);
        state.putString("submitted_phone", submittedPhone);
    }

    private void submitDetails(String model) {
        String finalPhone = empty(detectedPhone)
                ? fieldManualPhone.getText().toString().trim() : detectedPhone;
        String finalImei = empty(detectedImei)
                ? fieldManualImei.getText().toString().trim() : detectedImei;

        if (!isValidMobileNumber(finalPhone)) {
            fieldManualPhone.setError(getString(R.string.phone_number_required));
            fieldManualPhone.requestFocus();
            return;
        }

        if (!isUsableImei(finalImei)) {
            if (fieldManualImei != null) {
                fieldManualImei.setError(getString(R.string.imei_required));
                fieldManualImei.requestFocus();
            } else {
                Toast.makeText(this, R.string.imei_required, Toast.LENGTH_LONG).show();
            }
            return;
        }

        if (!NetworkUtils.checkInternetOrShowDialog(this)) {
            return;
        }

        String vendorKey = getIntent().getStringExtra("vendor_key");
        if (empty(vendorKey)) {
            scanVendorKey(finalPhone, finalImei);
        } else {
            verifyKeyAndContinue(model, vendorKey, finalPhone, finalImei);
        }
    }

    private void scanVendorKey(String phone, String imei) {
        submittedPhone = phone;
        submittedImei = imei;
        vendorScanLauncher.launch(new Intent(this, VendorScanActivity.class));
    }

    private void verifyKeyAndContinue(String model, String vendorKey, String phone, String imei) {
        if (!btnDetailsSubmit.isEnabled() || !NetworkUtils.checkInternetOrShowDialog(this)) return;

        btnDetailsSubmit.setEnabled(false);
        btnDetailsSubmit.setText(R.string.verifying_vendor_key);

        new Thread(() -> {
            EmiServer.PhoneRegistrationStatus vendorStatus =
                    EmiServer.verifyVendorKeyAndPhone(vendorKey, phone);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                btnDetailsSubmit.setEnabled(true);
                btnDetailsSubmit.setText(R.string.submit_device_details);

                if (vendorStatus.vendorKeyStatus == EmiServer.VendorKeyStatus.USED) {
                    if (empty(getIntent().getStringExtra("vendor_key"))) {
                        Toast.makeText(this, R.string.vendor_key_invalid, Toast.LENGTH_SHORT).show();
                        scanVendorKey(phone, imei);
                    } else {
                        Intent scan = new Intent(this, RecoveryKeyScanActivity.class);
                        scan.putExtra(RecoveryKeyScanActivity.EXTRA_USED_VENDOR_KEY, true);
                        startActivity(scan);
                        finish();
                    }
                    return;
                }

                if (!vendorStatus.canStartRegistration()) {
                    new AlertDialog.Builder(this)
                            .setMessage(vendorStatus.vendorKeyStatus == EmiServer.VendorKeyStatus.UNUSED
                                    ? R.string.registration_customer_lookup_failed
                                    : R.string.registration_vendor_key_check_failed)
                            .setPositiveButton(R.string.retry,
                                    (dialog, which) -> verifyKeyAndContinue(model, vendorKey, phone, imei))
                            .setNeutralButton(R.string.scan_another_vendor_key,
                                    (dialog, which) -> scanVendorKey(phone, imei))
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                    return;
                }

                Intent next = new Intent(this, RegistrationActivity.class);
                next.putExtra("device_name", model);
                next.putExtra("vendor_key", vendorStatus.vendorKeyUuid);
                next.putExtra("vendor_upi_url", vendorStatus.vendorUpiUrl);
                next.putExtra("vendor_key_id", vendorStatus.vendorKeyDbId);
                next.putExtra("imei", imei);
                next.putExtra("phone_number", phone);
                if (vendorStatus.customerDetails != null) {
                    next.putExtra("customer_id", vendorStatus.customerId);
                    next.putExtra("customer_details", vendorStatus.customerDetails.toString());
                }
                startActivity(next);
            });
        }, "EMILock-VendorVerification").start();
    }

    private List<String> permissionsForDetection() {
        List<String> permissions = new ArrayList<>();
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            return permissions;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.READ_PHONE_STATE);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_NUMBERS)
                != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.READ_PHONE_NUMBERS);
        }
        return permissions;
    }

    private void requestPhonePermissions() {
        List<String> missing = permissionsForDetection();
        if (missing.isEmpty()) return;
        String[] permissions = missing.toArray(new String[0]);

        for (String permission : permissions) {
            if (shouldShowRequestPermissionRationale(permission)) {
                new AlertDialog.Builder(this)
                        .setTitle(R.string.device_detection_title)
                        .setMessage(R.string.device_detection_rationale)
                        .setPositiveButton(R.string.device_detection_allow,
                                (dialog, which) -> permissionLauncher.launch(permissions))
                        .setNegativeButton(R.string.device_detection_manual, null)
                        .show();
                return;
            }
        }
        permissionLauncher.launch(permissions);
    }

    private void showPhonePermissionSettings() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.device_detection_title)
                .setMessage(R.string.device_detection_settings_message)
                .setPositiveButton(R.string.device_detection_settings, (dialog, which) -> {
                    Intent settings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null));
                    startActivity(settings);
                })
                .setNegativeButton(R.string.device_detection_manual, null)
                .show();
    }

    private void showSimDetails() {
        simContainer.removeAllViews();
        phoneChoiceButtons.clear();

        TelephonyManager telephony = getSystemService(TelephonyManager.class);
        SubscriptionManager subscriptions = getSystemService(SubscriptionManager.class);
        List<SimDetails> sims = new ArrayList<>();
        for (SubscriptionInfo info : activeSubscriptions(subscriptions)) {
            int slot = info.getSimSlotIndex();
            if (slot < 0) continue;
            sims.add(new SimDetails(info.getSubscriptionId(), slot,
                    readImei(telephony, slot), readPhoneNumber(telephony, subscriptions, info)));
        }

        if (sims.isEmpty()) {
            SimDetails device = new SimDetails(SubscriptionManager.INVALID_SUBSCRIPTION_ID,
                    0, readImei(telephony, 0), null);
            selectSim(device);
            addSimCard(device, false);
            return;
        }

        selectSim(preferredSim(sims));
        for (SimDetails sim : sims) {
            addSimCard(sim, sims.size() > 1);
        }
    }

    @SuppressLint("MissingPermission")
    private List<SubscriptionInfo> activeSubscriptions(SubscriptionManager subscriptions) {
        if (subscriptions == null) return Collections.emptyList();
        try {
            List<SubscriptionInfo> active = subscriptions.getActiveSubscriptionInfoList();
            return active != null ? active : Collections.emptyList();
        } catch (SecurityException | UnsupportedOperationException | IllegalStateException ignored) {
            return Collections.emptyList();
        }
    }

    @SuppressLint({"MissingPermission", "HardwareIds"})
    @SuppressWarnings("deprecation")
    private String readImei(TelephonyManager telephony, int slot) {
        if (telephony == null) return null;
        try {
            // Android authorizes IMEI reads separately from the phone number permission.
            String imei = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? telephony.getImei(slot) : telephony.getDeviceId(slot);
            return isUsableImei(imei) ? imei.trim() : null;
        } catch (SecurityException | UnsupportedOperationException | IllegalStateException ignored) {
            return null;
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private String readPhoneNumber(TelephonyManager telephony, SubscriptionManager subscriptions,
                                   SubscriptionInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_NUMBERS)
                != PackageManager.PERMISSION_GRANTED) {
            return null;
        }

        try {
            int subscriptionId = info.getSubscriptionId();
            String number = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? subscriptions.getPhoneNumber(subscriptionId) : info.getNumber();
            String mobile = normalizeDetectedPhone(number, info.getCountryIso());
            if (mobile != null || telephony == null) return mobile;

            TelephonyManager sim = telephony.createForSubscriptionId(subscriptionId);
            return normalizeDetectedPhone(sim.getLine1Number(), info.getCountryIso());
        } catch (SecurityException | UnsupportedOperationException | IllegalStateException ignored) {
            return null;
        }
    }

    private String normalizeDetectedPhone(String number, String countryIso) {
        if (number == null) return null;

        String mobile = number.replaceAll("[\\s().-]", "");
        if (mobile.matches("(?:\\+91|0091)[0-9]{10}")
                || ("in".equalsIgnoreCase(countryIso) && mobile.matches("(?:91|0)[0-9]{10}"))) {
            return mobile.substring(mobile.length() - 10);
        }
        return isValidMobileNumber(mobile) ? mobile : null;
    }

    private SimDetails preferredSim(List<SimDetails> sims) {
        int defaultVoice = SubscriptionManager.getDefaultVoiceSubscriptionId();
        SimDetails defaultWithNumber = null;
        SimDetails firstWithNumber = null;
        SimDetails firstWithImei = null;
        for (SimDetails sim : sims) {
            if (sim.subscriptionId == selectedSubscriptionId) return sim;
            if (!empty(sim.phone)) {
                if (sim.subscriptionId == defaultVoice) defaultWithNumber = sim;
                if (firstWithNumber == null) firstWithNumber = sim;
            }
            if (firstWithImei == null && !empty(sim.imei)) firstWithImei = sim;
        }
        if (defaultWithNumber != null) return defaultWithNumber;
        if (firstWithNumber != null) return firstWithNumber;
        return firstWithImei != null ? firstWithImei : sims.get(0);
    }

    private void selectSim(SimDetails sim) {
        selectedSubscriptionId = sim.subscriptionId;
        detectedImei = sim.imei;
        detectedPhone = sim.phone;
        boolean needsPhone = empty(detectedPhone);
        boolean needsImei = empty(detectedImei);
        containerManualPhone.setVisibility(needsPhone ? View.VISIBLE : View.GONE);
        containerManualImei.setVisibility(needsImei ? View.VISIBLE : View.GONE);
        cardManualInput.setVisibility(needsPhone || needsImei ? View.VISIBLE : View.GONE);
    }

    private boolean isValidMobileNumber(String number) {
        return number != null && number.matches("[0-9]{10}");
    }

    private boolean isUsableImei(String imei) {
        return imei != null && imei.trim().matches("[0-9]{15}");
    }

    private static final class SimDetails {
        final int subscriptionId;
        final int slot;
        final String imei;
        final String phone;

        SimDetails(int subscriptionId, int slot, String imei, String phone) {
            this.subscriptionId = subscriptionId;
            this.slot = slot;
            this.imei = imei;
            this.phone = phone;
        }
    }

    private void addSimCard(SimDetails sim, boolean showChoice) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackgroundResource(R.drawable.welcome_status_pill);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(10);
        card.setLayoutParams(cardParams);

        TextView title = new TextView(this);
        title.setText(getString(R.string.sim_slot_title, sim.slot + 1));
        title.setTextColor(getColor(R.color.emiguard_primary));
        title.setTextSize(14);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(title);
        addValueRow(card, getString(R.string.imei_label), sim.imei);
        addValueRow(card, getString(R.string.phone_label), sim.phone);
        if (showChoice) {
            RadioButton choice = new RadioButton(this);
            choice.setText(R.string.use_sim_for_registration);
            choice.setTextColor(getColor(R.color.emiguard_secondary));
            choice.setTextSize(14);
            choice.setChecked(sim.subscriptionId == selectedSubscriptionId);
            choice.setOnClickListener(v -> {
                if (sim.subscriptionId != selectedSubscriptionId) {
                    fieldManualImei.setText("");
                    fieldManualPhone.setText("");
                }
                selectSim(sim);
                for (RadioButton button : phoneChoiceButtons) {
                    button.setChecked(button == choice);
                }
            });
            phoneChoiceButtons.add(choice);
            card.addView(choice);
        }
        simContainer.addView(card);
    }

    private void addValueRow(LinearLayout parent, String label, String value) {
        TextView row = new TextView(this);
        row.setText(getString(R.string.device_status_value, label,
                empty(value) ? getString(R.string.device_value_unavailable) : value));
        row.setTextColor(getColor(R.color.emiguard_secondary));
        row.setTextSize(14);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        row.setLayoutParams(params);
        parent.addView(row);
    }

    private String getSystemDeviceName() {
        String name = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            try {
                name = Settings.Global.getString(getContentResolver(), Settings.Global.DEVICE_NAME);
            } catch (Exception ignored) { }
        }
        if (empty(name)) {
            try {
                name = Settings.Global.getString(getContentResolver(), "device_name");
            } catch (Exception ignored) { }
        }
        if (empty(name)) {
            try {
                name = Settings.Secure.getString(getContentResolver(), "bluetooth_name");
            } catch (Exception ignored) { }
        }
        if (empty(name)) {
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
        if (empty(str)) return "";
        char first = str.charAt(0);
        if (Character.isUpperCase(first)) {
            return str;
        } else {
            return Character.toUpperCase(first) + str.substring(1);
        }
    }

    private boolean empty(String value) {
        return value == null || value.trim().isEmpty();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}