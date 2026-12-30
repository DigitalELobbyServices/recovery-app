package com.renukai.emilock;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import android.widget.ProgressBar;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.math.BigDecimal;
import java.text.DateFormat;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class ProfileActivity extends AppCompatActivity {

    static final String EXTRA_NEW_REGISTRATION = "new_registration";
    private static final String STATE_COLLAPSED_SECTIONS = "collapsed_sections";
    private static final String PREF_NOTIFICATION_PERMISSION_REQUESTED = "notification_permission_requested";
    private static final int REQUEST_NOTIFICATION_PERMISSION = 101;
    private static WeakReference<ProfileActivity> instanceRef;

    private final ArrayList<Integer> collapsedSections = new ArrayList<>(3);
    private boolean profileVisible;
    private int lookupSequence;

    static ProfileActivity getInstance() {
        WeakReference<ProfileActivity> ref = instanceRef;
        ProfileActivity a = ref == null ? null : ref.get();
        return (a != null && !a.isFinishing() && !a.isDestroyed()) ? a : null;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            ArrayList<Integer> savedSections = savedInstanceState.getIntegerArrayList(STATE_COLLAPSED_SECTIONS);
            if (savedSections != null) collapsedSections.addAll(savedSections);
        }
        instanceRef = new WeakReference<>(this);
        setContentView(new ProgressBar(this), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                moveTaskToBack(true);
            }
        });
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putIntegerArrayList(STATE_COLLAPSED_SECTIONS, new ArrayList<>(collapsedSections));
    }

    @Override
    protected void onResume() {
        super.onResume();
        instanceRef = new WeakReference<>(this);
        if (!EmiPolicy.isRegistered(this)) {
            redirectToWelcome();
            return;
        }
        if (isNewRegistration()) showProfile();
        EmiPoller.start(this, this, this::checkCustomer);
    }

    @Override
    protected void onPause() {
        super.onPause();
        lookupSequence++;
        EmiPoller.stop(this);
    }

    @Override
    protected void onDestroy() {
        if (instanceRef != null && instanceRef.get() == this) {
            instanceRef = null;
        }
        super.onDestroy();
    }

    public void refreshProfileUI() {
        if (isFinishing() || isDestroyed()) return;
        runOnUiThread(() -> {
            if (!profileVisible || isFinishing() || isDestroyed()) return;
            if (!EmiPolicy.isRegistered(this)) {
                redirectToWelcome();
                return;
            }
            RecoveryKeyScanActivity.bindDeviceReleaseButton(this);
            loadProfileData();
            loadEmiSchedule();
        });
    }

    private void redirectToWelcome() {
        Intent intent = new Intent(this, WelcomeActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    private void showProfile() {
        if (!profileVisible) {
            RecoveryGuardHeader.setContentView(this, R.layout.activity_profile);
            setupSection(R.id.headerCustomerDetails, R.id.contentCustomerDetails);
            setupSection(R.id.headerLoanDetails, R.id.contentLoanDetails);
            setupSection(R.id.headerEmiSchedule, R.id.contentEmiSchedule);
            profileVisible = true;
            requestNotificationPermissionIfNeeded();
        }
        refreshProfileUI();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || EmiPolicy.isDeviceOwner(this)
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) return;

        SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        if (preferences.getBoolean(PREF_NOTIFICATION_PERMISSION_REQUESTED, false)) return;

        preferences.edit().putBoolean(PREF_NOTIFICATION_PERMISSION_REQUESTED, true).apply();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                REQUEST_NOTIFICATION_PERMISSION);
    }

    private void setupSection(int headerId, int contentId) {
        View header = findViewById(headerId);
        View content = findViewById(contentId);
        Integer section = contentId;

        ViewCompat.setAccessibilityHeading(header, true);
        setSectionExpanded(header, content, !collapsedSections.contains(section));
        header.setOnClickListener(view -> {
            boolean expanded = collapsedSections.remove(section);
            if (!expanded) collapsedSections.add(section);
            setSectionExpanded(header, content, expanded);
        });
    }

    private void setSectionExpanded(View header, View content, boolean expanded) {
        content.setVisibility(expanded ? View.VISIBLE : View.GONE);
        header.setActivated(expanded);
        ViewCompat.setStateDescription(header, getString(expanded
                ? R.string.profile_section_expanded : R.string.profile_section_collapsed));
    }

    private boolean isNewRegistration() {
        // Only the registration handoff is protected. A later launch from Splash
        // must still check an existing profile even if the first lookup failed.
        return getIntent().getBooleanExtra(EXTRA_NEW_REGISTRATION, false)
                && EmiPolicy.awaitingCustomerConfirmation(this);
    }

    private void checkCustomer() {
        if (!NetworkUtils.isInternetAvailable(this)) {
            showProfile();
            return;
        }

        int request = ++lookupSequence;
        long scheduleRequest = EmiSync.nextSeq();
        String generation = EmiPolicy.profileGeneration(this);
        String uuid = EmiPolicy.getProfileUuid(this);
        String phone = EmiPolicy.getProfilePhoneNumber(this);
        new Thread(() -> {
            EmiServer.LoanLookup loan = EmiServer.fetchLoanDetails(getApplicationContext(), uuid);
            EmiServer.CustomerPresence presence = loan.presence;
            if (presence == EmiServer.CustomerPresence.PRESENT) {
                if (EmiPolicy.updateEmiScheduleFromRawJson(
                        getApplicationContext(), generation, scheduleRequest, loan.details)) {
                    EmiSync.onLoanScheduleRefreshed(getApplicationContext(), generation, scheduleRequest);
                }
            } else if (presence == EmiServer.CustomerPresence.UNKNOWN && !empty(phone)) {
                // Older profiles can hold the vendor key instead of a loan UUID.
                EmiServer.CustomerPresence byPhone = EmiServer.checkPhoneNumberRegistration(phone).presence;
                if (byPhone != EmiServer.CustomerPresence.UNKNOWN) presence = byPhone;
            }

            EmiServer.CustomerPresence result = presence;
            runOnUiThread(() -> {
                if (request != lookupSequence || isFinishing() || isDestroyed()) return;
                if (!generation.equals(EmiPolicy.profileGeneration(this))) return;
                boolean newRegistration = isNewRegistration();
                android.util.Log.i("EMILock", "Profile check: loan=" + loan.presence
                        + ", result=" + result + ", newRegistration=" + newRegistration);
                if (result == EmiServer.CustomerPresence.MISSING && !newRegistration
                        && phone.equals(EmiPolicy.getProfilePhoneNumber(this))) {
                    EmiPolicy.clearRegistration(this);
                    redirectToWelcome();
                    return;
                }
                if (result == EmiServer.CustomerPresence.PRESENT
                        && EmiPolicy.awaitingCustomerConfirmation(this)) {
                    EmiPolicy.confirmCustomer(this);
                }
                showProfile();
            });
        }, "EMILock-CustomerCheck").start();
    }

    private void loadProfileData() {
        String customerName = EmiPolicy.getProfileCustomerName(this);
        String productName = EmiPolicy.getProfileProductName(this);
        String mrp = EmiPolicy.getProfileMrp(this);
        String interestRate = EmiPolicy.getProfileInterestRate(this);
        String totalAmountStr = EmiPolicy.getProfileTotalAmount(this);
        String tenureStr = EmiPolicy.getProfileTenure(this);
        String startDateStr = EmiPolicy.getProfileStartDate(this);
        String endDateStr = EmiPolicy.getProfileEndDate(this);
        String deviceName = EmiPolicy.getProfileDeviceName(this);
        String imei = EmiPolicy.getProfileImei(this);
        String phone = EmiPolicy.getProfilePhoneNumber(this);

        ((TextView) findViewById(R.id.tvProfCustomerName)).setText(empty(customerName) ? getString(R.string.details_unavailable) : customerName);
        ((TextView) findViewById(R.id.tvProfProductName)).setText(empty(productName) ? getString(R.string.details_unavailable) : productName);
        ((TextView) findViewById(R.id.tvProfMrp)).setText(empty(mrp) ? getString(R.string.details_unavailable) : formatAmount(mrp));
        ((TextView) findViewById(R.id.tvProfInterestRate)).setText(empty(interestRate) ? getString(R.string.details_unavailable) : interestRate + "%");
        ((TextView) findViewById(R.id.tvProfTotalAmount)).setText(empty(totalAmountStr) ? getString(R.string.details_unavailable) : formatAmount(totalAmountStr));
        ((TextView) findViewById(R.id.tvProfTenure)).setText(empty(tenureStr) ? getString(R.string.details_unavailable) : tenureStr + (tenureStr.toLowerCase(Locale.ROOT).contains("month") ? "" : " Months"));
        ((TextView) findViewById(R.id.tvProfStartDate)).setText(empty(startDateStr) ? getString(R.string.details_unavailable) : startDateStr);
        ((TextView) findViewById(R.id.tvProfEndDate)).setText(empty(endDateStr) ? getString(R.string.details_unavailable) : endDateStr);
        ((TextView) findViewById(R.id.tvProfDeviceName)).setText(empty(deviceName) ? getString(R.string.details_unavailable) : deviceName);
        ((TextView) findViewById(R.id.tvProfImei)).setText(empty(imei) ? getString(R.string.details_unavailable) : imei);
        ((TextView) findViewById(R.id.tvProfPhone)).setText(empty(phone) ? getString(R.string.details_unavailable) : phone);
    }

    private void loadEmiSchedule() {
        TableLayout table = findViewById(R.id.tableEmiSchedule);
        TextView summary = findViewById(R.id.tvEmiScheduleSummary);
        TextView emptyMessage = findViewById(R.id.tvEmiScheduleEmpty);
        TextView paymentOrderWarning = findViewById(R.id.tvEmiPaymentOrderWarning);
        TextView nextDueEmi = findViewById(R.id.tvNextDueEmi);
        paymentOrderWarning.setVisibility(View.GONE);
        nextDueEmi.setVisibility(View.GONE);
        table.removeAllViews();

        String scheduleJson = EmiPolicy.ensureEmiScheduleGenerated(this);
        if (empty(scheduleJson)) {
            table.setVisibility(View.GONE);
            summary.setVisibility(View.GONE);
            emptyMessage.setVisibility(View.VISIBLE);
            return;
        }

        try {
            JSONArray emis = new JSONArray(scheduleJson);
            if (emis.length() == 0) {
                table.setVisibility(View.GONE);
                summary.setVisibility(View.GONE);
                emptyMessage.setVisibility(View.VISIBLE);
                return;
            }

            table.setVisibility(View.VISIBLE);
            summary.setVisibility(View.VISIBLE);
            emptyMessage.setVisibility(View.GONE);

            TableRow header = new TableRow(this);
            addCell(header, getString(R.string.emi_column_number), true);
            addCell(header, getString(R.string.emi_column_amount), true);
            addCell(header, getString(R.string.emi_column_status), true);
            addCell(header, getString(R.string.emi_column_due_date), true);
            addCell(header, getString(R.string.emi_column_pending), true);
            addCell(header, getString(R.string.emi_column_paid), true);
            table.addView(header);

            int completed = 0;
            Date nextDueDate = null;
            String nextDueEmiNumber = "";
            for (int i = 0; i < emis.length(); i++) {
                JSONObject emi = emis.optJSONObject(i);
                if (emi == null) continue;

                String emiNo = optStringFlexible(emi, String.valueOf(i + 1), "emi_no", "emi_number", "installment_no", "no", "id");
                String dueDate = optStringFlexible(emi, "—", "due_date", "dueDate", "date", "payment_date", "emi_date");
                String emiAmountRaw = optStringFlexible(emi, "—", "emi_amount", "emiAmount", "amount", "installment_amount");
                String paidAmountRaw = optStringFlexible(emi, "", "paid_amount", "paidAmount", "paid", "amount_paid");
                String pendingAmountRaw = optStringFlexible(emi, "", "pending_amount", "pendingAmount", "pending", "balance", "remaining_amount");
                String status = emiStatus(emi);
                boolean isPaid = isPaidStatus(status);
                if (isPaid) {
                    completed++;
                } else if (isUnpaidEmi(status, pendingAmountRaw)) {
                    Date due = parseDueDate(dueDate);
                    if (due != null && (nextDueDate == null || due.before(nextDueDate))) {
                        nextDueDate = due;
                        nextDueEmiNumber = emiNo;
                    }
                }

                if (empty(paidAmountRaw)) {
                    paidAmountRaw = isPaid ? emiAmountRaw : "0.00";
                }
                if (empty(pendingAmountRaw)) {
                    pendingAmountRaw = isPaid ? "0.00" : emiAmountRaw;
                }

                TableRow row = new TableRow(this);
                addCell(row, emiNo, false);
                addCell(row, formatAmount(emiAmountRaw), false);
                addCellStatus(row, empty(status) ? "pending" : status, isPaid);
                addCell(row, dueDate, false);
                addCell(row, formatAmount(pendingAmountRaw), false);
                addCell(row, formatAmount(paidAmountRaw), false);
                table.addView(row);
            }

            summary.setText(getString(R.string.emi_schedule_summary,
                    completed, emis.length(), emis.length() - completed));

            if (EmiPolicy.hasServerSchedule(this) && hasOutOfOrderPayment(emis)) {
                paymentOrderWarning.setVisibility(View.VISIBLE);
            }

            if (nextDueDate != null) {
                String date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(nextDueDate);
                nextDueEmi.setText(getString(R.string.profile_next_due_emi, nextDueEmiNumber, date));
                nextDueEmi.setVisibility(View.VISIBLE);
            }

            updateStatusBadgeCard(completed, emis.length());

        } catch (JSONException e) {
            table.setVisibility(View.GONE);
            summary.setVisibility(View.GONE);
            emptyMessage.setVisibility(View.VISIBLE);
        }
    }

    private boolean hasOutOfOrderPayment(JSONArray emis) {
        long earliestUnpaidNumber = Long.MAX_VALUE;
        long latestPaidNumber = Long.MIN_VALUE;
        long earliestUnpaidDate = Long.MAX_VALUE;
        long latestPaidDate = Long.MIN_VALUE;
        long earliestUnnumberedUnpaidDate = Long.MAX_VALUE;
        long latestUnnumberedPaidDate = Long.MIN_VALUE;

        for (int i = 0; i < emis.length(); i++) {
            JSONObject emi = emis.optJSONObject(i);
            if (emi == null) continue;

            String status = emiStatus(emi);
            boolean paid = isPaidStatus(status);
            if (!paid && !isOutstandingStatus(status)) continue;

            int number = installmentNumber(emi);
            Date dueDate = parseDueDate(optStringFlexible(emi, "",
                    "due_date", "dueDate", "date", "payment_date", "emi_date"));

            if (paid) {
                if (number > 0) latestPaidNumber = Math.max(latestPaidNumber, number);
                if (dueDate != null) {
                    latestPaidDate = Math.max(latestPaidDate, dueDate.getTime());
                    if (number == 0) {
                        latestUnnumberedPaidDate = Math.max(latestUnnumberedPaidDate, dueDate.getTime());
                    }
                }
            } else {
                if (number > 0) earliestUnpaidNumber = Math.min(earliestUnpaidNumber, number);
                if (dueDate != null) {
                    earliestUnpaidDate = Math.min(earliestUnpaidDate, dueDate.getTime());
                    if (number == 0) {
                        earliestUnnumberedUnpaidDate = Math.min(earliestUnnumberedUnpaidDate, dueDate.getTime());
                    }
                }
            }
        }

        // Use dates only for comparisons where at least one installment has no number.
        return earliestUnpaidNumber < latestPaidNumber
                || earliestUnnumberedUnpaidDate < latestPaidDate
                || earliestUnpaidDate < latestUnnumberedPaidDate;
    }

    private int installmentNumber(JSONObject emi) {
        String number = optStringFlexible(emi, "", "emi_no", "emi_number", "installment_no", "no");
        try {
            return Math.max(0, Integer.parseInt(number));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static Date parseDueDate(String value) {
        if (value.isEmpty()) return null;
        // Some server responses include a timestamp after the calendar due date.
        boolean hasIsoTimestamp = value.length() > 10
                && (value.charAt(10) == 'T' || value.charAt(10) == ' ')
                && value.charAt(4) == '-' && value.charAt(7) == '-';
        String dateText = hasIsoTimestamp ? value.substring(0, 10) : value;
        for (String pattern : new String[]{"yyyy-MM-dd", "dd/MM/yyyy", "dd-MM-yyyy",
                "yyyy/MM/dd", "dd MMM yyyy", "MMM dd, yyyy"}) {
            SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
            format.setLenient(false);
            ParsePosition position = new ParsePosition(0);
            Date date = format.parse(dateText, position);
            if (date != null && position.getIndex() == dateText.length()) return date;
        }
        return null;
    }

    private String emiStatus(JSONObject emi) {
        return optStringFlexible(emi, "", "status", "state", "payment_status", "emi_status");
    }

    private static boolean isPaidStatus(String status) {
        switch (status.toLowerCase(Locale.ROOT)) {
            case "paid":
            case "complete":
            case "completed":
                return true;
            default:
                return false;
        }
    }

    private boolean isUnpaidEmi(String status, String pendingAmount) {
        if ("cancelled".equalsIgnoreCase(status) || "canceled".equalsIgnoreCase(status)) return false;

        BigDecimal balance = EmiGracePeriod.parseAmount(pendingAmount);
        return balance != null ? balance.signum() > 0 : empty(status) || isOutstandingStatus(status);
    }

    private static boolean isOutstandingStatus(String status) {
        switch (status.toLowerCase(Locale.ROOT)) {
            case "pending":
            case "unpaid":
            case "overdue":
            case "late":
            case "due":
            case "partial":
            case "partially_paid":
                return true;
            default:
                return false;
        }
    }

    private String optStringFlexible(JSONObject obj, String defaultValue, String... keys) {
        if (obj == null) return defaultValue;
        for (String key : keys) {
            if (obj.has(key)) {
                String val = obj.optString(key, "").trim();
                if (!val.isEmpty() && !"null".equalsIgnoreCase(val)) {
                    return val;
                }
            }
        }
        return defaultValue;
    }

    private String formatAmount(String raw) {
        if (empty(raw) || "—".equals(raw)) return "—";
        String clean = raw.trim();
        if (clean.startsWith("₹")) return clean;
        return "₹ " + clean;
    }

    private void addCell(TableRow row, String text, boolean isHeader) {
        TextView cell = new TextView(this);
        cell.setText(text);
        cell.setTextSize(isHeader ? 12 : 13);
        cell.setTextColor(getColor(isHeader
                ? R.color.emiguard_primary : R.color.emiguard_text_secondary));
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (isHeader) cell.setTypeface(null, android.graphics.Typeface.BOLD);
        addGridCell(row, cell, isHeader);
    }

    private void addCellStatus(TableRow row, String statusText, boolean isPaid) {
        TextView cell = new TextView(this);
        cell.setText(statusText.toUpperCase(Locale.ROOT));
        cell.setTextSize(12);
        cell.setTypeface(null, android.graphics.Typeface.BOLD);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setPadding(dp(12), dp(10), dp(12), dp(10));

        if (isPaid) {
            cell.setTextColor(getColor(R.color.emiguard_primary));
        } else if ("overdue".equalsIgnoreCase(statusText) || "late".equalsIgnoreCase(statusText)) {
            cell.setTextColor(getColor(android.R.color.holo_red_dark));
        } else {
            cell.setTextColor(getColor(R.color.emiguard_text_secondary));
        }

        addGridCell(row, cell, false);
    }

    private void addGridCell(TableRow row, TextView cell, boolean isHeader) {
        cell.setBackgroundColor(getColor(isHeader
                ? R.color.emiguard_surface_muted : R.color.emiguard_surface_card));
        TableRow.LayoutParams params = new TableRow.LayoutParams(
                TableRow.LayoutParams.WRAP_CONTENT, TableRow.LayoutParams.MATCH_PARENT);
        int gridLine = dp(1);
        params.setMarginEnd(gridLine);
        params.bottomMargin = gridLine;
        row.addView(cell, params);
    }

    private void updateStatusBadgeCard(int completed, int total) {
        TextView tvBadge = findViewById(R.id.tvEmiStatusBadge);
        TextView tvSubtitle = findViewById(R.id.tvEmiStatusSubtitle);
        if (tvBadge == null || tvSubtitle == null) return;

        if (EmiPolicy.isLoanFullyPaid(this) && EmiPolicy.isReleased(this)) {
            tvBadge.setText(R.string.emi_status_completed);
            tvSubtitle.setText(R.string.congratulations_completed);
        } else {
            tvBadge.setText(R.string.emi_status_active);
            int remaining = total - completed;
            if (remaining > 0) {
                tvSubtitle.setText(getString(R.string.emis_remaining_subtitle, remaining));
            } else {
                tvSubtitle.setText(R.string.secured_by_recovery_guard);
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private boolean empty(String value) {
        return value == null || value.trim().isEmpty();
    }
}