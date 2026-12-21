package org.mifos.pheevouchermanagementsystem.util;

public enum PaymentModalityEnum {

    // The GovStack Payments BB codes (spec 7.1), as account-mapper stores and answers them: 00 bank account, 01 mobile
    // money, 02 voucher, 03 digital wallet, 04 proxy. They were 0, 1 and 2, so no looked-up modality matched and the
    // payee's identifier type was null (PHEE-578).
    ACCOUNT_ID("00"), MSISDN("01"), VOUCHER("02"), WALLET_ID("03"), VIRTUAL_ADDRESS("04");

    private final String value;

    PaymentModalityEnum(String value) {
        this.value = value;
    }

    public static String getValueByKey(String key) {
        for (PaymentModalityEnum pair : values()) {
            if (pair.name().equalsIgnoreCase(key)) {
                return pair.getValue();
            }
        }
        return null;
    }

    public static String getKeyByValue(String value) {
        for (PaymentModalityEnum pair : values()) {
            if (pair.getValue().equalsIgnoreCase(value)) {
                return pair.name();
            }
        }
        return null;
    }

    public String getValue() {
        return this.value;
    }
}
