package org.mifos.pheevouchermanagementsystem.util;

import java.util.Map;

/**
 * {@code send-failure-voucher}: what a failed redemption does to the voucher, and what the source is told (PHEE-578).
 * The workflow reaches it when the payee isn't found, when the payment fails, or when the payment's outcome is still
 * unknown after the last status check.
 */
public final class RedemptionFailure {

    /** Set by connector-channel's {@code call-transfer-API}: false when it refused the transfer and started nothing. */
    public static final String TRANSFER_STARTED = "transferStarted";
    /** Why connector-channel started no transfer. */
    public static final String TRANSFER_FAILURE_REASON = "transferFailureReason";

    private RedemptionFailure() {}

    /**
     * Whether the voucher can be used again: only when it's known that nothing was paid. That is: the payee wasn't
     * found, connector-channel started no transfer, or the transfer failed. Anything else, a path not listed here
     * included, keeps the voucher used, because re-opening a voucher whose payment may complete could pay it twice.
     */
    public static boolean reactivate(Map<String, Object> variables) {
        return Boolean.TRUE.equals(variables.get("accountLookupFailed")) || Boolean.FALSE.equals(variables.get(TRANSFER_STARTED))
                || Boolean.FALSE.equals(variables.get(TransferStatusCheck.OUTCOME_UNKNOWN));
    }

    /** Why the redemption failed, for the source's callback. */
    public static String reason(Map<String, Object> variables) {
        Object reason = variables.get(TransferStatusCheck.FAILURE_REASON);
        if (reason != null) {
            return reason.toString();
        }
        if (Boolean.FALSE.equals(variables.get(TRANSFER_STARTED))) {
            Object why = variables.get(TRANSFER_FAILURE_REASON);
            return "The payment wasn't made" + (why == null ? "" : ": " + why);
        }
        if (Boolean.TRUE.equals(variables.get("accountLookupFailed"))) {
            return "The payee isn't registered for payments";
        }
        return "Voucher redemption failed";
    }
}
