package com.renukai.emilock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.text.DateFormat;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

final class EmiGracePeriod {
    static final int DEFAULT_GRACE_DAYS = 2;
    private static final TimeZone LOAN_TIME_ZONE = TimeZone.getTimeZone("Asia/Kolkata");
    private static final String[] DATE_PATTERNS = {
            "yyyy-MM-dd", "dd/MM/yyyy", "dd-MM-yyyy", "yyyy/MM/dd", "dd MMM yyyy", "MMM dd, yyyy"
    };

    enum Phase { UNKNOWN, CURRENT, REMINDER, ENFORCE }

    static final Assessment UNKNOWN = new Assessment(Phase.UNKNOWN, 0, 0, Collections.emptyList());

    static final class Installment {
        final String number;
        final long dueAt;
        final BigDecimal amountDue;
        final BigDecimal scheduledAmount;

        Installment(String number, long dueAt, BigDecimal amountDue, BigDecimal scheduledAmount) {
            this.number = number;
            this.dueAt = dueAt;
            this.amountDue = amountDue;
            this.scheduledAmount = scheduledAmount;
        }
    }

    static final class Assessment {
        final Phase phase;
        final long enforceAt;
        final long today;
        final List<Installment> triggeringInstallments;

        Assessment(Phase phase, long enforceAt, long today, List<Installment> installments) {
            this.phase = phase;
            this.enforceAt = enforceAt;
            this.today = today;
            this.triggeringInstallments = Collections.unmodifiableList(installments);
        }

        boolean protectsAccess() {
            return phase == Phase.REMINDER || phase == Phase.UNKNOWN;
        }
    }

    private EmiGracePeriod() { }

    static Assessment assess(String raw, long now) {
        return assess(raw, now, DEFAULT_GRACE_DAYS);
    }

    static Assessment assess(String raw, long now, int graceDays) {
        try {
            JSONArray installments = new JSONArray(raw);
            if (installments.length() == 0) return UNKNOWN;

            Calendar today = Calendar.getInstance(LOAN_TIME_ZONE);
            today.setTimeInMillis(now);
            today.set(Calendar.HOUR_OF_DAY, 0);
            today.set(Calendar.MINUTE, 0);
            today.set(Calendar.SECOND, 0);
            today.set(Calendar.MILLISECOND, 0);
            long dayStart = today.getTimeInMillis();

            long earliestDeadline = Long.MAX_VALUE;
            List<Installment> reminders = new ArrayList<>();
            List<Installment> pastGrace = new ArrayList<>();
            boolean incomplete = false;
            for (int i = 0; i < installments.length(); i++) {
                JSONObject emi = installments.optJSONObject(i);
                if (emi == null) {
                    incomplete = true;
                    continue;
                }
                String status = firstValue(emi, "status", "state", "payment_status", "emi_status")
                        .toLowerCase(Locale.ROOT);
                if (isPaidStatus(status) || "cancelled".equals(status) || "canceled".equals(status)) continue;

                BigDecimal balance = parseAmount(firstValue(emi, "pending_amount", "pendingAmount",
                        "pending", "balance", "remaining_amount"));
                if (balance != null && balance.signum() <= 0) continue;
                boolean markedOverdue = "overdue".equals(status) || "late".equals(status);
                boolean outstanding = markedOverdue || "pending".equals(status) || "unpaid".equals(status)
                        || "due".equals(status) || "partial".equals(status)
                        || "partially_paid".equals(status) || balance != null;
                String number = firstValue(emi, "emi_no", "emi_number", "installment_no", "no");
                Date due = parseDueDate(firstValue(emi, "due_date", "dueDate", "date", "payment_date", "emi_date"));
                if (due != null && due.getTime() >= dayStart) continue;
                if (due == null || !outstanding) {
                    incomplete = true;
                    if (markedOverdue && due == null) {
                        reminders.add(paymentDetails(emi, number, 0, balance));
                    }
                    continue;
                }

                Calendar deadline = Calendar.getInstance(LOAN_TIME_ZONE);
                deadline.setTime(due);
                // The due date stays available, followed by the configured calendar days.
                deadline.add(Calendar.DAY_OF_MONTH, 1);
                deadline.add(Calendar.DAY_OF_MONTH, graceDays);
                long enforceAt = deadline.getTimeInMillis();
                earliestDeadline = Math.min(earliestDeadline, enforceAt);
                Installment installment = paymentDetails(emi, number, due.getTime(), balance);
                (now >= enforceAt ? pastGrace : reminders).add(installment);
            }

            if (!pastGrace.isEmpty()) {
                pastGrace.sort(Comparator.comparingLong(emi -> emi.dueAt));
                return new Assessment(Phase.ENFORCE, earliestDeadline, dayStart, pastGrace);
            }
            if (!reminders.isEmpty()) {
                reminders.sort(Comparator.comparingLong(emi -> emi.dueAt > 0 ? emi.dueAt : Long.MAX_VALUE));
                long enforceAt = earliestDeadline == Long.MAX_VALUE ? 0 : earliestDeadline;
                return new Assessment(Phase.REMINDER, enforceAt, dayStart, reminders);
            }
            return incomplete ? UNKNOWN
                    : new Assessment(Phase.CURRENT, 0, dayStart, Collections.emptyList());
        } catch (JSONException ignored) {
            return UNKNOWN;
        }
    }

