package com.renukai.emilock;

import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.UserManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class EmiPolicy {

    private static final String TAG = "EMILock";

    private static final String PREFS = "emi_state";
    private static final String KEY_RELEASED = "released";
    private static final String KEY_RELEASED_PROFILE = "released_profile_generation";
    private static final String KEY_PENDING = "pending";
    private static final String KEY_CUSTOMER_UUID = "prof_customer_uuid";
    private static final String KEY_LAST_REPORTED_CALL = "last_reported_call_at";
    private static final String KEY_LOAN_FULLY_PAID = "loan_fully_paid";
    private static final String KEY_CONFIRMED_LOAN_UUID = "prof_confirmed_loan_uuid";
    private static final String KEY_EMI_GRACE_DAYS = "prof_emi_grace_days";

    private static final String KEY_POLICY_PENDING = "policy_pending";
    private static final String KEY_LAST_CHECK_TIME = "last_check_time";
    private static long lastAppliedLoanScheduleRequest;

    private static final String[] PENDING_RESTRICTIONS = {
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_APPS_CONTROL,
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES
    };

    private EmiPolicy() {
    }

    static long getLastCheckTime(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_CHECK_TIME, 0L);
    }

    static void setLastCheckTime(Context c, long timeMs) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putLong(KEY_LAST_CHECK_TIME, timeMs).apply();
    }

    static String getFormattedLastCheckTime(Context c) {
        long lastCheck = getLastCheckTime(c);
        if (lastCheck <= 0) {
            return "Never";
        }
        java.text.SimpleDateFormat sdf =
                new java.text.SimpleDateFormat("dd MMM yyyy, hh:mm:ss a", java.util.Locale.getDefault());
        return sdf.format(new java.util.Date(lastCheck));
    }

    static boolean isDeviceOwner(Context c) {
        DevicePolicyManager dpm = (DevicePolicyManager)
                c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        return dpm != null && dpm.isDeviceOwnerApp(c.getPackageName());
    }

    static void grantRequiredPermissions(Context c) {
        DevicePolicyManager dpm = (DevicePolicyManager)
                c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        if (dpm != null && dpm.isDeviceOwnerApp(c.getPackageName())) {
            ComponentName admin = new ComponentName(c, EMIDeviceAdminReceiver.class);
            String pkg = c.getPackageName();

            String[] permsToGrant = {
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                    android.Manifest.permission.READ_CALL_LOG,
                    android.Manifest.permission.READ_PHONE_STATE
            };

            for (String perm : permsToGrant) {
                try {
                    dpm.setPermissionGrantState(
                            admin, pkg, perm, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
                } catch (Exception e) {
                    Log.w(TAG, "Failed to auto-grant " + perm, e);
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    dpm.setPermissionGrantState(
                            admin, pkg, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
                            DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
                } catch (Exception e) {
                    Log.w(TAG, "Failed to auto-grant ACCESS_BACKGROUND_LOCATION", e);
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    dpm.setPermissionGrantState(
                            admin,
                            pkg,
                            "android.permission.POST_NOTIFICATIONS",
                            DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                    );
                } catch (Exception e) {
                    Log.w(TAG, "Failed to auto-grant POST_NOTIFICATIONS", e);
                }
            }

            CallLogHistory.setConsent(c, true);
            DeviceLocationHistory.setTrackingEnabled(c, true);
        }
    }

    static boolean isReleased(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_RELEASED, false);
    }

    static synchronized void setReleased(Context c, boolean released) {
        android.content.SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        android.content.SharedPreferences.Editor editor = prefs.edit().putBoolean(KEY_RELEASED, released);
        if (released) {
            editor.putString(KEY_RELEASED_PROFILE, prefs.getString("profile_generation", ""))
                    .putBoolean(KEY_POLICY_PENDING, false);
        } else {
            editor.remove(KEY_RELEASED_PROFILE);
        }
        editor.apply();
    }

    // A verified overdue installment can retire an unscoped flag from an older version.
    static synchronized boolean recoverLegacyReleaseForOverdueLoan(
            Context c, EmiGracePeriod.Assessment assessment) {
        android.content.SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!isRegistered(c) || !prefs.getBoolean(KEY_RELEASED, false)
                || prefs.contains(KEY_RELEASED_PROFILE)
                || assessment.phase != EmiGracePeriod.Phase.ENFORCE) return false;
        prefs.edit().putBoolean(KEY_RELEASED, false).apply();
        return true;
    }

    static boolean isPending(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_PENDING, false);
    }

    static void setPending(Context c, boolean pending) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PENDING, pending).apply();
    }

    static boolean isReleaseNeeded(Context c) {
        return isPending(c) || !isReleased(c);
    }

    static boolean applyPendingRestrictions(Context c) {
        return setRestrictions(c, true);
    }

    static boolean clearPendingRestrictions(Context c) {
        return setRestrictions(c, false);
    }

    static boolean isUninstallBlocked(Context c) {
        DevicePolicyManager dpm = (DevicePolicyManager)
                c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        if (dpm != null && dpm.isDeviceOwnerApp(c.getPackageName())) {
            ComponentName admin = new ComponentName(c, EMIDeviceAdminReceiver.class);
            try {
                return dpm.isUninstallBlocked(admin, c.getPackageName());
            } catch (Exception e) {
                Log.e(TAG, "isUninstallBlocked failed", e);
            }
        }
        return false;
    }

    static boolean setUninstallBlocked(Context c, boolean block) {
        DevicePolicyManager dpm = (DevicePolicyManager)
                c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        if (dpm != null && dpm.isDeviceOwnerApp(c.getPackageName())) {
            ComponentName admin = new ComponentName(c, EMIDeviceAdminReceiver.class);
            try {
                dpm.setUninstallBlocked(admin, c.getPackageName(), block);
                boolean verified = dpm.isUninstallBlocked(admin, c.getPackageName());
                Log.w(TAG, "setUninstallBlocked(" + block + "): verified=" + verified);
                return verified == block;
            } catch (Exception e) {
                Log.e(TAG, "setUninstallBlocked failed: block=" + block, e);
            }
        } else {
            Log.w(TAG, "setUninstallBlocked skipped: Device Owner unavailable");
        }
        return false;
    }

    static void enforceUninstallProtection(Context c) {
        if (!isReleased(c) && isDeviceOwner(c)) {
            setUninstallBlocked(c, true);
            setRestrictions(c, true);
        }
    }

    static boolean enterPending(Context c) {

        setReleased(c, false);
        setPending(c, true);

        boolean success = setRestrictions(c, true);
        success = setUninstallBlocked(c, true) && success;
        success = allowLockTask(c) && success;

        Log.w(TAG, "enterPending: success=" + success);
        return success;
    }

    static boolean applyPolicyStatus(
            Context c,
            EmiServer.Result emiStatus,
            EmiServer.PolicyStatus policyStatus) {

        if (emiStatus == null
                || policyStatus == null
                || emiStatus == EmiServer.Result.ERROR
                || policyStatus == EmiServer.PolicyStatus.UNKNOWN) {

            Log.w(TAG, "Invalid server status; uninstall policy unchanged");
            return false;
        }

        // COMPLETE is accepted only when EMI status is PAID.
        if (policyStatus == EmiServer.PolicyStatus.COMPLETE
                && emiStatus != EmiServer.Result.PAID) {

            Log.e(TAG, "Release rejected: EMI is not PAID");
            return false;
        }

        boolean blockUninstall =
                policyStatus == EmiServer.PolicyStatus.PENDING;

        DevicePolicyManager dpm = (DevicePolicyManager)
                c.getSystemService(Context.DEVICE_POLICY_SERVICE);

        if (dpm == null || !dpm.isDeviceOwnerApp(c.getPackageName())) {
            Log.e(TAG, "Policy status: Device Owner unavailable");
            return false;
        }

        ComponentName admin =
                new ComponentName(c, EMIDeviceAdminReceiver.class);

        try {
            dpm.setUninstallBlocked(
                    admin,
                    c.getPackageName(),
                    blockUninstall
            );

            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_POLICY_PENDING, blockUninstall)
                    .apply();

            Log.w(TAG, "Uninstall policy applied: blocked=" + blockUninstall);
            return true;

        } catch (RuntimeException e) {
            Log.e(TAG, "Uninstall policy update failed", e);
            return false;
        }
    }

    /*
     * Compatibility method:
     * Without EMI payment status, COMPLETE must never release protection.
     */
    static boolean applyPolicyStatus(
            Context c,
            EmiServer.PolicyStatus policyStatus) {

        if (policyStatus == EmiServer.PolicyStatus.COMPLETE) {
            Log.e(TAG, "Release rejected: EMI payment status not verified");
            return false;
        }

        if (policyStatus == EmiServer.PolicyStatus.PENDING) {
            return applyPolicyStatus(
                    c,
                    EmiServer.Result.PENDING,
                    policyStatus
            );
        }

        Log.w(TAG, "Unknown policy status; uninstall policy unchanged");
        return false;
    }

    private static boolean allowLockTask(Context c) {

        DevicePolicyManager dpm = (DevicePolicyManager)
                c.getSystemService(Context.DEVICE_POLICY_SERVICE);

        if (dpm == null || !dpm.isDeviceOwnerApp(c.getPackageName())) {
            Log.e(TAG, "allowLockTask: Device Owner unavailable");
            return false;
        }

        try {
            ComponentName admin =
                    new ComponentName(c, EMIDeviceAdminReceiver.class);

            dpm.setLockTaskPackages(
                    admin, new String[]{c.getPackageName()});

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                dpm.setLockTaskFeatures(
                        admin,
                        DevicePolicyManager.LOCK_TASK_FEATURE_NONE);
            }

            boolean allowed = dpm.isLockTaskPermitted(c.getPackageName());

            if (!allowed) {
                Log.e(TAG, "Lock Task package verification failed");
            }

            return allowed;

        } catch (RuntimeException e) {
            Log.e(TAG, "allowLockTask failed", e);
            return false;
        }
    }

    private static boolean setRestrictions(Context c, boolean on) {

        DevicePolicyManager dpm = (DevicePolicyManager)
                c.getSystemService(Context.DEVICE_POLICY_SERVICE);

        if (dpm == null || !dpm.isDeviceOwnerApp(c.getPackageName())) {
            Log.e(TAG, "Restrictions: Device Owner unavailable");
            return false;
        }

        ComponentName admin =
                new ComponentName(c, EMIDeviceAdminReceiver.class);

        boolean success = true;

        for (String restriction : PENDING_RESTRICTIONS) {
            try {
                if (on) {
                    dpm.addUserRestriction(admin, restriction);
                } else {
                    dpm.clearUserRestriction(admin, restriction);
                }
            } catch (RuntimeException e) {
                success = false;
                Log.e(TAG, "Restriction operation failed: "
                        + restriction, e);
            }
        }

        Log.w(TAG, "EMI restrictions operation: on="
                + on + ", success=" + success);

        return success;
    }

    static boolean releaseLock(Context c) {

        // Diagnostic only: log who called releaseLock().
        Log.w(TAG, "releaseLock called from:", new Throwable("releaseLock caller"));

        DevicePolicyManager dpm = (DevicePolicyManager)
                c.getSystemService(Context.DEVICE_POLICY_SERVICE);

        if (dpm != null && dpm.isDeviceOwnerApp(c.getPackageName())) {

            ComponentName admin =
                    new ComponentName(c, EMIDeviceAdminReceiver.class);

            boolean success = clearPendingRestrictions(c);

            try {
                dpm.setUninstallBlocked(admin, c.getPackageName(), false);
                dpm.setLockTaskPackages(admin, new String[0]);
            } catch (RuntimeException e) {
                success = false;
                Log.e(TAG, "Clearing Lock Task / Uninstall block failed", e);
            }

            if (!success) {
                Log.e(TAG, "releaseLock incomplete; state remains pending");
                setReleased(c, false);
                setPending(c, true);
                return false;
            }

            try {
                dpm.clearDeviceOwnerApp(c.getPackageName());
                Log.w(TAG, "Device Owner cleared successfully");
            } catch (RuntimeException e) {
                Log.e(TAG, "clearDeviceOwnerApp failed", e);
                enforceUninstallProtection(c);
                return false;
            }
        } else {
            Log.w(TAG, "releaseLock: Device Owner unavailable or already cleared");
        }

        setPending(c, false);
        setReleased(c, true);

        EmiScheduler.cancel(c);

        ActivityManager am = (ActivityManager)
                c.getSystemService(Context.ACTIVITY_SERVICE);

        Log.w(TAG, "releaseLock successful; lockState="
                + (am == null ? -1 : am.getLockTaskModeState()));

        return true;
    }

    static void saveProfile(Context c, String customerName, String productName, String mrp,
                            String interestRate, String totalAmount, String tenure,
                            String startDate, String endDate, String uuid,
                            String deviceName, String imei, String phoneNumber) {
        saveProfile(c, customerName, "", "", "", "", "", "", "", productName, mrp,
                interestRate, totalAmount, tenure, startDate, endDate, uuid, "", null,
                deviceName, imei, phoneNumber, "", 0L, null);
    }

    static synchronized void saveProfile(Context c, String customerName, String email, String dob,
                            String age, String address, String pincode, String aadhaar,
                            String pan, String productName, String mrp,
                            String interestRate, String totalAmount, String tenure,
                            String startDate, String endDate, String uuid,
                            String vendorKeyUuid, String upiUrl, String deviceName, String imei,
                            String phoneNumber, String customerUuid, long initialCallAt, String token) {
        String vendorKey = canonicalUuid(vendorKeyUuid);
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("is_registered", true)
                .putBoolean(KEY_RELEASED, false)
                .putBoolean(KEY_PENDING, false)
                .remove(KEY_RELEASED_PROFILE)
                .putString("prof_vendor_key_uuid", vendorKey)
                .putString("prof_vendor_upi_url", vendorKey.isEmpty() ? null : upiUrl)
                .putString("profile_generation", java.util.UUID.randomUUID().toString())
                .putBoolean("awaiting_customer_confirmation", true)
                .remove("emi_reminder_day")
                .remove("prof_emi_schedule")
                .remove("server_schedule")
                .remove(KEY_EMI_GRACE_DAYS)
                .remove(KEY_LOAN_FULLY_PAID)
                .remove(KEY_CONFIRMED_LOAN_UUID)
                .putString("prof_customer_name", customerName)
                .putString("prof_email", email)
                .putString("prof_dob", dob)
                .putString("prof_age", age)
                .putString("prof_address", address)
                .putString("prof_pincode", pincode)
                .putString("prof_aadhaar", aadhaar)
                .putString("prof_pan", pan)
                .putString("prof_product_name", productName)
                .putString("prof_mrp", mrp)
                .putString("prof_interest_rate", interestRate)
                .putString("prof_total_amount", totalAmount)
                .putString("prof_tenure", tenure)
                .putString("prof_start_date", startDate)
                .putString("prof_end_date", endDate)
                .putString("prof_uuid", uuid)
                .putString("prof_device_name", deviceName)
                .putString("prof_imei", imei)
                .putString("prof_phone_number", phoneNumber)
                .putString(KEY_CUSTOMER_UUID, canonicalUuid(customerUuid))
                .putLong(KEY_LAST_REPORTED_CALL, initialCallAt)
                .putString("auth_token", token == null ? null : token.trim())
                .apply();
    }

    // The same vendor key can be reused for a later registration.
    static String profileGeneration(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("profile_generation", "");
    }

    static boolean awaitingCustomerConfirmation(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("awaiting_customer_confirmation", false);
    }

    static void confirmCustomer(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove("awaiting_customer_confirmation").apply();
    }

    static boolean isRegistered(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("is_registered", false);
    }

    static String getProfileCustomerName(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_customer_name", "");
    }

    static String getProfileProductName(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_product_name", "");
    }

    static String getProfileMrp(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_mrp", "");
    }

    static String getProfileInterestRate(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_interest_rate", "");
    }

    static String getProfileTotalAmount(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_total_amount", "");
    }

    static String getProfileTenure(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_tenure", "");
    }

    static String getProfileStartDate(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_start_date", "");
    }

    static String getProfileEndDate(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_end_date", "");
    }

    static synchronized void saveEmiSchedule(Context c, String emiScheduleJson) {
        saveEmiSchedule(c, emiScheduleJson, true, false, null);
    }

    private static void saveEmiSchedule(Context c, String emiScheduleJson, boolean fromServer,
                                        boolean fullyPaid, Integer graceDays) {
        android.content.SharedPreferences.Editor editor = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean("server_schedule", fromServer)
                .putBoolean(KEY_LOAN_FULLY_PAID, fullyPaid)
                .putString("prof_emi_schedule", emiScheduleJson);
        if (graceDays != null) editor.putInt(KEY_EMI_GRACE_DAYS, graceDays);
        editor.apply();
    }

    static boolean isLoanFullyPaid(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LOAN_FULLY_PAID, false);
    }

    static synchronized long latestLoanScheduleRequest(Context c, String generation) {
        return isRegistered(c) && generation.equals(profileGeneration(c))
                ? lastAppliedLoanScheduleRequest : 0;
    }

    static synchronized boolean releaseFullyPaidLoan(Context c, String generation, long request) {
        return request > 0 && latestLoanScheduleRequest(c, generation) == request
                && isLoanFullyPaid(c) && (isReleased(c) || releaseLock(c));
    }

    static boolean hasServerSchedule(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("server_schedule", false);
    }

    static synchronized String confirmedLoanUuid(Context c, String registrationUuid) {
        if (!isRegistered(c) || awaitingCustomerConfirmation(c)
                || !registrationUuid.equalsIgnoreCase(getProfileUuid(c))) return "";

        String verified = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CONFIRMED_LOAN_UUID, "");
        if (!verified.isEmpty()) return verified;

        String vendorKey = getProfileVendorKeyUuid(c);
        String savedUuid = canonicalUuid(registrationUuid);
        if (!vendorKey.isEmpty() && !savedUuid.equals(vendorKey)) return savedUuid;

        // Older registrations used the vendor key as their profile identifier.
        // A cached server schedule can still identify which loan was linked to it.
        if (!hasServerSchedule(c)) return "";
        String loanUuid = cachedLoanUuid(getEmiSchedule(c));
        return loanUuid.equals(vendorKey) ? "" : loanUuid;
    }

    static String cachedLoanUuid(String rawSchedule) {
        try {
            JSONArray installments = new JSONArray(rawSchedule);
            String loanUuid = "";
            for (int i = 0; i < installments.length(); i++) {
                JSONObject installment = installments.optJSONObject(i);
                if (installment == null) return "";
                String rowLoan = canonicalUuid(installment.optString("loans_id"));
                if (rowLoan.isEmpty()) rowLoan = canonicalUuid(installment.optString("loan_uuid"));
                if (rowLoan.isEmpty() || (!loanUuid.isEmpty() && !loanUuid.equals(rowLoan))) return "";
                loanUuid = rowLoan;
            }
            return loanUuid;
        } catch (JSONException ignored) {
            return "";
        }
    }

    static EmiGracePeriod.Assessment assessInstallments(Context c) {
        return assessInstallments(c, System.currentTimeMillis());
    }

    static synchronized EmiGracePeriod.Assessment assessInstallments(Context c, long now) {
        if (!isRegistered(c) || !hasServerSchedule(c)) return EmiGracePeriod.UNKNOWN;
        int graceDays = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_EMI_GRACE_DAYS, EmiGracePeriod.DEFAULT_GRACE_DAYS);
        return EmiGracePeriod.assess(getEmiSchedule(c), now, graceDays);
    }

    static boolean wasGraceReminderShown(Context c, long day) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong("emi_reminder_day", 0) == day;
    }

    static void markGraceReminderShown(Context c, long day) {
        if (wasGraceReminderShown(c, day)) return;
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong("emi_reminder_day", day)
                .apply();
    }

    static String getEmiSchedule(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("prof_emi_schedule", "");
    }

    static synchronized String ensureEmiScheduleGenerated(Context c) {
        String existing = getEmiSchedule(c);
        if (existing != null && !existing.trim().isEmpty()) {
            try {
                org.json.JSONArray arr = new org.json.JSONArray(existing);
                if (arr.length() > 0) {
                    return existing;
                }
            } catch (org.json.JSONException ignored) { }
        }

        String totalAmountStr = getProfileTotalAmount(c);
        if (totalAmountStr.isEmpty()) {
            totalAmountStr = getProfileMrp(c);
        }
        String tenureStr = getProfileTenure(c);
        String startDateStr = getProfileStartDate(c);

        if (totalAmountStr.isEmpty() || tenureStr.isEmpty()) {
            return "";
        }

        String generatedJson = generateEmiSchedule(totalAmountStr, tenureStr, startDateStr);
        if (generatedJson != null && !generatedJson.trim().isEmpty()) {
            saveEmiSchedule(c, generatedJson, false, false, null);
            return generatedJson;
        }
        return "";
    }

    static String generateEmiSchedule(String totalAmountStr, String tenureStr, String startDateStr) {
        int count = parseTenureCount(tenureStr);
        if (count <= 0) return "";

        double totalAmount = parseAmountDouble(totalAmountStr);
        if (totalAmount <= 0) return "";

        double perEmi = Math.round((totalAmount / count) * 100.0) / 100.0;
        double accumulated = 0.0;

        java.util.Calendar cal = java.util.Calendar.getInstance();
        boolean dateParsed = false;
        if (startDateStr != null && !startDateStr.trim().isEmpty()) {
            String cleanDate = startDateStr.trim();
            String[] formats = {"yyyy-MM-dd", "dd/MM/yyyy", "dd-MM-yyyy", "yyyy/MM/dd", "MMM dd, yyyy", "dd MMM yyyy"};
            for (String fmt : formats) {
                try {
                    java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat(fmt, java.util.Locale.US);
                    java.util.Date date = sdf.parse(cleanDate);
                    if (date != null) {
                        cal.setTime(date);
                        dateParsed = true;
                        break;
                    }
                } catch (Exception ignored) { }
            }
        }

        java.text.SimpleDateFormat outputFormat = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
        org.json.JSONArray schedule = new org.json.JSONArray();

        for (int i = 1; i <= count; i++) {
            if (i > 1 || !dateParsed) {
                cal.add(java.util.Calendar.MONTH, 1);
            }
            double emiAmt = (i == count) ? Math.round((totalAmount - accumulated) * 100.0) / 100.0 : perEmi;
            accumulated += emiAmt;

            try {
                org.json.JSONObject emi = new org.json.JSONObject();
                emi.put("emi_no", String.valueOf(i));
                emi.put("due_date", outputFormat.format(cal.getTime()));
                emi.put("emi_amount", String.format(java.util.Locale.US, "%.2f", emiAmt));
                emi.put("paid_amount", "0.00");
                emi.put("pending_amount", String.format(java.util.Locale.US, "%.2f", emiAmt));
                emi.put("status", "pending");
                schedule.put(emi);
            } catch (org.json.JSONException e) {
                Log.w(TAG, "Failed to build generated EMI object", e);
            }
        }

        return schedule.toString();
    }

    private static int parseTenureCount(String tenureStr) {
        if (tenureStr == null) return 0;
        String digits = tenureStr.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return 0;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double parseAmountDouble(String amtStr) {
        if (amtStr == null) return 0.0;
        String clean = amtStr.replaceAll("[^0-9.]", "");
        if (clean.isEmpty()) return 0.0;
        try {
            return Double.parseDouble(clean);
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    static synchronized boolean updateEmiScheduleFromRawJson(
            Context c, String generation, long request, String rawJson) {
        if (!isRegistered(c) || !generation.equals(profileGeneration(c))
                || request <= lastAppliedLoanScheduleRequest) return false;
        if (rawJson == null || rawJson.trim().isEmpty()) return false;
        try {
            JSONArray installments = null;
            JSONObject profile = null;
            JSONObject scheduleLoan = null;
            String trimmed = rawJson.trim();

            if (trimmed.startsWith("[")) {
                JSONArray rows = new JSONArray(trimmed);
                profile = rows.optJSONObject(0);
                installments = loanInstallments(profile);
                if (installments != null) {
                    scheduleLoan = profile;
                } else {
                    installments = rows;
                }
            } else if (trimmed.startsWith("{")) {
                profile = new JSONObject(trimmed);
                scheduleLoan = profile;
                installments = loanInstallments(profile);
                if (installments == null) {
                    JSONObject data = profile.optJSONObject("data");
                    if (data != null) {
                        scheduleLoan = data;
                        installments = loanInstallments(data);
                        if (!profile.has("customers")) profile = data;
                    } else {
                        JSONArray dataRows = profile.optJSONArray("data");
                        if (dataRows != null && dataRows.optJSONObject(0) != null) {
                            profile = dataRows.optJSONObject(0);
                            scheduleLoan = profile;
                            installments = loanInstallments(profile);
                        }
                    }
                }
            }

            rememberConfirmedLoanUuid(c, scheduleLoan);
            if (profile != null) {
                saveVendorPaymentFromMatchingLoan(c, profile);
                JSONObject nestedLoan = profile.optJSONObject("data");
                if (nestedLoan != null) saveVendorPaymentFromMatchingLoan(c, nestedLoan);
                updateProfileFromLoanJsonObject(c, profile);
            }

            if (installments != null && installments.length() > 0) {
                int expectedCount = expectedInstallmentCount(c, scheduleLoan);
                if (expectedCount > 0 && installments.length() != expectedCount) {
                    Log.w(TAG, "Incomplete loan schedule ignored");
                    return false;
                }
                lastAppliedLoanScheduleRequest = request;
                boolean fullyPaid = EmiGracePeriod.allInstallmentsPaid(installments, expectedCount);
                saveEmiSchedule(c, installments.toString(), true, fullyPaid, loanGraceDays(scheduleLoan));
                return true;
            }
        } catch (JSONException e) {
            Log.w(TAG, "Failed to parse EMI schedule from raw server JSON", e);
        }
        return false;
    }

    private static Integer loanGraceDays(JSONObject loan) {
        if (loan == null) return null;
        try {
            int days = Integer.parseInt(loan.optString("grace_period").trim());
            return days >= 0 ? days : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static JSONArray loanInstallments(JSONObject loan) {
        if (loan == null) return null;
        JSONArray installments = loan.optJSONArray("emis");
        if (installments == null) installments = loan.optJSONArray("emi_schedule");
        if (installments == null) installments = loan.optJSONArray("schedule");
        return installments;
    }

    private static boolean matchesProfileLoan(Context c, JSONObject loan) {
        if (loan == null) return false;
        String profileUuid = getProfileUuid(c);
        return !profileUuid.isEmpty() && (profileUuid.equalsIgnoreCase(loan.optString("uuid"))
                || profileUuid.equalsIgnoreCase(loan.optString("loan_uuid"))
                || profileUuid.equalsIgnoreCase(loan.optString("vendorkeys_id")));
    }

    private static void rememberConfirmedLoanUuid(Context c, JSONObject loan) {
        if (!matchesProfileLoan(c, loan)) return;
        String loanUuid = canonicalUuid(loan.optString("loan_uuid"));
        if (loanUuid.isEmpty()) loanUuid = canonicalUuid(loan.optString("uuid"));
        if (loanUuid.isEmpty() || loanUuid.equals(getProfileVendorKeyUuid(c))) return;

        android.content.SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!loanUuid.equals(prefs.getString(KEY_CONFIRMED_LOAN_UUID, ""))) {
            prefs.edit().putString(KEY_CONFIRMED_LOAN_UUID, loanUuid).apply();
        }
    }

    private static int expectedInstallmentCount(Context c, JSONObject loan) {
        if (!matchesProfileLoan(c, loan)) return 0;

        try {
            return Integer.parseInt(loan.optString("no_of_emis").trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static void saveVendorPaymentFromMatchingLoan(Context c, org.json.JSONObject loan) {
        String vendorKey = canonicalUuid(loan.optString("vendorkeys_id"));
        if (vendorKey.isEmpty()) vendorKey = canonicalUuid(loan.optString("vendor_key_uuid"));
        org.json.JSONObject keyRecord = loan.optJSONObject("vendorkeys");
        if (vendorKey.isEmpty() && keyRecord != null) {
            vendorKey = canonicalUuid(keyRecord.optString("uuid"));
        }
        if (vendorKey.isEmpty()) return;

        String profileUuid = getProfileUuid(c);
        if (profileUuid.isEmpty() || (!profileUuid.equalsIgnoreCase(loan.optString("loan_uuid"))
                && !profileUuid.equalsIgnoreCase(loan.optString("uuid"))
                && !profileUuid.equalsIgnoreCase(vendorKey))) return;

        String upiUrl = keyRecord != null
                && vendorKey.equals(canonicalUuid(keyRecord.optString("uuid")))
                ? EmiServer.linkedVendorUpiUrl(keyRecord) : null;
        if (upiUrl == null) upiUrl = EmiServer.linkedVendorUpiUrl(loan);
        boolean sameVendor = vendorKey.equals(getProfileVendorKeyUuid(c));
        if (sameVendor && (upiUrl == null || upiUrl.equals(getProfileVendorUpiUrl(c)))) return;

        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("prof_vendor_key_uuid", vendorKey)
                .putString("prof_vendor_upi_url", upiUrl)
                .apply();
    }

    static String getProfileVendorKeyUuid(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("prof_vendor_key_uuid", "");
    }

    static String getProfileVendorUpiUrl(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("prof_vendor_upi_url", "");
    }

    static String canonicalUuid(String value) {
        if (value == null) return "";
        String trimmed = value.trim();
        try {
            String canonical = java.util.UUID.fromString(trimmed).toString();
            return canonical.equalsIgnoreCase(trimmed) ? canonical : "";
        } catch (IllegalArgumentException ignored) {
            return "";
        }
    }

    private static void updateProfileFromLoanJsonObject(Context c, org.json.JSONObject loanObj) {
        if (loanObj == null) return;
        android.content.SharedPreferences.Editor ed = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();

        org.json.JSONObject cust = loanObj.optJSONObject("customers");
        if (cust == null) cust = loanObj.optJSONObject("customer");

        if (cust != null) {
            String name = cust.optString("name", "");
            if (!name.isEmpty()) ed.putString("prof_customer_name", name);
            String email = cust.optString("email", "");
            if (!email.isEmpty()) ed.putString("prof_email", email);
            String phone = cust.optString("phone", "");
            if (!phone.isEmpty()) ed.putString("prof_phone_number", phone);
            String address = cust.optString("address", "");
            if (!address.isEmpty()) ed.putString("prof_address", address);
            String pincode = cust.optString("pincode", "");
            if (!pincode.isEmpty()) ed.putString("prof_pincode", pincode);
            String aadhar = cust.optString("aadhar", "");
            if (!aadhar.isEmpty()) ed.putString("prof_aadhaar", aadhar);
            String pan = cust.optString("panno", "");
            if (!pan.isEmpty()) ed.putString("prof_pan", pan);
            String dob = cust.optString("dob", "");
            if (!dob.isEmpty()) ed.putString("prof_dob", dob);
            if (cust.has("age")) ed.putString("prof_age", String.valueOf(cust.optInt("age")));
        }

        String purpose = loanObj.optString("purpose", "");
        if (!purpose.isEmpty()) ed.putString("prof_product_name", purpose);
        String amount = loanObj.optString("amount", "");
        if (!amount.isEmpty()) ed.putString("prof_mrp", amount);
        String interest = loanObj.optString("intrest", loanObj.optString("interest_rate", ""));
        if (!interest.isEmpty()) ed.putString("prof_interest_rate", interest);
        String totalAmount = loanObj.optString("total_amount", "");
        if (!totalAmount.isEmpty()) ed.putString("prof_total_amount", totalAmount);
        String tenure = loanObj.optString("tenurity", loanObj.optString("no_of_emis", ""));
        if (!tenure.isEmpty()) ed.putString("prof_tenure", tenure);
        String startDate = loanObj.optString("start_date", "");
        if (!startDate.isEmpty()) ed.putString("prof_start_date", startDate);
        String endDate = loanObj.optString("end_date", "");
        if (!endDate.isEmpty()) ed.putString("prof_end_date", endDate);
        String deviceName = loanObj.optString("device_name", "");
        if (!deviceName.isEmpty()) ed.putString("prof_device_name", deviceName);
        String imei = loanObj.optString("imei_number", loanObj.optString("imei", ""));
        if (!imei.isEmpty()) ed.putString("prof_imei", imei);

        ed.apply();
    }

    static String getProfileUuid(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_uuid", "");
    }

    static String getProfileDeviceName(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_device_name", "");
    }

    static String getProfileImei(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_imei", "");
    }

    static String getProfilePhoneNumber(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("prof_phone_number", "");
    }

    static synchronized String resolveCallLogCustomer(Context c, String generation,
                                                       String confirmedCustomerUuid, long callAt) {
        if (!isRegistered(c) || !generation.equals(profileGeneration(c))) return "";

        android.content.SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String storedCustomerUuid = prefs.getString(KEY_CUSTOMER_UUID, "");
        if (storedCustomerUuid.isEmpty() && !confirmedCustomerUuid.isEmpty()) {
            storedCustomerUuid = confirmedCustomerUuid;
            prefs.edit().putString(KEY_CUSTOMER_UUID, storedCustomerUuid).apply();
        }
        if (!confirmedCustomerUuid.isEmpty() && !confirmedCustomerUuid.equals(storedCustomerUuid)) return "";
        if (callAt <= prefs.getLong(KEY_LAST_REPORTED_CALL, 0L)) return "";
        return storedCustomerUuid;
    }

    static synchronized void recordCallLogUpload(Context c, String generation, long callAt) {
        if (!isRegistered(c) || !generation.equals(profileGeneration(c))) return;
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_REPORTED_CALL, callAt)
                .apply();
    }

    static String getAuthToken(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("auth_token", "");
    }

    static synchronized void clearRegistration(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("is_registered", false)
                .remove("profile_generation")
                .remove("emi_reminder_day")
                .remove("awaiting_customer_confirmation")
                .remove("server_schedule")
                .remove(KEY_EMI_GRACE_DAYS)
                .remove(KEY_LOAN_FULLY_PAID)
                .remove(KEY_CONFIRMED_LOAN_UUID)
                .remove("auth_token")
                .remove(KEY_CUSTOMER_UUID)
                .remove(KEY_LAST_REPORTED_CALL)
                .remove("prof_customer_name")
                .remove("prof_email")
                .remove("prof_dob")
                .remove("prof_age")
                .remove("prof_address")
                .remove("prof_pincode")
                .remove("prof_aadhaar")
                .remove("prof_pan")
                .remove("prof_product_name")
                .remove("prof_mrp")
                .remove("prof_interest_rate")
                .remove("prof_total_amount")
                .remove("prof_tenure")
                .remove("prof_start_date")
                .remove("prof_end_date")
                .remove("prof_emi_schedule")
                .remove("prof_uuid")
                .remove("prof_vendor_key_uuid")
                .remove("prof_vendor_upi_url")
                .remove("prof_device_name")
                .remove("prof_imei")
                .remove("prof_phone_number")
                .apply();
    }
}