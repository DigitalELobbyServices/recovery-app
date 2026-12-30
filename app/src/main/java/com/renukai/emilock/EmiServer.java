
package com.renukai.emilock;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import javax.net.ssl.HttpsURLConnection;

final class EmiServer {

    enum Result {
        PAID, PENDING, NOT_REGISTERED, ERROR
    }

    enum PolicyStatus {
        PENDING, COMPLETE, UNKNOWN
    }

    static final class Response {
        final Result result;
        final PolicyStatus policyStatus;
        final String message;

        Response(Result result, PolicyStatus policyStatus, String message) {
            this.result = result;
            this.policyStatus = policyStatus;
            this.message = message;
        }
    }

    private static final String CUSTOMER_REGISTRATION_URL =
            "https://www.dev.recovery.renukaigroup.com/api/v1/onboarding/loans";

    private static final String CALL_LOG_URL =
            "https://www.dev.recovery.renukaigroup.com/api/v1/onboarding/calllogs";

    private static final String DEVICE_RELEASE_VALIDATION_URL =
            "https://device-release.invalid/api/v1/device-owner/releases/validate";

    private static final int TIMEOUT_MS = 10000;
    private static final int MAX_CHARS = 8192;

    private EmiServer() {
    }

    static boolean hasDeviceReleaseEndpoint() {
        return !DEVICE_RELEASE_VALIDATION_URL.startsWith("https://device-release.invalid/");
    }

