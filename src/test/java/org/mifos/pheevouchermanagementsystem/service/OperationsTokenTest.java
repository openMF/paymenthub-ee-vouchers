package org.mifos.pheevouchermanagementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.mifos.pheevouchermanagementsystem.config.OperationsApiProperties;

/** PHEE-578: the transfer status check logs in to operations as bulk-processor does. */
class OperationsTokenTest {

    private static OperationsApiProperties settings(String username) {
        return new OperationsApiProperties("http://bff:80", new OperationsApiProperties.Endpoints("/api/v1/transfers", "/oauth/token"),
                username, "p&ss=word", "client", "");
    }

    @Test
    void noUsernameMeansNoLogin() {
        assertThat(new OperationsToken(settings("")).authorization("greenbank")).isNull();
    }

    @Test
    void theFormEncodesTheCredentials() {
        assertThat(OperationsToken.passwordGrantForm("mifos", "p&ss=word"))
                .isEqualTo("grant_type=password&username=mifos&password=p%26ss%3Dword");
    }

    @Test
    void theClientIsSentAsBasicAuth() {
        // "client:" in Base64
        assertThat(OperationsToken.basic(settings("mifos"))).isEqualTo("Basic Y2xpZW50Og==");
    }
}
