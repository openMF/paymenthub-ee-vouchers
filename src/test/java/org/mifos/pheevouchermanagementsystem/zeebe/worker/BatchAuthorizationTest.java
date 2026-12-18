package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** PHEE-410: the vouchers batch authorization request and its callback. */
class BatchAuthorizationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void eachBatchGetsItsOwnEndpoint_notTheLastOneWithItsIdAppended() {
        String base = "/batches/";

        assertThat(BatchAuthorization.endpointFor(base, "B1")).isEqualTo("/batches/B1");
        assertThat(BatchAuthorization.endpointFor(base, "B2")).isEqualTo("/batches/B2");
        assertThat(BatchAuthorization.endpointFor("/batches", "B3")).isEqualTo("/batches/B3");
    }

    @Test
    void aBatchIdIsOnePathSegment() {
        assertThat(BatchAuthorization.endpointFor("/batches/", "a/b c")).isEqualTo("/batches/a%2Fb%20c");
        assertThatThrownBy(() -> BatchAuthorization.endpointFor("/batches/", " ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyA2xxAnswerMeansTheRequestWasTaken() {
        assertThat(BatchAuthorization.accepted(202)).isTrue();
        assertThat(BatchAuthorization.accepted(200)).isTrue();
        assertThat(BatchAuthorization.accepted(400)).isFalse();
        assertThat(BatchAuthorization.accepted(404)).isFalse();
        assertThat(BatchAuthorization.accepted(500)).isFalse();
    }

    @Test
    void aDeclineCarriesItsReason() throws Exception {
        BatchAuthorization.Callback callback = BatchAuthorization.readCallback(
                "{\"clientCorrelationId\":\"2251799813685250\",\"status\":\"N\",\"reason\":\"Insufficient funds\"}", objectMapper);

        assertThat(callback.correlationId()).isEqualTo("2251799813685250");
        assertThat(callback.variables()).containsEntry("status", "N").containsEntry("authorizationReason", "Insufficient funds");
    }

    @Test
    void anApprovalWithNoReasonIsFine() throws Exception {
        BatchAuthorization.Callback callback = BatchAuthorization.readCallback("{\"clientCorrelationId\":\"k1\",\"status\":\"Y\"}",
                objectMapper);

        assertThat(callback.variables()).containsEntry("status", "Y").containsEntry("authorizationReason", "");
    }

    @Test
    void anUnusableCallbackIsRefused_notPublishedWithANullKey() {
        for (String body : new String[] { "not json", "{\"status\":\"Y\"}", "{\"clientCorrelationId\":\" \",\"status\":\"Y\"}",
                "{\"clientCorrelationId\":\"k1\"}", "{\"clientCorrelationId\":\"k1\",\"status\":\"maybe\"}", "null" }) {
            assertThatThrownBy(() -> BatchAuthorization.readCallback(body, objectMapper)).as(body)
                    .isInstanceOf(BatchAuthorization.InvalidCallbackException.class);
        }
    }
}
