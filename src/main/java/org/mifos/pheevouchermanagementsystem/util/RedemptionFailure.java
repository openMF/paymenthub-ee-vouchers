package org.mifos.pheevouchermanagementsystem.util;

import java.util.Map;

/**
 * {@code send-failure-voucher}: what a failed redemption does to the voucher, and what the source is told (PHEE-578).
 * The workflow reaches it when the payee isn't found, when the payment fails, or when the payment's outcome is still
 * unknown after the last status check.
 */
public final class RedemptionFailure {

    private RedemptionFailure() {}

    /** Whether the voucher can be used again: not when the payment may still complete. */
    public static boolean reactivate(Map<String, Object> variables) {
        return !Boolean.TRUE.equals(variables.get(TransferStatusCheck.OUTCOME_UNKNOWN));
    }

    /** Why the redemption failed, for the source's callback. */
    public static String reason(Map<String, Object> variables) {
        Object reason = variables.get(TransferStatusCheck.FAILURE_REASON);
        if (reason != null) {
            return reason.toString();
        }
        if (Boolean.TRUE.equals(variables.get("accountLookupFailed"))) {
            return "The payee isn't registered for payments";
        }
        return "Voucher redemption failed";
    }
}