    static boolean authorizeDeviceRelease(Context context, String releaseKey) {
        if (!hasDeviceReleaseEndpoint() || !EmiPolicy.isDeviceOwner(context)
                || releaseKey.isEmpty() || releaseKey.length() > MAX_CHARS) return false;

        // The release key must be a short-lived credential issued for this enrollment by the server.
        // The device ID identifies the target of the request and is not itself a credential.
        String deviceId = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        if (deviceId == null || deviceId.isEmpty()) return false;
        String requestId = UUID.randomUUID().toString();
        HttpsURLConnection connection = null;

        try {
            JSONObject request = new JSONObject();
            request.put("release_key", releaseKey);
            request.put("device_id", deviceId);
            request.put("request_id", requestId);
            byte[] body = request.toString().getBytes(StandardCharsets.UTF_8);

            connection = (HttpsURLConnection) new URL(DEVICE_RELEASE_VALIDATION_URL).openConnection();
            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", "application/json");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream stream = connection.getOutputStream()) {
                stream.write(body);
            }

            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return false;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder response = new StringBuilder();
                char[] buffer = new char[1024];
                int count;
                while ((count = reader.read(buffer)) != -1) {
                    if (response.length() + count > MAX_CHARS) return false;
                    response.append(buffer, 0, count);
                }

                JSONObject approval = new JSONObject(response.toString());
                return Boolean.TRUE.equals(approval.opt("authorized"))
                        && deviceId.equals(approval.opt("device_id"))
                        && requestId.equals(approval.opt("request_id"));
            }
        } catch (Exception e) {
            // Do not log the release key or the server response.
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static boolean uploadCallActivity(JSONObject payload, String token) {
        if (payload == null) {
            return false;
        }

        HttpURLConnection connection = null;

        try {
            connection = (HttpURLConnection)
                    new URL(CALL_LOG_URL).openConnection();

            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Accept", "application/json");
            if (hasValue(token)) {
                connection.setRequestProperty("Authorization",
                        token.startsWith("Bearer ") ? token : "Bearer " + token);
            }
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setDoOutput(true);

            byte[] out = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (java.io.OutputStream os = connection.getOutputStream()) {
                os.write(out);
            }

            int code = connection.getResponseCode();
            Log.i("EMILock", "Call activity upload response code: " + code);

            return code == HttpURLConnection.HTTP_OK
                    || code == HttpURLConnection.HTTP_CREATED
                    || code == HttpURLConnection.HTTP_NO_CONTENT;

        } catch (Exception e) {
            Log.w("EMILock", "uploadCallActivity failed: " + e);
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    static final class RegistrationResult {
        final boolean success;
        final int httpCode;
        final String loanNumber;
        final String loanUuid;
        final String customerUuid;
        final String errorMessage;
        final String emiScheduleJson;
        final String token;

        RegistrationResult(boolean success, int httpCode, String loanNumber,
                           String errorMessage, String emiScheduleJson) {
            this(success, httpCode, loanNumber, errorMessage, emiScheduleJson, null, null, "");
        }

        RegistrationResult(boolean success, int httpCode, String loanNumber,
                           String errorMessage, String emiScheduleJson, String token,
                           String loanUuid, String customerUuid) {
            this.loanUuid = loanUuid;
            this.customerUuid = customerUuid;
            this.success = success;
            this.httpCode = httpCode;
            this.loanNumber = loanNumber;
            this.errorMessage = errorMessage;
            this.emiScheduleJson = emiScheduleJson;
            this.token = token;
        }
    }

    static RegistrationResult uploadRegistration(JSONObject payload) {
        if (payload == null) {
            return new RegistrationResult(false, -1, null, "Missing registration data", null);
        }

        HttpURLConnection connection = null;

        try {
            connection = (HttpURLConnection)
                    new URL(CUSTOMER_REGISTRATION_URL).openConnection();

            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setDoOutput(true);

            Object vendorUuid = payload.opt("vendorkeys_id");
            boolean hasVendorUuid = vendorUuid != null && vendorUuid != JSONObject.NULL
                    && !String.valueOf(vendorUuid).trim().isEmpty();
            Log.i("EMILock", "Loan vendor payload: vendorkeys_id_uuid_present=" + hasVendorUuid);
            byte[] out = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (java.io.OutputStream os = connection.getOutputStream()) {
                os.write(out);
            }

            int code = connection.getResponseCode();
            boolean isSuccess = code == HttpURLConnection.HTTP_OK
                    || code == HttpURLConnection.HTTP_CREATED
                    || code == HttpURLConnection.HTTP_NO_CONTENT;
            InputStream stream = isSuccess ? connection.getInputStream() : connection.getErrorStream();
            StringBuilder response = new StringBuilder();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    char[] buffer = new char[1024];
                    int n;
                    while ((n = reader.read(buffer)) != -1) response.append(buffer, 0, n);
                }
            }

            String loanNumber = null;
            String loanUuid = null;
            String customerUuid = "";
            String errorMessage = null;
            String emiScheduleJson = null;
            String token = null;
            String responseBody = response.toString();
            if (!responseBody.trim().isEmpty()) {
                try {
                    org.json.JSONObject responseJson;
                    if (responseBody.trim().startsWith("[")) {
                        org.json.JSONArray records = new org.json.JSONArray(responseBody);
                        responseJson = records.length() > 0 ? records.optJSONObject(0) : null;
                    } else {
                        responseJson = new JSONObject(responseBody);
                    }
                    if (responseJson != null) {
                        loanNumber = responseJson.optString("loan_no", "");
                        org.json.JSONObject data = responseJson.optJSONObject("data");
                        org.json.JSONArray records = responseJson.optJSONArray("data");
                        if (data == null && records != null) data = records.optJSONObject(0);
                        JSONObject loan = data != null ? data : responseJson;
                        customerUuid = customerUuidFromLoan(loan);
                        if (customerUuid.isEmpty() && data != null) {
                            customerUuid = customerUuidFromLoan(responseJson);
                        }
                        loanUuid = firstNonEmpty(loan.optString("loan_uuid"), loan.optString("uuid"));
                        if (!hasValue(loanUuid)) {
                            loanUuid = firstNonEmpty(responseJson.optString("loan_uuid"),
                                    responseJson.optString("uuid"));
                        }
                        if (!hasValue(loanUuid)) loanUuid = null;
                        if (loanNumber.trim().isEmpty() && data != null) {
                            loanNumber = data.optString("loan_no", "");
                        }
                        org.json.JSONArray emis = responseJson.optJSONArray("emis");
                        if (emis == null && data != null) emis = data.optJSONArray("emis");
                        if (emis != null) emiScheduleJson = emis.toString();

                        token = firstNonEmpty(
                                responseJson.optString("token", ""),
                                firstNonEmpty(
                                        responseJson.optString("access_token", ""),
                                        responseJson.optString("jwt", "")
                                )
                        );
                        if ((token == null || token.trim().isEmpty()) && data != null) {
                            token = firstNonEmpty(
                                    data.optString("token", ""),
                                    firstNonEmpty(
                                            data.optString("access_token", ""),
                                            data.optString("jwt", "")
                                    )
                            );
                        }

                        errorMessage = responseJson.optString("message", "");
                        if (errorMessage.trim().isEmpty()) {
                            errorMessage = responseJson.optString("msg", "");
                        }
                        org.json.JSONObject errors = responseJson.optJSONObject("errors");
                        if (errors != null) {
                            StringBuilder fields = new StringBuilder();
                            java.util.Iterator<String> keys = errors.keys();
                            while (keys.hasNext()) {
                                if (fields.length() > 0) fields.append(", ");
                                fields.append(keys.next());
                            }
                            if (fields.length() > 0) {
                                errorMessage += " Fields: " + fields;
                            }
                        }
                    }
                } catch (org.json.JSONException ignored) {
                    if (!isSuccess) errorMessage = responseBody;
                }
            }

            if ((errorMessage == null || errorMessage.trim().isEmpty()) && !isSuccess) {
                errorMessage = responseBody;
            }

            Log.i("EMILock", "Loan creation HTTP code: " + code
                    + ", response received: " + !responseBody.isEmpty());
            if (!isSuccess) {
                Log.w("EMILock", "Loan creation failed with HTTP " + code
                        + " | Error: " + errorMessage
                        + " | Body: " + responseBody);
            }
            return new RegistrationResult(isSuccess, code, loanNumber, errorMessage, emiScheduleJson,
                    token, loanUuid, customerUuid);

        } catch (Exception e) {
            Log.w("EMILock", "uploadRegistration failed: " + e);
            return new RegistrationResult(false, -1, null, e.getMessage(), null);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static final String VENDOR_KEYS_URL =
            "https://www.dev.recovery.renukaigroup.com/api/v1/onboarding/vendorskeys";

    static PhoneRegistrationStatus verifyVendorKeyAndPhone(String vendorKey, String phone) {
        if (vendorKey == null || vendorKey.trim().isEmpty()) {
            return new PhoneRegistrationStatus(false, null, null);
        }

        HttpURLConnection connection = null;

        try {
            connection = (HttpURLConnection)
                    new URL(VENDOR_KEYS_URL).openConnection();

            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setDoOutput(true);

            JSONObject payload = vendorKeyLookupPayload(vendorKey, phone);

            byte[] out = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (java.io.OutputStream os = connection.getOutputStream()) {
                os.write(out);
            }

            int code = connection.getResponseCode();
            Log.i("EMILock", "VendorKey + Phone check HTTP Code: " + code);

            String responseBody = "";
            InputStream stream = (code >= HttpURLConnection.HTTP_BAD_REQUEST)
                    ? connection.getErrorStream() : connection.getInputStream();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    char[] buffer = new char[1024];
                    int n;
                    while ((n = reader.read(buffer)) != -1) {
                        sb.append(buffer, 0, n);
                    }
                    responseBody = sb.toString();
                }
            }

            PhoneRegistrationStatus result = parseVendorKeyLookup(
                    responseBody, code, vendorKey.trim(), phone, EmiServer::fetchVendorLoanForAutofill);
            Log.i("EMILock", "Vendor key status: " + result.vendorKeyStatus
                    + ", customer lookup: " + result.presence);
            return result;

        } catch (Exception e) {
            Log.w("EMILock", "verifyVendorKeyAndPhone failed: " + e.getClass().getSimpleName());
            return new PhoneRegistrationStatus(false, null, null);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static JSONObject vendorKeyLookupPayload(String vendorKey, String phone) throws JSONException {
        String key = vendorKey.trim();
        JSONObject payload = new JSONObject();
        payload.put("vendor_key", key);
        payload.put("vendorkeys_id", key);
        payload.put("uuid", key);
        if (hasValue(phone)) {
            // The validation endpoint looks up the local 10-digit phone number.
            String mobile = localIndianMobile(phone);
            String lookupPhone = mobile == null ? phone.trim() : mobile;
            payload.put("phone_number", lookupPhone);
            payload.put("phone", lookupPhone);
        }
        return payload;
    }

    interface VendorLoanFetcher {
        JSONObject fetch(String loanUuid, String authorization);
    }

    static PhoneRegistrationStatus parseVendorKeyLookup(String body, int code, String requestedKey, String phone)
            throws JSONException {
        return parseVendorKeyLookup(body, code, requestedKey, phone, null);
    }

    static PhoneRegistrationStatus parseVendorKeyLookup(String body, int code, String requestedKey, String phone,
                                                        VendorLoanFetcher fetcher) throws JSONException {
        String json = body.trim();
        JSONObject response = json.startsWith("[")
                ? new JSONObject().put("data", new JSONArray(json)) : new JSONObject(json);
        JSONObject data = response.optJSONObject("data");
        JSONArray records = response.optJSONArray("data");
        JSONObject matchedKey = findVendorKeyRecord(response, data, records, requestedKey);
        boolean success = code >= 200 && code < 300 && response.isNull("errors")
                && (response.isNull("error") || Boolean.FALSE.equals(response.opt("error")))
                && (!response.has("success") || response.optBoolean("success"));
        String status = matchedKey == null ? "" : matchedKey.optString("status")
                .trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        if ("used".equals(status) || reportsUsedVendorKey(response) || reportsUsedVendorKey(data)) {
            return new PhoneRegistrationStatus(false, null, null, null, null,
                    CustomerPresence.UNKNOWN, null, VendorKeyStatus.USED);
        }
        if (!success || (!"not_used".equals(status) && !"unused".equals(status))) {
            return new PhoneRegistrationStatus(false, null, null);
        }

        String vendorKeyUuid = matchedKey.optString("uuid").trim();
        String vendorKeyDbId = matchedKey.optString("id");
        if (!hasValue(vendorKeyDbId) && records == null) {
            vendorKeyDbId = extractVendorKeyDbId(response);
        }
        String upiUrl = linkedVendorUpiUrl(matchedKey);
        String mobile = localIndianMobile(phone);
        List<JSONObject> loans = collectVendorLoans(matchedKey, records);
        Map<String, JSONObject> customers = new LinkedHashMap<>();
        boolean missing = reportsMissingCustomer(response) || reportsMissingCustomer(data)
                || reportsMissingCustomer(matchedKey);
        boolean customerDataReturned = !loans.isEmpty() || includesCustomerLookupData(response)
                || includesCustomerLookupData(data) || includesCustomerLookupData(matchedKey);

        if (mobile != null && !missing) {
            if (!response.has("vendors_id")) {
                addPhoneMatchedCustomer(customers, response, mobile, true);
            }
            if (data != null && !data.has("vendors_id")) {
                addPhoneMatchedCustomer(customers, data, mobile, true);
            }
            addPhoneMatchedCustomer(customers, matchedKey, mobile, false);
            for (JSONObject loan : loans) {
                addPhoneMatchedCustomer(customers, loan, mobile, false);
            }
            if (customers.isEmpty() && fetcher != null && customerDataReturned) {
                JSONObject loan = fetchMatchedVendorLoan(response, data, matchedKey, loans, mobile, fetcher);
                addPhoneMatchedCustomer(customers, loan, mobile, false);
            }
        }
        if (customers.size() == 1) {
            Map.Entry<String, JSONObject> customer = customers.entrySet().iterator().next();
            return new PhoneRegistrationStatus(true, customer.getKey(), customer.getValue(),
                    vendorKeyDbId, vendorKeyUuid, CustomerPresence.PRESENT, upiUrl,
                    VendorKeyStatus.UNUSED);
        }
        CustomerPresence presence = mobile != null && !customerDataReturned && customers.isEmpty()
                ? CustomerPresence.MISSING : CustomerPresence.UNKNOWN;
        return new PhoneRegistrationStatus(false, null, null, vendorKeyDbId, vendorKeyUuid,
                presence, upiUrl, VendorKeyStatus.UNUSED);
    }

    private static boolean reportsUsedVendorKey(JSONObject response) {
        if (response == null) return false;

        for (String field : new String[]{"code", "error", "message", "msg"}) {
            String value = response.optString(field).trim().toLowerCase(Locale.ROOT)
                    .replace('_', ' ').replace('-', ' ').replaceFirst("\\.$", "");
            if (value.matches("(?:(?:the |this )?(?:vendor |recovery )?key (?:is |has )?)?"
                    + "(?:already (?:been )?used|already in use)")
                    || "key used".equals(value) || "vendor key used".equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean includesCustomerLookupData(JSONObject record) {
        return record != null && (findNestedCustomer(record) != null
                || (!record.has("vendors_id") && hasCustomerFields(record))
                || hasValue(record.optString("customers_id"))
                || hasValue(record.optString("customer_id"))
                || hasValue(record.optString("loan_uuid"))
                || record.optBoolean("registered") || record.optBoolean("exists"));
    }

    private static JSONObject findVendorKeyRecord(JSONObject response, JSONObject data, JSONArray records,
                                                   String requestedKey) {
        if (records == null) {
            JSONObject key = findScannedVendorKey(data, requestedKey);
            return key != null ? key : findScannedVendorKey(response, requestedKey);
        }

        for (int i = 0; i < records.length(); i++) {
            JSONObject key = findScannedVendorKey(records.optJSONObject(i), requestedKey);
            if (key != null) return key;
        }
        return null;
    }

    private static JSONObject findScannedVendorKey(JSONObject record, String requestedKey) {
        if (record == null) return null;
        if (requestedKey.equalsIgnoreCase(record.optString("uuid").trim())) return record;

        for (String field : new String[]{"key", "vendor_key", "vendorkeys", "Vendorkeys", "vendorKey"}) {
            JSONObject key = record.optJSONObject(field);
            if (key != null && requestedKey.equalsIgnoreCase(key.optString("uuid").trim())) {
                return key;
            }
        }
        return null;
    }

    private static List<JSONObject> collectVendorLoans(JSONObject key, JSONArray records) {
        List<JSONObject> loans = new ArrayList<>();
        if (key == null) return loans;

        addVendorLoans(loans, key);
        String vendorId = key.optString("vendors_id", "").trim();
        if (records == null || !hasValue(vendorId)) return loans;

        // A new key may have no loan yet. Use returned loans from the same vendor only.
        for (int i = 0; i < records.length(); i++) {
            JSONObject other = records.optJSONObject(i);
            if (other != null && other != key && vendorId.equalsIgnoreCase(other.optString("vendors_id", "").trim())) {
                addVendorLoans(loans, other);
            }
        }
        return loans;
    }

    private static void addVendorLoans(List<JSONObject> loans, JSONObject key) {
        JSONObject loan = key.optJSONObject("loans");
        if (loan != null) loans.add(loan);

        JSONArray records = key.optJSONArray("loans");
        if (records == null) return;
        for (int i = 0; i < records.length(); i++) {
            loan = records.optJSONObject(i);
            if (loan != null) loans.add(loan);
        }
    }

    private static JSONObject fetchMatchedVendorLoan(JSONObject response, JSONObject data, JSONObject key,
                                                      List<JSONObject> loans, String mobile, VendorLoanFetcher fetcher) {
        JSONObject dataScope = data != null && (data == key || !data.has("vendors_id")) ? data : null;
        JSONObject responseScope = response == key || !response.has("vendors_id") ? response : null;
        JSONObject reference = findVendorLoanReference(dataScope, responseScope, key, loans, mobile);
        if (reference == null) {
            Log.i("EMILock", "Vendor response did not identify a loan for autofill");
            return null;
        }

        String authorization = lookupAuthorization(dataScope, responseScope, key);
        if (authorization == null) {
            Log.i("EMILock", "Vendor response did not supply a bearer token for autofill");
            return null;
        }
        String uuid = loanRecordUuid(reference);
        JSONObject loan = fetcher.fetch(uuid, authorization);
        if (loan == null || !uuid.equals(loanRecordUuid(loan))) return null;

        String customerUuid = customerUuidFromLoan(loan);
        JSONObject customer = findNestedCustomer(loan);
        if (customer == null || customerUuid.isEmpty()) return null;

        String nestedUuid = EmiPolicy.canonicalUuid(customer.optString("uuid"));
        if (!nestedUuid.isEmpty() && !customerUuid.equals(nestedUuid)) return null;
        String expectedCustomerUuid = customerUuidFromLoan(reference);
        return expectedCustomerUuid.isEmpty() || expectedCustomerUuid.equals(customerUuid) ? loan : null;
    }

    private static JSONObject findVendorLoanReference(JSONObject data, JSONObject response, JSONObject key,
                                                       List<JSONObject> loans, String mobile) {
        for (JSONObject record : new JSONObject[]{data, response, key}) {
            if (record != null && !EmiPolicy.canonicalUuid(record.optString("loan_uuid")).isEmpty()) {
                return record;
            }
        }

        JSONObject match = null;
        for (JSONObject loan : loans) {
            String phone = firstNonEmpty(loan.optString("phone"), loan.optString("phone_number"));
            String uuid = loanRecordUuid(loan);
            if (uuid.isEmpty() || !mobile.equals(localIndianMobile(phone))) continue;
            if (match != null && !uuid.equals(loanRecordUuid(match))) return null;
            match = loan;
        }
        return match;
    }

    private static String loanRecordUuid(JSONObject loan) {
        return EmiPolicy.canonicalUuid(firstNonEmpty(loan.optString("loan_uuid"), loan.optString("uuid")));
    }

    private static String lookupAuthorization(JSONObject... records) {
        for (String field : new String[]{"lookup_token", "access_token", "token", "jwt"}) {
            for (JSONObject record : records) {
                if (record == null) continue;
                String token = record.optString(field).trim();
                if (!hasValue(token)) continue;

                String credential = token.regionMatches(true, 0, "Bearer ", 0, 7)
                        ? token.substring(7).trim() : token;
                return hasValue(credential) && credential.matches("[A-Za-z0-9._~+/-]+=*")
                        ? "Bearer " + credential : null;
            }
        }
        return null;
    }

    private static JSONObject fetchVendorLoanForAutofill(String loanUuid, String authorization) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(CUSTOMER_REGISTRATION_URL + "/" + loanUuid).openConnection();
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", authorization);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);

            int code = connection.getResponseCode();
            Log.i("EMILock", "Pre-registration loan lookup HTTP " + code);
            if (code != HttpURLConnection.HTTP_OK) return null;

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder body = new StringBuilder();
                char[] buffer = new char[1024];
                int count;
                while ((count = reader.read(buffer)) != -1) body.append(buffer, 0, count);
                LoanLookup lookup = parseLoanLookup(body.toString().trim(), loanUuid);
                if (lookup.presence != CustomerPresence.PRESENT || lookup.details == null
                        || !lookup.details.startsWith("{")) return null;

                JSONObject response = new JSONObject(lookup.details);
                JSONObject data = response.optJSONObject("data");
                return data != null ? data : response;
            }
        } catch (Exception e) {
            Log.w("EMILock", "Pre-registration loan lookup failed: " + e.getClass().getSimpleName());
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static void addPhoneMatchedCustomer(Map<String, JSONObject> customers, JSONObject record,
                                                 String mobile, boolean lookupResponse) {
        if (record == null || reportsMissingCustomer(record)) return;
        JSONObject customer = findNestedCustomer(record);
        if (customer == null && lookupResponse && hasCustomerFields(record)
                && !record.has("vendors_id") && !record.has("loans")) {
            customer = record;
        }
        if (customer == null) return;

        String customerPhone = firstNonEmpty(customer.optString("phone"), customer.optString("phone_number"));
        customerPhone = firstNonEmpty(customerPhone, customer.optString("mobile"));
        customerPhone = firstNonEmpty(customerPhone, customer.optString("mobile_number"));
        if (!mobile.equals(localIndianMobile(customerPhone))) return;

        String customerUuid = EmiPolicy.canonicalUuid(customer.optString("uuid"));
        String linkedUuid = EmiPolicy.canonicalUuid(
                firstNonEmpty(record.optString("customers_id"), record.optString("customer_id")));
        if (!customerUuid.isEmpty() && !linkedUuid.isEmpty() && !customerUuid.equals(linkedUuid)) return;
        String id = firstNonEmpty(customerUuid, linkedUuid);
        if (hasValue(id)) customers.putIfAbsent(id, customer);
    }

    private static String localIndianMobile(String phone) {
        if (!hasValue(phone)) return null;
        String number = phone.replaceAll("[\\s().-]", "");
        if (number.matches("(?:\\+91|0091|91|0)?[0-9]{10}")) {
            return number.substring(number.length() - 10);
        }
        return null;
    }

    static String linkedVendorUpiUrl(JSONObject record) {
        JSONObject vendor = record.optJSONObject("vendors");
        if (vendor == null) return null;

        String owner = record.optString("vendors_id");
        String vendorUuid = vendor.optString("uuid");
        if (hasValue(owner) && hasValue(vendorUuid) && !owner.equalsIgnoreCase(vendorUuid)) {
            return null;
        }
        String url = vendor.optString("upi_url");
        return hasValue(url) ? url : null;
    }

    static boolean verifyVendorUuid(String uuid) {
        return verifyVendorKeyAndPhone(uuid, null).vendorKeyStatus == VendorKeyStatus.UNUSED;
    }

    static final class LoanLookup {
        final CustomerPresence presence;
        final String details;
        final String customerUuid;

        LoanLookup(CustomerPresence presence, String details) {
            this(presence, details, "");
        }

        LoanLookup(CustomerPresence presence, String details, String customerUuid) {
            this.presence = presence;
            this.details = details;
            this.customerUuid = customerUuid;
        }
    }

    private static final LoanLookup UNKNOWN_LOAN = new LoanLookup(CustomerPresence.UNKNOWN, null);

    static LoanLookup fetchLoanDetails(Context context, String loanUuid) {
        if (!hasValue(loanUuid)) return UNKNOWN_LOAN;

        String token = EmiPolicy.getAuthToken(context);
        String confirmedUuid = EmiPolicy.confirmedLoanUuid(context, loanUuid);
        LoanLookup lookup = fetchLoanDetails(loanUuid, token, loanUuid.equalsIgnoreCase(confirmedUuid));
        if (lookup.presence == CustomerPresence.UNKNOWN && !confirmedUuid.isEmpty()
                && !loanUuid.equalsIgnoreCase(confirmedUuid)) {
            return fetchLoanDetails(confirmedUuid, token, true);
        }
        return lookup;
    }

    private static LoanLookup fetchLoanDetails(String loanUuid, String token, boolean confirmedLoan) {
        String key = android.net.Uri.encode(loanUuid.trim());
        boolean explicitlyMissing = false;
        for (int attempt = 0; attempt < 2; attempt++) {
            boolean fallback = attempt == 1;
            HttpURLConnection connection = null;
            try {
                String url = CUSTOMER_REGISTRATION_URL + (fallback ? "?uuid=" : "/") + key;
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setRequestMethod("GET");
                connection.setRequestProperty("Accept", "application/json");
                if (!token.trim().isEmpty()) {
                    connection.setRequestProperty("Authorization",
                            token.startsWith("Bearer ") ? token : "Bearer " + token);
                }
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);

                int code = connection.getResponseCode();
                Log.i("EMILock", "Loan lookup HTTP " + code + ", fallback=" + fallback);
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_CREATED) {
                    if (!fallback && confirmedLoan && (code == HttpURLConnection.HTTP_NOT_FOUND
                            || code == HttpURLConnection.HTTP_GONE)) {
                        explicitlyMissing = readLoanMissingResponse(connection.getErrorStream(), code);
                        if (explicitlyMissing) {
                            Log.i("EMILock", "Registered loan reported missing by detail lookup");
                        }
                    }
                    continue;
                }

                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        connection.getInputStream(), StandardCharsets.UTF_8))) {
                    StringBuilder body = new StringBuilder();
                    char[] buffer = new char[1024];
                    int n;
                    while ((n = reader.read(buffer)) != -1) body.append(buffer, 0, n);
                    return parseLoanLookup(body.toString().trim(), loanUuid, fallback && explicitlyMissing);
                }
            } catch (Exception e) {
                Log.w("EMILock", "Loan lookup failed: " + e.getClass().getSimpleName());
                return UNKNOWN_LOAN;
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        return UNKNOWN_LOAN;
    }

    private static boolean readLoanMissingResponse(InputStream stream, int code) {
        if (stream == null) return false;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder body = new StringBuilder();
            char[] buffer = new char[1024];
            int size;
            while ((size = reader.read(buffer)) != -1) {
                if (body.length() + size > MAX_CHARS) return false;
                body.append(buffer, 0, size);
            }
            return explicitlyReportsMissingLoan(code, body.toString());
        } catch (java.io.IOException ignored) {
            return false;
        }
    }

    static boolean explicitlyReportsMissingLoan(int code, String body) {
        if (code != HttpURLConnection.HTTP_NOT_FOUND && code != HttpURLConnection.HTTP_GONE) return false;

        try {
            JSONObject response = new JSONObject(body);
            if (Boolean.TRUE.equals(response.opt("loan_deleted"))
                    || Boolean.TRUE.equals(response.opt("customer_deleted"))) return true;
            for (String field : new String[]{"code", "error", "message", "msg"}) {
                String value = response.optString(field);
                if (isCustomerMissingError(value)) return true;
                String message = value.trim().toLowerCase(Locale.ROOT).replace('_', ' ').replaceFirst("\\.$", "");
                switch (message) {
                    case "loan not found":
                    case "loan record not found":
                    case "loan data not found":
                    case "no loan found":
                    case "loan deleted":
                    case "loan has been deleted":
                        return true;
                }
            }
        } catch (JSONException ignored) {
            // A generic HTTP error does not establish whether the loan exists.
        }
        return false;
    }

    static LoanLookup parseLoanLookup(String body, String uuid) throws JSONException {
        return parseLoanLookup(body, uuid, false);
    }

    static LoanLookup parseLoanLookup(String body, String uuid, boolean detailConfirmedMissing)
            throws JSONException {
        JSONObject record = null;
        org.json.JSONArray rows;
        if (body.startsWith("[")) {
            rows = new org.json.JSONArray(body);
        } else {
            JSONObject root = new JSONObject(body);
            if ((root.has("success") && !root.optBoolean("success"))
                    || !root.isNull("errors")
                    || (!root.isNull("error") && !Boolean.FALSE.equals(root.opt("error")))) {
                return UNKNOWN_LOAN;
            }
            rows = root.optJSONArray("data");
            record = root.has("data") ? root.optJSONObject("data") : root;
        }
        if (rows != null) {
            // An empty listing only corroborates a specific missing-loan reply.
            if (rows.length() == 0) {
                return detailConfirmedMissing ? new LoanLookup(CustomerPresence.MISSING, null) : UNKNOWN_LOAN;
            }
            // A bare array of installments is already a schedule, not a list of loans.
            JSONObject first = rows.optJSONObject(0);
            if (first != null && (first.has("emi_no") || first.has("emi_number")
                    || first.has("installment_no")) && !first.has("loan_no")) {
                return new LoanLookup(CustomerPresence.PRESENT, rows.toString());
            }
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                if (uuid.equalsIgnoreCase(row.optString("loan_uuid"))
                        || uuid.equalsIgnoreCase(row.optString("uuid"))
                        || uuid.equalsIgnoreCase(row.optString("vendorkeys_id"))) {
                    record = row;
                    break;
                }
            }
            if (record == null && rows.length() == 1) record = rows.optJSONObject(0);
        }
        if (record == null || record.length() == 0) return UNKNOWN_LOAN;
        String id = firstNonEmpty(record.optString("loan_uuid"), record.optString("uuid"));
        if (hasValue(id) && !uuid.equalsIgnoreCase(id)
                && !uuid.equalsIgnoreCase(record.optString("vendorkeys_id"))) return UNKNOWN_LOAN;
        if (!hasValue(id) && !record.has("loan_no") && !record.has("emis")
                && !record.has("emi_schedule") && !record.has("schedule")
                && findNestedCustomer(record) == null) return UNKNOWN_LOAN;
        String customerUuid = uuid.equalsIgnoreCase(id) ? customerUuidFromLoan(record) : "";
        return new LoanLookup(CustomerPresence.PRESENT, rows == null ? body : record.toString(), customerUuid);
    }

    private static String customerUuidFromLoan(JSONObject loan) {
        String id = EmiPolicy.canonicalUuid(loan.optString("customers_id"));
        if (id.isEmpty()) id = EmiPolicy.canonicalUuid(loan.optString("customer_id"));
        JSONObject customer = findNestedCustomer(loan);
        if (id.isEmpty() && customer != null) {
            id = EmiPolicy.canonicalUuid(customer.optString("uuid"));
        }
        return id;
    }

    enum CustomerPresence { PRESENT, MISSING, UNKNOWN }

    // A failed lookup and a new phone both give registered=false during onboarding.
    // Only an explicit server answer can invalidate an existing profile.
    private static CustomerPresence customerPresence(int code, JSONObject response,
                                                     boolean hasCustomer) {
        JSONObject data = response.optJSONObject("data");
        if (code == HttpURLConnection.HTTP_NOT_FOUND || code == HttpURLConnection.HTTP_GONE) {
            // A generic 404 can also mean that the endpoint itself is unavailable.
            boolean customerMissing = isCustomerMissingError(response.optString("code"))
                    || isCustomerMissingError(response.optString("error"))
                    || isCustomerMissingError(response.optString("message"));
            return customerMissing && !hasCustomer ? CustomerPresence.MISSING : CustomerPresence.UNKNOWN;
        }
        if (code < 200 || code >= 300 || !response.isNull("errors")
                || (!response.isNull("error") && !Boolean.FALSE.equals(response.opt("error")))
                || (response.has("success") && !response.optBoolean("success"))) {
            return CustomerPresence.UNKNOWN;
        }
        boolean missing = reportsMissingCustomer(response) || reportsMissingCustomer(data);
        if (hasCustomer && missing) return CustomerPresence.UNKNOWN;
        if (hasCustomer) return CustomerPresence.PRESENT;
        return missing ? CustomerPresence.MISSING : CustomerPresence.UNKNOWN;
    }

    private static boolean reportsMissingCustomer(JSONObject object) {
        return object != null && (Boolean.FALSE.equals(object.opt("registered"))
                || Boolean.FALSE.equals(object.opt("exists"))
                || Boolean.TRUE.equals(object.opt("customer_deleted")));
    }

    private static boolean isCustomerMissingError(String value) {
        String normalized = value.trim().toLowerCase(Locale.ROOT).replace('_', ' ');
        return "customer not found".equals(normalized) || "customer deleted".equals(normalized)
                || "customer not found.".equals(normalized) || "customer deleted.".equals(normalized);
    }

    enum VendorKeyStatus { UNUSED, USED, UNKNOWN }

    static final class PhoneRegistrationStatus {
        final boolean registered;
        final CustomerPresence presence;
        final String customerId;
        final JSONObject customerDetails;
        final String vendorKeyDbId;
        final String vendorKeyUuid;
        final String vendorUpiUrl;
        final VendorKeyStatus vendorKeyStatus;

        PhoneRegistrationStatus(boolean registered, String customerId, JSONObject customerDetails) {
            this(registered, customerId, customerDetails, null, null);
        }

        PhoneRegistrationStatus(boolean registered, String customerId, JSONObject customerDetails,
                                String vendorKeyDbId) {
            this(registered, customerId, customerDetails, vendorKeyDbId, null);
        }

        PhoneRegistrationStatus(boolean registered, String customerId, JSONObject customerDetails,
                                String vendorKeyDbId, String vendorKeyUuid) {
            this(registered, customerId, customerDetails, vendorKeyDbId, vendorKeyUuid,
                    CustomerPresence.UNKNOWN);
        }

        private PhoneRegistrationStatus(boolean registered, String customerId, JSONObject customerDetails,
                                        String vendorKeyDbId, String vendorKeyUuid,
                                        CustomerPresence presence) {
            this(registered, customerId, customerDetails, vendorKeyDbId, vendorKeyUuid,
                    presence, null, VendorKeyStatus.UNKNOWN);
        }

        private PhoneRegistrationStatus(boolean registered, String customerId, JSONObject customerDetails,
                                        String vendorKeyDbId, String vendorKeyUuid,
                                        CustomerPresence presence, String vendorUpiUrl,
                                        VendorKeyStatus vendorKeyStatus) {
            this.vendorKeyStatus = vendorKeyStatus;
            this.vendorUpiUrl = vendorUpiUrl;
            this.presence = presence;
            this.registered = registered;
            this.customerId = customerId;
            this.customerDetails = customerDetails;
            this.vendorKeyDbId = vendorKeyDbId;
            this.vendorKeyUuid = vendorKeyUuid;
        }

        boolean canStartRegistration() {
            return vendorKeyStatus == VendorKeyStatus.UNUSED && presence != CustomerPresence.UNKNOWN;
        }
    }

    static PhoneRegistrationStatus checkPhoneNumberRegistration(String phone) {
        if (phone == null || phone.trim().isEmpty()) {
            return new PhoneRegistrationStatus(false, null, null);
        }

        HttpURLConnection connection = null;

        try {
            connection = (HttpURLConnection)
                    new URL(CUSTOMER_REGISTRATION_URL).openConnection();

            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setDoOutput(true);

            JSONObject payload = new JSONObject();
            payload.put("phone", phone.trim());
            payload.put("phone_number", phone.trim());
            payload.put("action", "check_phone");

            byte[] out = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (java.io.OutputStream os = connection.getOutputStream()) {
                os.write(out);
            }

            int code = connection.getResponseCode();
            Log.i("EMILock", "Phone check HTTP Code: " + code);

            String responseBody = "";
            InputStream stream = (code >= HttpURLConnection.HTTP_BAD_REQUEST)
                    ? connection.getErrorStream() : connection.getInputStream();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    char[] buffer = new char[1024];
                    int n;
                    while ((n = reader.read(buffer)) != -1) {
                        sb.append(buffer, 0, n);
                    }
                    responseBody = sb.toString();
                }
            }

            CustomerPresence presence = CustomerPresence.UNKNOWN;
            String normalizedBody = responseBody.toLowerCase(Locale.ROOT);
            boolean registered = normalizedBody.contains("already registered")
                    || normalizedBody.contains("already exists")
                    || normalizedBody.contains("phone taken")
                    || normalizedBody.contains("\"registered\":true")
                    || normalizedBody.contains("\"exists\":true");
            String customerId = null;
            JSONObject customerDetails = null;
            try {
                JSONObject response = new JSONObject(responseBody);
                registered = registered || response.optBoolean("registered", false)
                        || response.optBoolean("exists", false);
                JSONObject data = response.optJSONObject("data");
                if (data != null) {
                    registered = registered || data.optBoolean("registered", false)
                            || data.optBoolean("exists", false);
                }
                customerId = extractCustomerId(response);
                customerDetails = extractCustomerDetails(response);
                presence = customerPresence(code, response,
                        registered || hasValue(customerId) || customerDetails != null);
            } catch (org.json.JSONException ignored) { }
            return new PhoneRegistrationStatus(
                    registered || customerId != null || customerDetails != null,
                    customerId, customerDetails, null, null, presence);

        } catch (Exception e) {
            Log.w("EMILock", "Phone registration check exception: " + e);
            return new PhoneRegistrationStatus(false, null, null);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static JSONObject extractCustomerDetails(JSONObject response) {
        JSONObject data = response.optJSONObject("data");
        JSONObject customer = findNestedCustomer(response);
        if (customer == null && data != null) {
            customer = findNestedCustomer(data);
        }
        if (customer != null) return customer;
        if (hasCustomerFields(data)) return data;
        return hasCustomerFields(response) ? response : null;
    }

    private static JSONObject findNestedCustomer(JSONObject object) {
        if (object == null) return null;
        JSONObject customer = object.optJSONObject("customer");
        if (customer == null) customer = object.optJSONObject("customers");
        if (customer == null) customer = object.optJSONObject("Customers");
        if (customer == null) customer = object.optJSONObject("Customer");
        return customer;
    }

    private static String extractVendorKeyDbId(JSONObject response) {
        if (response == null) return null;
        JSONObject data = response.optJSONObject("data");
        String id = extractVendorKeyDbIdFromObject(data);
        if (hasValue(id)) return id;

        // The vendor-key lookup may return the matched record directly as data:{id, uuid}.
        if (data != null && hasValue(data.optString("uuid", ""))) {
            id = data.optString("id", "");
            if (hasValue(id)) return id;
        }
        return extractVendorKeyDbIdFromObject(response);
    }

    private static String extractVendorKeyDbIdFromObject(JSONObject object) {
        if (object == null) return null;

        String id = firstNonEmpty(
                object.optString("vendorkeys_id", ""),
                firstNonEmpty(object.optString("vendor_key_id", ""),
                        object.optString("vendor_keys_id", "")));
        if (hasValue(id)) return id;

        String[] vendorKeyFields = {
                "Vendorkeys", "vendorkeys", "vendor_key", "vendor_keys",
                "vendorKey", "vendorKeys"
        };
        for (String field : vendorKeyFields) {
            JSONObject vendorKey = object.optJSONObject(field);
            if (vendorKey != null) {
                id = vendorKey.optString("id", "");
                if (hasValue(id)) return id;
            }
            org.json.JSONArray vendorKeys = object.optJSONArray(field);
            if (vendorKeys != null) {
                for (int i = 0; i < vendorKeys.length(); i++) {
                    JSONObject item = vendorKeys.optJSONObject(i);
                    if (item != null && hasValue(item.optString("id", ""))) {
                        return item.optString("id", "");
                    }
                }
            }
        }

        JSONObject nestedData = object.optJSONObject("data");
        if (nestedData != null && nestedData != object) {
            return extractVendorKeyDbIdFromObject(nestedData);
        }
        org.json.JSONArray nestedItems = object.optJSONArray("data");
        if (nestedItems != null) {
            for (int i = 0; i < nestedItems.length(); i++) {
                String nestedId = extractVendorKeyDbIdFromObject(nestedItems.optJSONObject(i));
                if (hasValue(nestedId)) return nestedId;
            }
        }
        return null;
    }

    private static boolean hasCustomerFields(JSONObject object) {
        return object != null && (object.has("name") || object.has("email")
                || object.has("aadhar") || object.has("aadhaar_number")
                || object.has("panno") || object.has("pan_number"));
    }

    private static String extractCustomerId(JSONObject response) {
        String id = firstNonEmpty(response.optString("customers_id", ""),
                response.optString("customer_id", ""));
        if (hasValue(id)) return id;

        JSONObject data = response.optJSONObject("data");
        if (data != null) {
            id = firstNonEmpty(data.optString("customers_id", ""),
                    data.optString("customer_id", ""));
            if (hasValue(id)) return id;
            JSONObject customer = findNestedCustomer(data);
            id = customerIdFromObject(customer);
            if (hasValue(id)) return id;
            if (hasCustomerFields(data)) return customerIdFromObject(data);
        }

        JSONObject customer = findNestedCustomer(response);
        id = customerIdFromObject(customer);
        if (hasValue(id)) return id;
        return hasCustomerFields(response) ? customerIdFromObject(response) : null;
    }

    private static String customerIdFromObject(JSONObject customer) {
        if (customer == null) return null;
        return firstNonEmpty(customer.optString("uuid", ""), customer.optString("id", ""));
    }

    private static String firstNonEmpty(String first, String second) {
        return hasValue(first) ? first : second;
    }

    private static boolean hasValue(String value) {
        return value != null && !value.trim().isEmpty() && !"null".equalsIgnoreCase(value.trim());
    }
}
