package org.mifos.pheevouchermanagementsystem.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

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
}
