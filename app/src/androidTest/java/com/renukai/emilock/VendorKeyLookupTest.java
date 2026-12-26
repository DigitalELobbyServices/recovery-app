package com.renukai.emilock;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

@RunWith(AndroidJUnit4.class)
public class VendorKeyLookupTest {
    private static final String MOBILE = "9000000001";
    private static final String VENDOR = "vendor-a";
    private static final String SCANNED_KEY = "new-key";
    private static final String CUSTOMER_ID = "00000000-0000-4000-8000-000000000001";
    private static final String OTHER_CUSTOMER_ID = "00000000-0000-4000-8000-000000000002";

    @Test
    public void readsCustomerFromWrappedLookup() throws JSONException {
        JSONObject response = new JSONObject().put("data", new JSONObject()
                .put("registered", true)
                .put("customers_id", CUSTOMER_ID)
                .put("customer", customer("+91 90000-00001")));

        EmiServer.PhoneRegistrationStatus result = parse(response, 200);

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
    public void distinguishesExplicitNoMatchFromRejectedLookup() throws JSONException {
        EmiServer.PhoneRegistrationStatus missing = parse(new JSONObject().put("registered", false), 200);
        EmiServer.PhoneRegistrationStatus failed = parse(new JSONObject().put("registered", false), 422);

        assertEquals(EmiServer.CustomerPresence.MISSING, missing.presence);
        assertEquals(EmiServer.CustomerPresence.UNKNOWN, failed.presence);
    }

    private static EmiServer.PhoneRegistrationStatus parse(Object response, int statusCode) throws JSONException {
        return EmiServer.parseVendorKeyLookup(response.toString(), statusCode, SCANNED_KEY, MOBILE);
    }

    private static JSONObject vendorKey(String key, String owner, Object loans) throws JSONException {
        return new JSONObject().put("uuid", key).put("vendors_id", owner).put("loans", loans);
    }

    private static JSONObject loan(String customerId, String phone) throws JSONException {
        return new JSONObject().put("customers_id", customerId).put("customers", customer(phone));
    }

    private static JSONObject customer(String phone) throws JSONException {
        return new JSONObject().put("name", "Example customer").put("phone", phone);
    }
}
