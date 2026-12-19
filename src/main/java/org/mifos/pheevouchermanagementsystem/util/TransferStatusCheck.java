package org.mifos.pheevouchermanagementsystem.util;

import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * What one {@code check-transfer-status} poll means for the redeem workflow (PHEE-578). The workflow polls again while
 * {@code transactionCompleted} is false and {@code retry < maxRetry}; otherwise a completed transfer goes to the
 * success callback and anything else to {@code send-failure-voucher}.
 *
 * <ul>
 * <li>COMPLETED: paid.</li>
 * <li>FAILED or EXCEPTION: not paid. Polling stops, and the voucher can be used again.</li>
 * <li>Anything else (no transfer found yet, IN_PROGRESS, UNKNOWN): poll again. When the polls run out the outcome is
 * unknown, and the voucher stays UTILIZED: the transfer may still complete, and re-activating it could pay twice.</li>
 * </ul>
 *
 * <p>
 * Before, every status but COMPLETED re-activated the voucher at once and didn't count as a poll, so an IN_PROGRESS
 * transfer was polled for ever with its voucher ACTIVE again.
 * </p>
 */
public final class TransferStatusCheck {

    public static final String TRANSACTION_COMPLETED = "transactionCompleted";
    public static final String RETRY = "retry";
    public static final String OUTCOME_UNKNOWN = "transferOutcomeUnknown";
    public static final String FAILURE_REASON = "redemptionFailureReason";

    private TransferStatusCheck() {}

    /** The status in operations' {@code /api/v1/transfers} page, or null when it lists no transfer. */
    public static String status(String operationsResponse) {
        JSONObject page = new JSONObject(operationsResponse);
        JSONArray content = page.optJSONArray("content");
        if (content == null || content.isEmpty()) {
            return null;
        }
        String status = content.getJSONObject(0).optString("status", "");
        return status.isBlank() ? null : status;
    }

    /**
     * @param status
     *            the transfer's status in operations, or null when no transfer is found yet
     * @param retry
     *            the polls made before this one
     */
    public static Map<String, Object> variables(String status, int retry, int maxRetry) {
        Map<String, Object> variables = new HashMap<>();
        variables.put(TRANSACTION_COMPLETED, false);
        if ("COMPLETED".equals(status)) {
            variables.put(TRANSACTION_COMPLETED, true);
            variables.put("status", status);
            variables.put(RETRY, retry);
            return variables;
        }
        if ("FAILED".equals(status) || "EXCEPTION".equals(status)) {
            variables.put(RETRY, maxRetry);
            variables.put(OUTCOME_UNKNOWN, false);
            variables.put(FAILURE_REASON, "The payment failed (" + status + ")");
            return variables;
        }
        int polls = retry + 1;
        variables.put(RETRY, polls);
        if (polls >= maxRetry) {
            variables.put(OUTCOME_UNKNOWN, true);
            variables.put(FAILURE_REASON, "The payment's outcome is unknown after " + polls + " checks ("
                    + (status == null ? "no transfer found" : status) + "): the voucher stays used until an operator checks it");
        }
        return variables;
    }
}
