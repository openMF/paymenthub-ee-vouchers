package org.mifos.pheevouchermanagementsystem.data;

/**
 * The source's callback when a voucher batch isn't created: the request and batch it answers, {@code status}
 * {@code FAILED}, and why. Its IDs are named as in {@link CallbackRequestDTO}, the callback for a created batch.
 */
public record VoucherCreationFailedDTO(String requestID, String batchID, String status, String reason) {
}
