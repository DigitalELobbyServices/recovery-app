package com.renukai.emilock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.json.JSONException;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class LoanProfileLookupTest {
    private static final String LOAN_UUID = "00000000-0000-4000-8000-000000000001";
    private static final String VENDOR_KEY_UUID = "00000000-0000-4000-8000-000000000002";

    @Test
    public void emptyLoanListingDoesNotConfirmDeletion() throws JSONException {
        for (String body : new String[]{"[]", "{\"data\":[]}"}) {
            EmiServer.LoanLookup lookup = EmiServer.parseLoanLookup(body, LOAN_UUID);

            assertEquals(EmiServer.CustomerPresence.UNKNOWN, lookup.presence);
            assertNull(lookup.details);
        }
    }

    @Test
    public void explicitDetailReplyAndEmptyFallbackConfirmDeletion() throws JSONException {
        boolean missing = EmiServer.explicitlyReportsMissingLoan(
                404, "{\"msg\":\"Loan not found.\"}");
        assertEquals(EmiServer.CustomerPresence.MISSING,
                EmiServer.parseLoanLookup("[]", LOAN_UUID, missing).presence);

        String matchingLoan = "[{\"uuid\":\"" + LOAN_UUID + "\"}]";
        assertEquals(EmiServer.CustomerPresence.PRESENT,
                EmiServer.parseLoanLookup(matchingLoan, LOAN_UUID, missing).presence);
    }

    @Test
    public void generic404AndAuthenticationFailureCannotConfirmDeletion() throws JSONException {
        for (int code : new int[]{401, 404, 422}) {
            boolean missing = EmiServer.explicitlyReportsMissingLoan(code, "{\"message\":\"Not found.\"}");
            assertEquals(EmiServer.CustomerPresence.UNKNOWN,
                    EmiServer.parseLoanLookup("[]", LOAN_UUID, missing).presence);
        }
        boolean missing = EmiServer.explicitlyReportsMissingLoan(
                401, "{\"message\":\"Loan not found.\"}");
        assertEquals(EmiServer.CustomerPresence.UNKNOWN,
                EmiServer.parseLoanLookup("[]", LOAN_UUID, missing).presence);
    }

    @Test
    public void cachedServerInstallmentsIdentifyTheLoanBehindALegacyVendorKey() {
        String first = "{\"emi_no\":1,\"loans_id\":\"" + LOAN_UUID + "\"}";
        String second = "{\"emi_no\":2,\"loans_id\":\"" + LOAN_UUID + "\"}";
        assertEquals(LOAN_UUID, EmiPolicy.cachedLoanUuid("[" + first + "," + second + "]"));
        assertEquals("", EmiPolicy.cachedLoanUuid(
                "[" + first + "," + second.replace(LOAN_UUID, VENDOR_KEY_UUID) + "]"));
        assertEquals("", EmiPolicy.cachedLoanUuid("[{\"emi_no\":1}]"));
    }

    @Test
    public void unrelatedLoanDoesNotConfirmDeletion() throws JSONException {
        String body = "[{\"uuid\":\"" + LOAN_UUID + "\"}]";

        EmiServer.LoanLookup lookup = EmiServer.parseLoanLookup(body, VENDOR_KEY_UUID);

        assertEquals(EmiServer.CustomerPresence.UNKNOWN, lookup.presence);
    }

    @Test
    public void findsLoanByLoanUuidOrLegacyVendorKey() throws JSONException {
        String body = "[{\"uuid\":\"" + LOAN_UUID
                + "\",\"vendorkeys_id\":\"" + VENDOR_KEY_UUID + "\"}]";

        assertEquals(EmiServer.CustomerPresence.PRESENT,
                EmiServer.parseLoanLookup(body, LOAN_UUID).presence);
        assertEquals(EmiServer.CustomerPresence.PRESENT,
                EmiServer.parseLoanLookup(body, VENDOR_KEY_UUID).presence);
    }
}
