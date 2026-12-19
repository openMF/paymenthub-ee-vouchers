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
}
