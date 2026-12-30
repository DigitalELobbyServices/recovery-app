package com.renukai.emilock;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

import androidx.core.app.NotificationManagerCompat;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.firebase.messaging.RemoteMessage;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class EmiWorkflowTest {
    private static final long DEC_25_IN_IST = 1798137000000L;
    private static final long DAY = 24L * 60 * 60 * 1000L;
    private static final String OFFLINE_PREFS = "emilock_offline_protection";
    private static final String CUSTOMER_UUID = "00000000-0000-4000-8000-000000000001";
    private static final String OTHER_CUSTOMER_UUID = "00000000-0000-4000-8000-000000000002";
    private static final String PENDING_SCHEDULE =
            "[{\"emi_no\":\"1\",\"due_date\":\"2026-12-25\",\"status\":\"pending\","
                    + "\"pending_amount\":\"125.00\"}]";

    private static final class TestContext extends ContextWrapper {
        final String prefix = "emi_workflow_test_" + UUID.randomUUID() + "_";
        final Set<String> createdPreferences = new HashSet<>();
        Intent launched;

        TestContext(Context base) {
            super(base);
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            String key = prefix + name;
            createdPreferences.add(key);
            return super.getSharedPreferences(key, mode);
        }

        @Override
        public Object getSystemService(String name) {
            if (Context.DEVICE_POLICY_SERVICE.equals(name) || Context.LOCATION_SERVICE.equals(name)) {
                return null;
            }
            return super.getSystemService(name);
        }

        @Override
        public void startActivity(Intent intent) {
            launched = intent;
        }
    }

    private TestContext context;

    @Before
    public void startWithTestLoan() {
        context = new TestContext(InstrumentationRegistry.getInstrumentation().getTargetContext());
        EmiPolicy.saveProfile(context, "Test customer", "Test device", "125", "0", "125",
                "1", "2026-12-25", "2027-01-25", UUID.randomUUID().toString(), "", "", "");
    }

    @After
    public void removeTestPreferences() {
        for (String name : context.createdPreferences) {
            context.getBaseContext().deleteSharedPreferences(name);
        }
    }

    @Test
    public void firebaseDataAlertAppearsInTheNotificationTray() {
        Context app = context.getBaseContext();
        assumeTrue(NotificationManagerCompat.from(app).areNotificationsEnabled());

        String messageId = "emi-test-" + UUID.randomUUID();
        String title = "EMI reminder";
        String body = "Your installment is due.";
        RemoteMessage message = new RemoteMessage.Builder("test")
                .setMessageId(messageId)
                .addData("title", title)
                .addData("body", body)
                .build();
        NotificationManager manager = app.getSystemService(NotificationManager.class);

        try {
            EmiPushNotificationService.display(app, message);
            long deadline = SystemClock.elapsedRealtime() + 3_000;
            do {
                for (StatusBarNotification posted : manager.getActiveNotifications()) {
                    if (messageId.equals(posted.getTag())) {
                        Notification alert = posted.getNotification();
                        assertEquals(title, String.valueOf(alert.extras.getCharSequence(Notification.EXTRA_TITLE)));
                        assertEquals(body, String.valueOf(alert.extras.getCharSequence(Notification.EXTRA_TEXT)));
                        return;
                    }
                }
                SystemClock.sleep(100);
            } while (SystemClock.elapsedRealtime() < deadline);
            org.junit.Assert.fail("Firebase data alert did not appear in the notification tray");
        } finally {
            manager.cancel(messageId, EmiPushNotificationService.NOTIFICATION_ID);
        }
    }

    @Test
    public void pendingInstallmentUsesTwoFullGraceDaysAfterDueDay() {
        assertEquals(EmiGracePeriod.Phase.CURRENT, assessment(0).phase);
        assertEquals(EmiGracePeriod.Phase.REMINDER, assessment(1).phase);
        assertEquals(EmiGracePeriod.Phase.REMINDER, assessment(2).phase);
        assertEquals(DEC_25_IN_IST + 3 * DAY, assessment(2).enforceAt);
        assertEquals(EmiGracePeriod.Phase.ENFORCE, assessment(3).phase);
        assertEquals("1", assessment(3).triggeringInstallments.get(0).number);
    }

    @Test
    public void requestsPaymentScreenDuringGraceAndAfterGrace() {
        onMain(() -> {
            assertNull(LockActivity.getInstance());
            EmiSync.updateInstallmentScreen(context, assessment(0));
            assertNull(context.launched);
            assertFalse(EmiPolicy.isPending(context));

            EmiSync.updateInstallmentScreen(context, assessment(1));
            assertLockActivityRequested();
            assertFalse(EmiPolicy.isPending(context));

            EmiPolicy.markGraceReminderShown(context, assessment(1).today);
            context.launched = null;
        });

        SystemClock.sleep(2_100);
        onMain(() -> {
            EmiSync.updateInstallmentScreen(context, assessment(1));
            assertNull(context.launched);

            EmiSync.updateInstallmentScreen(context, assessment(3));
            assertLockActivityRequested();
            assertTrue(EmiPolicy.isPending(context));

            context.launched = null;
            EmiGracePeriod.Assessment paid = EmiGracePeriod.assess(
                    PENDING_SCHEDULE.replace("\"pending\"", "\"paid\""), DEC_25_IN_IST + 3 * DAY);
            EmiSync.updateInstallmentScreen(context, paid);
            assertFalse(EmiPolicy.isPending(context));
            assertNull(context.launched);
        });
    }

    @Test
    public void otherOverdueInstallmentStillRequiresPayment() {
        String schedule = "[{\"emi_no\":\"1\",\"due_date\":\"2026-12-24\",\"status\":\"paid\"},"
                + "{\"emi_no\":\"2\",\"due_date\":\"2026-12-25\",\"status\":\"pending\","
                + "\"pending_amount\":\"25.00\"}]";
        EmiGracePeriod.Assessment result = EmiGracePeriod.assess(schedule, DEC_25_IN_IST + 3 * DAY);

        assertEquals(EmiGracePeriod.Phase.ENFORCE, result.phase);
        assertEquals(1, result.triggeringInstallments.size());
        assertEquals("2", result.triggeringInstallments.get(0).number);
        assertEquals("25.00", result.triggeringInstallments.get(0).amountDue.toString());
    }

    @Test
    public void offlineTimerExpiresAfterTwoDaysAndSuccessfulServerContactResetsIt() {
        SharedPreferences offline = context.getSharedPreferences(OFFLINE_PREFS, Context.MODE_PRIVATE);
        setOfflineSince(offline, 21L * 60L * 1000L);
        offline.edit().putBoolean("offline_locked", true).apply();

        assertFalse(OfflineProtection.isLocked(context));
        assertFalse(OfflineProtection.checkAndLockIfExpired(context, assessment(0)));
        assertFalse(offline.getBoolean("offline_locked", false));

        setOfflineSince(offline, 2L * DAY - 60_000L);
        assertFalse(OfflineProtection.checkAndLockIfExpired(context, assessment(0)));

        setOfflineSince(offline, 2L * DAY + 60_000L);
        assertTrue(OfflineProtection.checkAndLockIfExpired(context, assessment(0)));
        assertTrue(OfflineProtection.isLocked(context));

        setOfflineSince(offline, -60_000L);
        assertTrue(OfflineProtection.isLocked(context));
        assertTrue(OfflineProtection.checkAndLockIfExpired(context, assessment(0)));

        OfflineProtection.recordSuccessfulServerResponse(context);
        assertFalse(OfflineProtection.isLocked(context));
        assertFalse(OfflineProtection.checkAndLockIfExpired(context, assessment(0)));
    }

    @Test
    public void offlineTimerDefersDuringGraceOrUnknownSchedule() {
        SharedPreferences offline = context.getSharedPreferences(OFFLINE_PREFS, Context.MODE_PRIVATE);
        setOfflineSince(offline, OfflineProtection.GRACE_PERIOD_MS + 60_000L);

        assertTrue(OfflineProtection.checkAndLockIfExpired(context, assessment(0)));
        assertFalse(OfflineProtection.checkAndLockIfExpired(context, assessment(1)));
        assertFalse(OfflineProtection.isLocked(context));
        assertFalse(OfflineProtection.checkAndLockIfExpired(context, EmiGracePeriod.UNKNOWN));
    }

    @Test
    public void clearedRegistrationSkipsPaymentCheckAndOfflineLock() {
        SharedPreferences offline = context.getSharedPreferences(OFFLINE_PREFS, Context.MODE_PRIVATE);
        setOfflineSince(offline, OfflineProtection.GRACE_PERIOD_MS + 60_000L);
        assertTrue(OfflineProtection.checkAndLockIfExpired(context, assessment(0)));
        EmiPolicy.setLastCheckTime(context, DEC_25_IN_IST);
        EmiPolicy.clearRegistration(context);

        assertEquals(EmiServer.Result.NOT_REGISTERED, EmiSync.checkBlocking(context).result);
        assertEquals(DEC_25_IN_IST, EmiPolicy.getLastCheckTime(context));
        assertFalse(OfflineProtection.isLocked(context));
        assertFalse(OfflineProtection.checkAndLockIfExpired(context, EmiGracePeriod.UNKNOWN));
    }

    @Test
    public void reportsRequireAnEligibleDeviceAndMatchingCustomer() throws Exception {
        assertFalse(CallLogHistory.isEnabled(context));
        assertNull(CallLogHistory.readLastCallInfo(context));

        JSONObject payload = new JSONObject();
        DeviceLocationHistory.addCoordinates(context, payload);
        assertFalse(payload.has("latitude"));
        assertFalse(payload.has("longitude"));

        String generation = EmiPolicy.profileGeneration(context);
        long callAt = DEC_25_IN_IST;
        assertEquals(CUSTOMER_UUID, EmiPolicy.resolveCallLogCustomer(context, generation, CUSTOMER_UUID, callAt));
        assertEquals("", EmiPolicy.resolveCallLogCustomer(context, generation, OTHER_CUSTOMER_UUID, callAt));
        EmiPolicy.recordCallLogUpload(context, generation, callAt);
        assertEquals("", EmiPolicy.resolveCallLogCustomer(context, generation, CUSTOMER_UUID, callAt));
    }

    @Test
    public void policyCompletionRequiresEveryInstallmentOnTheRegisteredLoan() throws JSONException {
        String generation = EmiPolicy.profileGeneration(context);
        String loanUuid = EmiPolicy.getProfileUuid(context);
        long partialRequest = EmiSync.nextSeq();

        JSONObject loan = new JSONObject().put("uuid", loanUuid).put("no_of_emis", "2")
                .put("emis", new JSONArray().put(installment(1, "paid", "0")));
        assertFalse(EmiPolicy.updateEmiScheduleFromRawJson(context, generation, partialRequest, loan.toString()));
        assertFalse(EmiPolicy.isLoanFullyPaid(context));

        JSONArray schedule = new JSONArray().put(installment(1, "paid", "0"))
                .put(installment(2, "pending", "125.00"));
        loan.put("emis", schedule);
        long pendingRequest = EmiSync.nextSeq();
        assertTrue(EmiPolicy.updateEmiScheduleFromRawJson(context, generation, pendingRequest, loan.toString()));
        assertEquals(EmiGracePeriod.Phase.CURRENT, EmiPolicy.assessInstallments(context).phase);
        assertFalse(EmiPolicy.isLoanFullyPaid(context));
        assertFalse(EmiPolicy.releaseFullyPaidLoan(context, generation, pendingRequest));

        schedule.put(1, installment(2, "paid", "0"));
        assertFalse(EmiPolicy.updateEmiScheduleFromRawJson(context, generation, partialRequest, loan.toString()));
        assertFalse(EmiPolicy.isLoanFullyPaid(context));

        long paidRequest = EmiSync.nextSeq();
        JSONObject wrapped = new JSONObject().put("data", loan);
        assertTrue(EmiPolicy.updateEmiScheduleFromRawJson(context, generation, paidRequest, wrapped.toString()));
        assertTrue(EmiPolicy.isLoanFullyPaid(context));
        assertFalse(EmiPolicy.releaseFullyPaidLoan(context, generation, pendingRequest));
        assertFalse(EmiPolicy.isReleased(context));
    }

    @Test
    public void updatedLoanGracePeriodReassessesAnOverdueEmi() throws JSONException {
        String generation = EmiPolicy.profileGeneration(context);
        JSONObject loan = new JSONObject().put("uuid", EmiPolicy.getProfileUuid(context))
                .put("no_of_emis", 1).put("emis", new JSONArray(PENDING_SCHEDULE));
        long afterDefaultGrace = DEC_25_IN_IST + 3 * DAY;
        long initialRequest = EmiSync.nextSeq();

        assertTrue(EmiPolicy.updateEmiScheduleFromRawJson(context, generation, initialRequest, loan.toString()));
        assertEquals(EmiGracePeriod.Phase.ENFORCE, EmiPolicy.assessInstallments(context, afterDefaultGrace).phase);

        loan.put("grace_period", 4);
        JSONObject wrapped = new JSONObject().put("data", loan);
        assertTrue(EmiPolicy.updateEmiScheduleFromRawJson(
                context, generation, EmiSync.nextSeq(), wrapped.toString()));
        EmiGracePeriod.Assessment reminder = EmiPolicy.assessInstallments(context, afterDefaultGrace);
        assertEquals(EmiGracePeriod.Phase.REMINDER, reminder.phase);
        assertEquals(DEC_25_IN_IST + 5 * DAY, reminder.enforceAt);
        assertEquals(EmiGracePeriod.Phase.ENFORCE, EmiPolicy.assessInstallments(context, reminder.enforceAt).phase);

        loan.put("grace_period", "0");
        assertFalse(EmiPolicy.updateEmiScheduleFromRawJson(context, generation, initialRequest, loan.toString()));
        loan.put("grace_period", -1);
        assertTrue(EmiPolicy.updateEmiScheduleFromRawJson(context, generation, EmiSync.nextSeq(), loan.toString()));
        loan.remove("grace_period");
        assertTrue(EmiPolicy.updateEmiScheduleFromRawJson(context, generation, EmiSync.nextSeq(), loan.toString()));
        assertEquals(EmiGracePeriod.Phase.REMINDER, EmiPolicy.assessInstallments(context, afterDefaultGrace).phase);

        loan.put("grace_period", "0");
        assertTrue(EmiPolicy.updateEmiScheduleFromRawJson(context, generation, EmiSync.nextSeq(), loan.toString()));
        assertEquals(EmiGracePeriod.Phase.ENFORCE,
                EmiPolicy.assessInstallments(context, DEC_25_IN_IST + DAY).phase);
    }

    @Test
    public void duplicateCancelledAndOutstandingInstallmentsCannotConfirmCompletion() throws JSONException {
        JSONArray schedule = new JSONArray().put(installment(1, "paid", "0"));
        assertFalse(EmiGracePeriod.allInstallmentsPaid(schedule, 2));
        assertFalse(EmiGracePeriod.allInstallmentsPaid(schedule, 0));
        assertFalse(EmiGracePeriod.allInstallmentsPaid(schedule.put(1, installment(1, "paid", "0")), 2));
        assertFalse(EmiGracePeriod.allInstallmentsPaid(schedule.put(1, installment(2, "cancelled", "0")), 2));
        assertFalse(EmiGracePeriod.allInstallmentsPaid(schedule.put(1, installment(2, "paid", "12.50")), 2));
        assertTrue(EmiGracePeriod.allInstallmentsPaid(schedule.put(1, installment(2, "paid", "0")), 2));
    }

    private static JSONObject installment(int number, String status, String pending) throws JSONException {
        return new JSONObject().put("emi_no", number).put("status", status)
                .put("pending_amount", pending).put("due_date", "2099-12-25");
    }

    private static EmiGracePeriod.Assessment assessment(int daysAfterDue) {
        return EmiGracePeriod.assess(PENDING_SCHEDULE, DEC_25_IN_IST + daysAfterDue * DAY);
    }

    private void assertLockActivityRequested() {
        assertNotNull(context.launched);
        assertNotNull(context.launched.getComponent());
        assertEquals(LockActivity.class.getName(), context.launched.getComponent().getClassName());
    }

    private static void setOfflineSince(SharedPreferences preferences, long elapsed) {
        preferences.edit().putLong("last_success_time", System.currentTimeMillis() - elapsed).apply();
    }

    private static void onMain(Runnable operation) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(operation);
    }
}
