package org.mifos.pheevouchermanagementsystem.util;

import static org.mifos.pheevouchermanagementsystem.camel.config.CamelProperties.PAYEE_PARTY_ID;
import static org.mifos.pheevouchermanagementsystem.camel.config.CamelProperties.PAYEE_PARTY_ID_TYPE;
import static org.mifos.pheevouchermanagementsystem.util.PaymentModalityEnum.getKeyByValue;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.ACCOUNT_LOOKUP_FAILED;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.TENANT_ID;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.mifos.pheevouchermanagementsystem.data.AccountLookupResponseDTO;
import org.mifos.pheevouchermanagementsystem.data.PaymentModalityDTO;

/**
 * The workflow variables an account lookup's answer gives. account-mapper answers a payee it can't find or validate
 * with an empty modality list (isValidated false): that's accountLookupFailed, not an IndexOutOfBounds that left the
 * voucher flow waiting (PHEE-510).
 */
public final class AccountLookupResults {

    private AccountLookupResults() {}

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
        variables.put(ACCOUNT_LOOKUP_FAILED, false);
        variables.put(PAYEE_PARTY_ID, modality.getFinancialAddress());
        variables.put(PAYEE_PARTY_ID_TYPE, getKeyByValue(modality.getPaymentModality()));
        variables.put(TENANT_ID, modality.getBankingInstitutionCode());
        return variables;
    }
}
