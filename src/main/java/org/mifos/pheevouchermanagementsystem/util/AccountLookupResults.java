package org.mifos.pheevouchermanagementsystem.util;

import static org.mifos.pheevouchermanagementsystem.camel.config.CamelProperties.PAYEE_PARTY_ID;
import static org.mifos.pheevouchermanagementsystem.camel.config.CamelProperties.PAYEE_PARTY_ID_TYPE;
import static org.mifos.pheevouchermanagementsystem.util.PaymentModalityEnum.getKeyByValue;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.ACCOUNT_LOOKUP_FAILED;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.PARTY_LOOKUP_FSP_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.TENANT_ID;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.mifos.pheevouchermanagementsystem.data.AccountLookupResponseDTO;
import org.mifos.pheevouchermanagementsystem.data.PaymentModalityDTO;

/**
 * The workflow variables an account lookup's answer gives. account-mapper answers a payee it can't find or validate
 * with an empty modality list (isValidated false): that's accountLookupFailed, not an IndexOutOfBounds that left the
 * voucher flow waiting (PHEE-510).
 */
public final class AccountLookupResults {

    /**
     * vouchers' route for account-mapper's answer: {@code PUT /accountLookup/Callback} ({@code AccountLookupRoute}).
     */
    public static final String CALLBACK_PATH = "/accountLookup/Callback";
    /** The modalities connector-channel can pay to; the others (voucher, wallet, virtual address) it can't. */
    static final Set<String> PAYABLE = Set.of("ACCOUNT_ID", "MSISDN");

    private AccountLookupResults() {}

    /**
     * The callback URL vouchers gives account-mapper: {@code account-lookup.callback-url} when it's set, else its own
     * address ({@code voucher.hostname}) and {@link #CALLBACK_PATH}. The route is served on the Camel port (5050), so
     * where {@code voucher.hostname} names the Spring port, as in Gazelle, the setting is needed. It was
     * account-mapper's own address and a path nobody serves, so the answer never came back and redemption waited for
     * ever (PHEE-578).
     */
    public static String callbackUrl(String configured, String voucherHostname) {
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        String host = voucherHostname.endsWith("/") ? voucherHostname.substring(0, voucherHostname.length() - 1) : voucherHostname;
        return host + CALLBACK_PATH;
    }

    /**
     * Whether account-mapper took the lookup request: any 2xx (it answers 202 and calls back). Anything else, or no
     * status at all (it couldn't be reached), means no callback will come.
     */
    public static boolean accepted(Object httpStatus) {
        if (httpStatus == null) {
            return false;
        }
        try {
            int status = Integer.parseInt(httpStatus.toString().trim());
            return status >= 200 && status < 300;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public static boolean failed(AccountLookupResponseDTO response) {
        List<PaymentModalityDTO> modalities = response.getPaymentModalityList();
        return modalities == null || modalities.isEmpty() || Boolean.FALSE.equals(response.getIsValidated());
    }

    public static Map<String, Object> variables(AccountLookupResponseDTO response) {
        Map<String, Object> variables = new HashMap<>();
        if (failed(response)) {
            variables.put(ACCOUNT_LOOKUP_FAILED, true);
            return variables;
        }
        PaymentModalityDTO modality = response.getPaymentModalityList().get(0);
        String identifierType = getKeyByValue(modality.getPaymentModality());
        if (identifierType == null || !PAYABLE.contains(identifierType)) {
            // a voucher, wallet or virtual address: Payment Hub can't pay to it, so say so now, while the voucher can
            // still be used again, not when the transfer is refused (PHEE-578)
            variables.put(ACCOUNT_LOOKUP_FAILED, true);
            variables.put(TransferStatusCheck.FAILURE_REASON,
                    "The payee is registered for payment modality " + modality.getPaymentModality() + ", which Payment Hub can't pay to");
            return variables;
        }
        variables.put(ACCOUNT_LOOKUP_FAILED, false);
        variables.put(PAYEE_PARTY_ID, modality.getFinancialAddress());
        variables.put(PAYEE_PARTY_ID_TYPE, identifierType);
        variables.put(TENANT_ID, modality.getBankingInstitutionCode());
        // the payee's bank, which the transfer and its status check name; set here, so a lookup answered by callback
        // sets it as well as one answered at once (PHEE-578)
        variables.put(PARTY_LOOKUP_FSP_ID, modality.getBankingInstitutionCode());
        return variables;
    }
}
