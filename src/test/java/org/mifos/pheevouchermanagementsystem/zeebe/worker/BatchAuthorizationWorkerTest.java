package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.CACHED_TRANSACTION_ID;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import io.camunda.zeebe.client.ZeebeClient;
import io.camunda.zeebe.client.api.response.ActivatedJob;
import io.camunda.zeebe.client.api.worker.JobClient;
import io.camunda.zeebe.client.api.worker.JobHandler;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mifos.pheevouchermanagementsystem.config.PayerProperties;
import org.mifos.pheevouchermanagementsystem.config.VoucherProperties;
import org.mifos.pheevouchermanagementsystem.config.ZeebeProperties;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * PHEE-410, the worker itself: what it does with the job when there is no authorizer, no batchId, a refused request or
 * no connection, and the endpoint a batch's request goes to. Zeebe is a mock; the authorizer is a local HTTP server.
 */
class BatchAuthorizationWorkerTest {

    private static final long KEY = 7L;

    private final JobClient client = mock(JobClient.class, RETURNS_DEEP_STUBS);
    private HttpServer authorizer;

    @AfterEach
    void stop() {
        if (authorizer != null) {
            authorizer.stop(0);
        }
    }

    /** The worker's job handler, as setup() registers it, with {@code hostname} as the authorizer (the new setting). */
    private static JobHandler handler(String hostname) {
        return handler(hostname, "");
    }

    /** The handler with the new and the old (deprecated) contact point settings. */
    private static JobHandler handler(String contactpoint, String oldContactpoint) {
        ZeebeClient zeebe = mock(ZeebeClient.class, RETURNS_DEEP_STUBS);
        BatchAuthorizationWorker worker = new BatchAuthorizationWorker();
        ReflectionTestUtils.setField(worker, "zeebeClient", zeebe);
        ReflectionTestUtils.setField(worker, "zeebeProperties",
                new ZeebeProperties(new ZeebeProperties.Broker("zeebe:26500"), new ZeebeProperties.Client(1, 10, 1)));
        ReflectionTestUtils.setField(worker, "contactpoint", contactpoint);
        ReflectionTestUtils.setField(worker, "endpoint", "");
        ReflectionTestUtils.setField(worker, "oldContactpoint", oldContactpoint);
        ReflectionTestUtils.setField(worker, "oldEndpoint", "");
        ReflectionTestUtils.setField(worker, "voucherProperties", new VoucherProperties("http://vouchers"));
        ReflectionTestUtils.setField(worker, "payerProperties", new PayerProperties("greenbank", "111", "MSISDN"));
        worker.setup();
        ArgumentCaptor<JobHandler> handler = ArgumentCaptor.forClass(JobHandler.class);
        verify(zeebe.newWorker().jobType(Worker.BATCH_AUTH.getValue())).handler(handler.capture());
        return handler.getValue();
    }

    private static ActivatedJob job(String batchId) {
        ActivatedJob job = mock(ActivatedJob.class);
        when(job.getKey()).thenReturn(KEY);
        when(job.getRetries()).thenReturn(3);
        Map<String, Object> variables = new HashMap<>(Map.of("totalAmount", "250.75", "currency", "USD"));
        if (batchId != null) {
            variables.put("batchId", batchId);
        }
        when(job.getVariablesAsMap()).thenReturn(variables);
        return job;
    }

