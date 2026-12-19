package org.mifos.pheevouchermanagementsystem.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** PHEE-578: what a check-transfer-status poll means for the redeem workflow. */
class TransferStatusCheckTest {

    private static final int MAX = 3;

    @Test
    void readsTheStatusFromOperationsPage() {
        assertThat(TransferStatusCheck.status("{\"content\":[{\"status\":\"IN_PROGRESS\"}]}")).isEqualTo("IN_PROGRESS");
        assertThat(TransferStatusCheck.status("{\"content\":[]}")).isNull();
        assertThat(TransferStatusCheck.status("{}")).isNull();
    }

    @Test
    void completedIsPaid() {
        Map<String, Object> variables = TransferStatusCheck.variables("COMPLETED", 0, MAX);
        assertThat(variables).containsEntry("transactionCompleted", true).doesNotContainKey("redemptionFailureReason");
    }

    /** It re-activated the voucher at once and wasn't counted, so it was polled for ever with the voucher ACTIVE. */
    @Test
    void inProgressIsPolledAgainAndCounted() {
        Map<String, Object> variables = TransferStatusCheck.variables("IN_PROGRESS", 0, MAX);
        assertThat(variables).containsEntry("transactionCompleted", false).containsEntry("retry", 1)
                .doesNotContainKey("transferOutcomeUnknown");
    }

    @Test
    void failedStopsPollingAndLetsTheVoucherBeUsedAgain() {
        Map<String, Object> variables = TransferStatusCheck.variables("FAILED", 0, MAX);
        assertThat(variables).containsEntry("transactionCompleted", false).containsEntry("retry", MAX)
                .containsEntry("transferOutcomeUnknown", false);
        assertThat(RedemptionFailure.reactivate(variables)).isTrue();
        assertThat(RedemptionFailure.reason(variables)).isEqualTo("The payment failed (FAILED)");
    }

    @Test
    void stillInProgressAfterTheLastPollKeepsTheVoucherUsed() {
        Map<String, Object> variables = TransferStatusCheck.variables("IN_PROGRESS", MAX - 1, MAX);
        assertThat(variables).containsEntry("retry", MAX).containsEntry("transferOutcomeUnknown", true);
        assertThat(RedemptionFailure.reactivate(variables)).isFalse();
        assertThat(RedemptionFailure.reason(variables)).contains("outcome is unknown after 3 checks (IN_PROGRESS)");
    }

    @Test
    void noTransferFoundAfterTheLastPollIsUnknownToo() {
        assertThat(TransferStatusCheck.variables(null, MAX - 1, MAX)).containsEntry("transferOutcomeUnknown", true);
    }

    @Test
    void anUnregisteredPayeeIsSaidSoAndTheVoucherIsUsableAgain() {
        Map<String, Object> variables = Map.of("accountLookupFailed", true);
        assertThat(RedemptionFailure.reactivate(variables)).isTrue();
        assertThat(RedemptionFailure.reason(variables)).isEqualTo("The payee isn't registered for payments");
    }
}
