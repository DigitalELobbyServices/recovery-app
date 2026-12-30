package com.renukai.emilock;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(AndroidJUnit4.class)
public class VendorKeyLookupTest {
    private static final String MOBILE = "9000000001";
    private static final String VENDOR = "vendor-a";
    private static final String SCANNED_KEY = "new-key";
    private static final String CUSTOMER_ID = "00000000-0000-4000-8000-000000000001";
    private static final String OTHER_CUSTOMER_ID = "00000000-0000-4000-8000-000000000002";
    private static final String LOAN_UUID = "00000000-0000-4000-8000-000000000003";

    @Test
    public void sendsLocalPhoneInBothVendorLookupFields() throws JSONException {
        JSONObject payload = EmiServer.vendorKeyLookupPayload(SCANNED_KEY, "+91 90000-00001");

        assertEquals(MOBILE, payload.getString("phone"));
        assertEquals(MOBILE, payload.getString("phone_number"));
        assertEquals(SCANNED_KEY, payload.getString("uuid"));
    }

    @Test
    public void readsCustomerFromWrappedLookup() throws JSONException {
        JSONObject response = new JSONObject().put("data", new JSONObject()
                .put("key", vendorKey(SCANNED_KEY, VENDOR, JSONObject.NULL))
                .put("registered", true)
                .put("customers_id", CUSTOMER_ID)
                .put("customer", customer("+91 90000-00001")));

        EmiServer.PhoneRegistrationStatus result = parse(response, 200);

        assertTrue(result.canStartRegistration());
        assertEquals(EmiServer.CustomerPresence.PRESENT, result.presence);
        assertEquals(CUSTOMER_ID, result.customerId);
        assertEquals("Example customer", result.customerDetails.getString("name"));
    }

    @Test
    public void usesMatchingCustomerFromSameVendorWithNewScannedKey() throws JSONException {
        String upiUrl = "upi://pay?pa=example@upi";
        JSONObject scannedKey = vendorKey(SCANNED_KEY, VENDOR, JSONObject.NULL)
                .put("status", "not_used")
                .put("vendors", new JSONObject().put("uuid", VENDOR).put("upi_url", upiUrl));
        JSONArray keys = new JSONArray()
                .put(vendorKey("foreign-key", "vendor-b", loan(OTHER_CUSTOMER_ID, "+91" + MOBILE)))
                .put(scannedKey)
                .put(vendorKey("old-key", VENDOR, new JSONArray().put(loan(CUSTOMER_ID, "+91" + MOBILE))));

        EmiServer.PhoneRegistrationStatus result = parse(keys, 200);

        assertEquals(CUSTOMER_ID, result.customerId);
        assertEquals(MOBILE, result.customerDetails.getString("phone").substring(3));
        assertEquals(SCANNED_KEY, result.vendorKeyUuid);
        assertEquals(upiUrl, result.vendorUpiUrl);
    }

    @Test
    public void ignoresMatchingDevicePhoneWhenCustomerPhoneDiffers() throws JSONException {
        JSONObject loan = loan(CUSTOMER_ID, "9000000002").put("phone", MOBILE);
        JSONObject key = vendorKey(SCANNED_KEY, VENDOR, loan);

        EmiServer.PhoneRegistrationStatus result = parse(key, 200);

        assertFalse(result.canStartRegistration());
        assertNull(result.customerId);
        assertNull(result.customerDetails);
    }

    @Test
    public void leavesAmbiguousCustomerUnresolved() throws JSONException {
        JSONArray loans = new JSONArray()
                .put(loan(CUSTOMER_ID, MOBILE))
                .put(loan(OTHER_CUSTOMER_ID, "+91" + MOBILE));

        EmiServer.PhoneRegistrationStatus result = parse(vendorKey(SCANNED_KEY, VENDOR, loans), 200);

        assertEquals(EmiServer.CustomerPresence.UNKNOWN, result.presence);
        assertNull(result.customerId);
        assertNull(result.customerDetails);
    }

    @Test
    public void acceptsUnusedKeyWithoutACustomer() throws JSONException {
        JSONObject key = vendorKey(SCANNED_KEY, VENDOR, JSONObject.NULL);
        EmiServer.PhoneRegistrationStatus result = parse(key, 200);

        assertTrue(result.canStartRegistration());
        assertEquals(EmiServer.CustomerPresence.MISSING, result.presence);
        assertEquals(SCANNED_KEY, result.vendorKeyUuid);
        assertNull(result.customerDetails);
    }

    @Test
    public void acceptsCapitalizedVendorKeyInValidationResponse() throws JSONException {
        JSONObject data = new JSONObject()
                .put("Vendorkeys", vendorKey(SCANNED_KEY, VENDOR, JSONObject.NULL));
        JSONObject response = new JSONObject().put("data", data);

        EmiServer.PhoneRegistrationStatus newCustomer = parse(response, 200);
        assertTrue(newCustomer.canStartRegistration());
        assertEquals(EmiServer.CustomerPresence.MISSING, newCustomer.presence);

        data.put("Customers", customer("+91" + MOBILE).put("uuid", CUSTOMER_ID));
        EmiServer.PhoneRegistrationStatus existingCustomer = parse(response, 200);
        assertTrue(existingCustomer.canStartRegistration());
        assertEquals(EmiServer.CustomerPresence.PRESENT, existingCustomer.presence);
        assertEquals(CUSTOMER_ID, existingCustomer.customerId);
        assertEquals("Example customer", existingCustomer.customerDetails.getString("name"));
    }

