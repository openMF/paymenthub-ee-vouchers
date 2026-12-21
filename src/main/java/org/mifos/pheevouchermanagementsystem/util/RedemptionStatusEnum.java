package org.mifos.pheevouchermanagementsystem.util;

public enum RedemptionStatusEnum {

    /**
     * OUTCOME_UNKNOWN (PHEE-578): the payment may still complete, so the voucher stays used and the source must not
     * treat the redemption as failed (by issuing another voucher, say) until an operator has checked the payment.
     */
    FAILURE("00"), SUCCESS("01"), OUTCOME_UNKNOWN("02");

    private final String value;

    RedemptionStatusEnum(String value) {
        this.value = value;
    }

    public String getValue() {
        return this.value;
    }
}
