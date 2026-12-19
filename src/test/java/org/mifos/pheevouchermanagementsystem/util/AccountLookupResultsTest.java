package org.mifos.pheevouchermanagementsystem.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mifos.pheevouchermanagementsystem.data.AccountLookupResponseDTO;
import org.mifos.pheevouchermanagementsystem.data.PaymentModalityDTO;

/** PHEE-510 review: anything but a 2xx from account-mapper means no callback will come. */
class AccountLookupResultsTest {

    @Test
    void only2xxIsAccepted() {
        assertThat(AccountLookupResults.accepted(202)).isTrue();
        assertThat(AccountLookupResults.accepted("200")).isTrue();
        assertThat(AccountLookupResults.accepted(400)).isFalse();
        assertThat(AccountLookupResults.accepted(500)).isFalse();
        assertThat(AccountLookupResults.accepted(null)).isFalse();
        assertThat(AccountLookupResults.accepted("garbage")).isFalse();
    }

    /** PHEE-578: account-mapper calls back to vouchers' own route, not to itself. */
    @Test
    void theCallbackIsVouchersOwnRoute() {
        assertThat(AccountLookupResults.callbackUrl("", "http://paymenthub-ee-vouchers:80"))
                .isEqualTo("http://paymenthub-ee-vouchers:80/accountLookup/Callback");
        assertThat(AccountLookupResults.callbackUrl(null, "https://vouchers.sandbox.mifos.io/"))
                .isEqualTo("https://vouchers.sandbox.mifos.io/accountLookup/Callback");
        // the route is on the Camel port: where voucher.hostname is the Spring port, the setting names it
        assertThat(AccountLookupResults.callbackUrl("http://paymenthub-ee-vouchers:5050/accountLookup/Callback",
                "http://paymenthub-ee-vouchers:80")).isEqualTo("http://paymenthub-ee-vouchers:5050/accountLookup/Callback");
    }

    /** PHEE-578: a lookup answered by callback names the payee's bank too, as partyLookupFspId. */
    @Test
    void aFoundPayeeNamesThePayeesBank() {
        AccountLookupResponseDTO found = new AccountLookupResponseDTO("1", "payee",
                List.of(new PaymentModalityDTO("01", "254700000001", "greenbank")), true);
        Map<String, Object> variables = AccountLookupResults.variables(found);
        assertThat(variables).containsEntry("partyLookupFspId", "greenbank").containsEntry("accountLookupFailed", false)
                .containsEntry("payeePartyIdType", "MSISDN").containsEntry("payeePartyId", "254700000001");
    }

    @Test
    void aPayeeNotFoundNamesNoBank() {
        AccountLookupResponseDTO notFound = new AccountLookupResponseDTO("1", "payee", List.of(), false);
        assertThat(AccountLookupResults.variables(notFound)).containsEntry("accountLookupFailed", true)
                .doesNotContainKey("partyLookupFspId");
    }

    /**
     * PHEE-578: account-mapper's codes are GovStack's two-digit ones; Gazelle registers payees by bank account (00).
     */
    @Test
    void readsAccountMappersModalityCodes() {
        AccountLookupResponseDTO byAccount = new AccountLookupResponseDTO("1", "0495822412",
                List.of(new PaymentModalityDTO("00", "000000001", "bluebank")), true);
        assertThat(AccountLookupResults.variables(byAccount)).containsEntry("payeePartyIdType", "ACCOUNT_ID")
                .containsEntry("payeePartyId", "000000001").containsEntry("partyLookupFspId", "bluebank");
    }

    /**
     * PHEE-578: a payee registered as a wallet (03) was looked up, then connector-channel couldn't name the identifier
     * type, and the redemption stopped at an incident with the voucher used.
     */
    @Test
    void aModalityPaymentHubCantPayToIsALookupFailure() {
        for (String code : List.of("02", "03", "04", "99")) {
            AccountLookupResponseDTO wallet = new AccountLookupResponseDTO("1", "payee",
                    List.of(new PaymentModalityDTO(code, "w-1", "bluebank")), true);
            Map<String, Object> variables = AccountLookupResults.variables(wallet);
            assertThat(variables).as(code).containsEntry("accountLookupFailed", true);
            assertThat(RedemptionFailure.reactivate(variables)).isTrue();
            assertThat(RedemptionFailure.reason(variables)).contains("modality " + code);
        }
    }
}