    @Test
    public void blocksUsedUnknownAndMismatchedKeys() throws JSONException {
        JSONObject key = vendorKey(SCANNED_KEY, VENDOR, JSONObject.NULL);
        EmiServer.PhoneRegistrationStatus used = parse(key.put("status", "used"), 200);
        assertEquals(EmiServer.VendorKeyStatus.USED, used.vendorKeyStatus);
        assertFalse(used.canStartRegistration());

        key.remove("status");
        assertEquals(EmiServer.VendorKeyStatus.UNKNOWN, parse(key, 200).vendorKeyStatus);
        JSONObject otherKey = vendorKey("other-key", VENDOR, JSONObject.NULL).put("status", "used");
        assertEquals(EmiServer.VendorKeyStatus.UNKNOWN, parse(otherKey, 200).vendorKeyStatus);
    }

    @Test
    public void distinguishesUsedKeyErrorsFromMissingPhoneValidation() throws JSONException {
        JSONObject used = new JSONObject().put("msg", "The vendor key has already been used.");
        assertEquals(EmiServer.VendorKeyStatus.USED, parse(used, 422).vendorKeyStatus);

        JSONObject missingPhone = new JSONObject().put("message", "The phone field is required.");
        assertEquals(EmiServer.VendorKeyStatus.UNKNOWN, parse(missingPhone, 422).vendorKeyStatus);
    }

    @Test
    public void rejectsErrorResponsesEvenIfTheyIncludeAnUnusedKey() throws JSONException {
        JSONObject key = vendorKey(SCANNED_KEY, VENDOR, JSONObject.NULL).put("registered", false);

        assertTrue(parse(key, 200).canStartRegistration());
        assertFalse(parse(key, 404).canStartRegistration());
        assertFalse(parse(key, 500).canStartRegistration());
        assertFalse(parse(key.put("success", false), 200).canStartRegistration());
    }

    @Test
    public void forwardsTheIssuedTokenForTheLinkedLoan() throws JSONException {
        JSONObject loanReference = new JSONObject().put("uuid", LOAN_UUID)
                .put("customers_id", CUSTOMER_ID).put("phone", MOBILE);
        JSONObject response = new JSONObject().put("lookup_token", "MiXeD.Case-Token")
                .put("data", vendorKey(SCANNED_KEY, VENDOR, loanReference));
        JSONObject details = loan(CUSTOMER_ID, "+91" + MOBILE).put("uuid", LOAN_UUID);

        EmiServer.PhoneRegistrationStatus result = EmiServer.parseVendorKeyLookup(
                response.toString(), 200, SCANNED_KEY, MOBILE, (uuid, authorization) -> {
                    assertEquals(LOAN_UUID, uuid);
                    assertEquals("Bearer MiXeD.Case-Token", authorization);
                    return details;
                });

        assertEquals(CUSTOMER_ID, result.customerId);
        assertEquals("Example customer", result.customerDetails.getString("name"));
    }

    @Test
    public void preservesThePrefixAndRejectsMismatchedCustomerDetails() throws JSONException {
        JSONObject response = new JSONObject().put("key", vendorKey(SCANNED_KEY, VENDOR, JSONObject.NULL))
                .put("loan_uuid", LOAN_UUID)
                .put("customers_id", CUSTOMER_ID)
                .put("lookup_token", "Bearer MiXeD.Case-Token");
        JSONObject details = loan(CUSTOMER_ID, "9000000002").put("uuid", LOAN_UUID);

        EmiServer.PhoneRegistrationStatus result = EmiServer.parseVendorKeyLookup(
                response.toString(), 200, SCANNED_KEY, MOBILE, (uuid, authorization) -> {
                    assertEquals(LOAN_UUID, uuid);
                    assertEquals("Bearer MiXeD.Case-Token", authorization);
                    return details;
                });

        assertNull(result.customerId);
        assertNull(result.customerDetails);
    }

    @Test
    public void skipsLoanRequestWhenVendorVerificationDoesNotSupplyAToken() throws JSONException {
        JSONObject response = new JSONObject().put("key", vendorKey(SCANNED_KEY, VENDOR, JSONObject.NULL))
                .put("loan_uuid", LOAN_UUID)
                .put("customers_id", CUSTOMER_ID);

        EmiServer.PhoneRegistrationStatus result = EmiServer.parseVendorKeyLookup(
                response.toString(), 200, SCANNED_KEY, MOBILE, (uuid, authorization) -> {
                    fail("A pre-registration loan request requires a token from vendor verification");
                    return null;
                });

        assertNull(result.customerId);
        assertNull(result.customerDetails);
    }

    private static EmiServer.PhoneRegistrationStatus parse(Object response, int statusCode) throws JSONException {
        return EmiServer.parseVendorKeyLookup(response.toString(), statusCode, SCANNED_KEY, MOBILE);
    }

    private static JSONObject vendorKey(String key, String owner, Object loans) throws JSONException {
        return new JSONObject().put("uuid", key).put("vendors_id", owner)
                .put("status", "not_used").put("loans", loans);
    }

    private static JSONObject loan(String customerId, String phone) throws JSONException {
        return new JSONObject().put("customers_id", customerId).put("customers", customer(phone));
    }

    private static JSONObject customer(String phone) throws JSONException {
        return new JSONObject().put("name", "Example customer").put("phone", phone);
    }
}
