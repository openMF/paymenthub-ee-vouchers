package org.mifos.pheevouchermanagementsystem.camel.routes;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** PHEE-578: account-mapper serves GET /beneficiary, and Spring Boot 3 doesn't match /beneficiary/. */
class AccountLookupRouteTest {

    @Test
    void theLookupPathHasNoTrailingSlash() {
        assertThat(AccountLookupRoute.LOOKUP_ENDPOINT).isEqualTo("beneficiary");
    }
}
