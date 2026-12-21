package org.mifos.pheevouchermanagementsystem.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** PHEE-578: the source's callback when the payer's bank declines a voucher batch. */
class VoucherCreationFailureTest {

    /** It was the plain text "Voucher Creation Failed!": not JSON, and no reason. */
    @Test
    void aDeclinedBatchIsToldInJsonWithTheAuthorizersReason() throws Exception {
        Map<String, Object> variables = new HashMap<>();
        variables.put("status", "N");
        variables.put("requestId", "req-1");
        variables.put("batchId", "batch-1");
        variables.put("authorizationReason", "Insufficient balance");

        String body = new ObjectMapper().writeValueAsString(VoucherCreationFailure.callback(variables));

        var json = new ObjectMapper().readTree(body);
        assertThat(json.get("requestID").asText()).isEqualTo("req-1");
        assertThat(json.get("batchID").asText()).isEqualTo("batch-1");
        assertThat(json.get("status").asText()).isEqualTo("FAILED");
        assertThat(json.get("reason").asText()).isEqualTo("The payer's bank didn't authorize the batch: Insufficient balance");
    }

    @Test
    void withoutAReasonItStillSaysWhy() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("authorizationReason", "");

        assertThat(VoucherCreationFailure.callback(variables).reason()).isEqualTo("The payer's bank didn't authorize the batch");
        assertThat(VoucherCreationFailure.callback(variables).requestID()).isNull();
    }
}
