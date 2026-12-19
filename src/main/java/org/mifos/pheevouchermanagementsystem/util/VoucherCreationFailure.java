package org.mifos.pheevouchermanagementsystem.util;

import java.util.Map;
import java.util.Objects;
import org.mifos.pheevouchermanagementsystem.data.VoucherCreationFailedDTO;

/**
 * {@code create-vouchers} when the payer's bank didn't authorize the batch: what the source is told. The callback used
 * to be the plain text {@code Voucher Creation Failed!}, which isn't JSON and gave no reason (PHEE-578).
 */
public final class VoucherCreationFailure {

    public static final String FAILED = "FAILED";

    private VoucherCreationFailure() {}

    /** The callback body for a batch that wasn't created. */
    public static VoucherCreationFailedDTO callback(Map<String, Object> variables) {
        return new VoucherCreationFailedDTO(text(variables.get("requestId")), text(variables.get("batchId")), FAILED, reason(variables));
    }

    /** The authorizer's reason when it gave one. */
    static String reason(Map<String, Object> variables) {
        String reason = text(variables.get("authorizationReason"));
        if (reason != null && !reason.isBlank()) {
            return "The payer's bank didn't authorize the batch: " + reason;
        }
        return "The payer's bank didn't authorize the batch";
    }

    private static String text(Object value) {
        return Objects.toString(value, null);
    }
}