    /** A local authorizer answering {@code status}; the path it was asked for goes to {@code path}. */
    private String authorizerAnswering(int status, AtomicReference<String> path) throws Exception {
        authorizer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        authorizer.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getRawPath());
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        authorizer.start();
        return "http://127.0.0.1:" + authorizer.getAddress().getPort();
    }

    @Test
    void withNoAuthorizerConfiguredTheJobRaisesAnIncident() throws Exception {
        handler("").handle(client, job("B1"));

        verify(client.newFailCommand(KEY)).retries(0);
        verify(client.newFailCommand(KEY).retries(0))
                .errorMessage(contains("No batch authorizer is configured (batch-authorization.contactpoint)"));
        verify(client, never()).newCompleteCommand(anyLong());
    }

    @Test
    void aJobWithNoBatchIdRaisesAnIncident_andNothingIsSent() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        String hostname = authorizerAnswering(202, path);

        handler(hostname).handle(client, job(null));

        verify(client.newFailCommand(KEY).retries(0)).errorMessage("The job has no batchId variable");
        assertThat(path.get()).as("no request reached the authorizer").isNull();
    }

    @Test
    void aRefusedRequestFailsTheJobWithOneFewerRetryAndABackoff() throws Exception {
        String hostname = authorizerAnswering(500, new AtomicReference<>());

        handler(hostname).handle(client, job("B1"));

        verify(client.newFailCommand(KEY)).retries(2);
        verify(client.newFailCommand(KEY).retries(2)).retryBackoff(Duration.ofSeconds(10));
        verify(client, never()).newCompleteCommand(anyLong());
    }

    @Test
    void noConnectionFailsTheJobWithOneFewerRetryAndABackoff() throws Exception {
        // a port nothing listens on
        handler("http://127.0.0.1:1").handle(client, job("B1"));

        verify(client.newFailCommand(KEY)).retries(2);
        verify(client.newFailCommand(KEY).retries(2)).retryBackoff(Duration.ofSeconds(10));
        verify(client, never()).newCompleteCommand(anyLong());
    }

    @Test
    void anAcceptedRequestCompletesTheJob_andWentToItsOwnBatchsEndpoint() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        String hostname = authorizerAnswering(202, path);
        JobHandler handler = handler(hostname);

        handler.handle(client, job("B1"));
        assertThat(path.get()).isEqualTo("/batches/B1");
        handler.handle(client, job("B2"));
        assertThat(path.get()).isEqualTo("/batches/B2");

        verify(client.newCompleteCommand(KEY), org.mockito.Mockito.times(2)).variables(Map.of(CACHED_TRANSACTION_ID, KEY));
        verify(client, never()).newFailCommand(anyLong());
    }

    /** A local authorizer answering 202 that keeps the last request's headers and body. */
    private String authorizerRecording(AtomicReference<com.sun.net.httpserver.Headers> headers, AtomicReference<String> body)
            throws Exception {
        authorizer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        authorizer.createContext("/", exchange -> {
            headers.set(exchange.getRequestHeaders());
            body.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        authorizer.start();
        return "http://127.0.0.1:" + authorizer.getAddress().getPort();
    }

    @Test
    void theRequestCarriesThePayersTenantAndIdentifierType_whichThePayerBankNeeds() throws Exception {
        AtomicReference<com.sun.net.httpserver.Headers> headers = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        String hostname = authorizerRecording(headers, body);

        handler(hostname).handle(client, job("B1"));

        assertThat(headers.get().getFirst("Platform-TenantId")).isEqualTo("greenbank");
        assertThat(headers.get().getFirst("X-CallbackURL")).isEqualTo("http://vouchers/authorization/callbacks");
        assertThat(headers.get().getFirst("X-Client-Correlation-ID")).isEqualTo(String.valueOf(KEY));
        assertThat(body.get()).contains("\"payerIdentifier\":\"111\"").contains("\"payerIdentifierType\":\"MSISDN\"")
                .contains("\"batchId\":\"B1\"").contains("\"currency\":\"USD\"");
    }

    @Test
    void theOldSettingNameStillReachesTheAuthorizer() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        String hostname = authorizerAnswering(202, path);

        handler("", hostname).handle(client, job("B1"));

        assertThat(path.get()).isEqualTo("/batches/B1");
        verify(client.newCompleteCommand(KEY)).variables(Map.of(CACHED_TRANSACTION_ID, KEY));
    }

    @Test
    void whenBothNamesAreSetTheNewOneWins() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        String hostname = authorizerAnswering(202, path);

        // the old name points at a port nothing listens on: had it been used, the job would fail
        handler(hostname, "http://127.0.0.1:1").handle(client, job("B1"));

        assertThat(path.get()).isEqualTo("/batches/B1");
        verify(client, never()).newFailCommand(anyLong());
    }
}
