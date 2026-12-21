package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.api.ZeebeFuture;
import io.camunda.zeebe.client.api.command.CompleteJobCommandStep1;
import io.camunda.zeebe.client.api.response.ActivatedJob;
import io.camunda.zeebe.client.api.worker.JobClient;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mifos.pheevouchermanagementsystem.repository.VoucherRepository;
import org.mifos.pheevouchermanagementsystem.service.SendCallbackService;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * PHEE-578: send-failure-voucher re-opens a voucher only when nothing was paid, and says which case the source is in.
 */
class SendErrorWorkerTest {

    private final VoucherRepository vouchers = mock(VoucherRepository.class);
    private final SendCallbackService callbacks = mock(SendCallbackService.class);
    private final SendErrorWorker worker = new SendErrorWorker();

    SendErrorWorkerTest() {
        ReflectionTestUtils.setField(worker, "voucherRepository", vouchers);
        ReflectionTestUtils.setField(worker, "sendCallbackService", callbacks);
        ReflectionTestUtils.setField(worker, "objectMapper", new ObjectMapper());
    }

    @SuppressWarnings("unchecked")
    private String run(Map<String, Object> variables) throws Exception {
        ActivatedJob job = mock(ActivatedJob.class);
        when(job.getVariablesAsMap()).thenReturn(new HashMap<>(variables));
        JobClient client = mock(JobClient.class);
        CompleteJobCommandStep1 complete = mock(CompleteJobCommandStep1.class);
        when(client.newCompleteCommand(anyLong())).thenReturn(complete);
        when(complete.variables(anyMap())).thenReturn(complete);
        when(complete.send()).thenReturn(mock(ZeebeFuture.class));
        worker.handle(client, job);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(callbacks).sendCallback(body.capture(), eq("http://source/callback"));
        return body.getValue();
    }

    private static Map<String, Object> variables(String flag, Object value) {
        return Map.of("voucherSerialNumber", "S1", "callbackURL", "http://source/callback", "amount", "3.0", flag, value);
    }

    @Test
    void aTransferThatNeverStartedReopensTheVoucherAndIsAFailure() throws Exception {
        when(vouchers.changeStatus("S1", "05", "02")).thenReturn(1);

        String callback = run(variables("transferStarted", false));

        verify(vouchers).changeStatus("S1", "05", "02");
        assertThat(callback).contains("\"status\":\"00\"").contains("\"serialNumber\":\"S1\"");
    }

    @Test
    void anOutcomeStillUnknownKeepsTheVoucherUsedAndSaysSo() throws Exception {
        String callback = run(variables("transferOutcomeUnknown", true));

        verify(vouchers, never()).changeStatus(anyString(), anyString(), anyString());
        assertThat(callback).contains("\"status\":\"02\"");
    }

    @Test
    void aVoucherNoLongerUsedIsNotReopenedAgain() throws Exception {
        when(vouchers.changeStatus("S1", "05", "02")).thenReturn(0);

        String callback = run(variables("accountLookupFailed", true));

        assertThat(callback).contains("\"status\":\"00\"");
    }
}