    static boolean allInstallmentsPaid(JSONArray installments, int expectedCount) {
        if (expectedCount <= 0 || installments.length() != expectedCount) return false;

        Set<Integer> numbers = new HashSet<>();
        for (int i = 0; i < installments.length(); i++) {
            JSONObject installment = installments.optJSONObject(i);
            if (installment == null) return false;

            String status = firstValue(installment, "status", "state", "payment_status", "emi_status")
                    .toLowerCase(Locale.ROOT);
            if (!isPaidStatus(status)) return false;

            String number = firstValue(installment, "emi_no", "emi_number", "installment_no", "no");
            try {
                int installmentNumber = Integer.parseInt(number);
                if (installmentNumber < 1 || installmentNumber > expectedCount
                        || !numbers.add(installmentNumber)) return false;
            } catch (NumberFormatException ignored) {
                return false;
            }

            String balance = firstValue(installment, "pending_amount", "pendingAmount",
                    "pending", "balance", "remaining_amount");
            if (!balance.isEmpty() && !"null".equalsIgnoreCase(balance)) {
                BigDecimal outstanding = parseAmount(balance);
                if (outstanding == null || outstanding.signum() != 0) return false;
            }
        }
        return true;
    }

    private static boolean isPaidStatus(String status) {
        return "paid".equals(status) || "complete".equals(status) || "completed".equals(status);
    }

    static String formatDueDate(long timestamp) {
        DateFormat format = DateFormat.getDateInstance(DateFormat.MEDIUM);
        format.setTimeZone(LOAN_TIME_ZONE);
        return format.format(new Date(timestamp));
    }

    static String formatDeadline(long timestamp) {
        SimpleDateFormat format = new SimpleDateFormat("d MMM yyyy, h:mm a z", Locale.getDefault());
        format.setTimeZone(LOAN_TIME_ZONE);
        return format.format(new Date(timestamp));
    }

    private static Date parseDueDate(String value) {
        if (value.isEmpty()) return null;
        boolean isoTimestamp = value.length() > 10
                && (value.charAt(10) == 'T' || value.charAt(10) == ' ')
                && value.charAt(4) == '-' && value.charAt(7) == '-';
        String dateText = isoTimestamp ? value.substring(0, 10) : value;
        for (String pattern : DATE_PATTERNS) {
            SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
            format.setTimeZone(LOAN_TIME_ZONE);
            format.setLenient(false);
            ParsePosition position = new ParsePosition(0);
            Date parsed = format.parse(dateText, position);
            if (parsed != null && position.getIndex() == dateText.length()) return parsed;
        }
        return null;
    }

    private static Installment paymentDetails(JSONObject emi, String number, long dueAt, BigDecimal balance) {
        BigDecimal scheduledAmount = parseAmount(firstValue(emi,
                "emi_amount", "emiAmount", "amount", "installment_amount"));
        if (scheduledAmount != null && scheduledAmount.signum() <= 0) scheduledAmount = null;

        if (balance == null && scheduledAmount != null) {
            BigDecimal paid = parseAmount(firstValue(emi, "paid_amount", "paidAmount", "paid", "amount_paid"));
            if (paid != null && paid.signum() >= 0 && paid.compareTo(scheduledAmount) < 0) {
                return new Installment(number, dueAt, scheduledAmount.subtract(paid), scheduledAmount);
            }
        }
        return new Installment(number, dueAt, balance, scheduledAmount);
    }

    static BigDecimal parseAmount(String value) {
        if (value.isEmpty()) return null;
        try {
            return new BigDecimal(value.replace("₹", "").replace(",", "").trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String firstValue(JSONObject emi, String... keys) {
        for (String key : keys) {
            String value = emi.optString(key, "").trim();
            if (!value.isEmpty() && !"null".equalsIgnoreCase(value)) return value;
        }
        return "";
    }
}
