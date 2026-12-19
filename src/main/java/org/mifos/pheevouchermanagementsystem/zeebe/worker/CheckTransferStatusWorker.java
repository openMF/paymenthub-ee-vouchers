package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.INITIATOR_FSP_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.MAX_RETRY;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.RETRY;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.THRESHOLD_DELAY;

import io.camunda.zeebe.client.ZeebeClient;
import io.restassured.RestAssured;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.util.Map;
import org.mifos.pheevouchermanagementsystem.config.OperationsApiProperties;
import org.mifos.pheevouchermanagementsystem.service.OperationsToken;
import org.mifos.pheevouchermanagementsystem.util.TransferStatusCheck;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class CheckTransferStatusWorker {

    @Autowired
    private ZeebeClient zeebeClient;

    @Autowired
    private OperationsApiProperties operationsApiProperties;
    @Autowired
    private OperationsToken operationsToken;
    @Value("${maxRetry}")
    private int maxRetry;
    @Value("${thresholdDelay}")
    private String thresholdDelay;

    private static final Logger logger = LoggerFactory.getLogger(CheckTransferStatusWorker.class);
    private static final Duration STATUS_RETRY_BACKOFF = Duration.ofSeconds(10);

    @PostConstruct
    public void setup() {
        zeebeClient.newWorker().jobType("check-transfer-status").handler((client, job) -> {
            logger.info("Job '{}' started from process '{}' with key {}", job.getType(), job.getBpmnProcessId(), job.getKey());

            Map<String, Object> existingVariables = job.getVariablesAsMap();

            existingVariables.put(THRESHOLD_DELAY, thresholdDelay);
            existingVariables.put(MAX_RETRY, maxRetry);

            int retry = existingVariables.get(RETRY) instanceof Number polls ? polls.intValue() : 0;
            // the transfer started at the payer's bank, so that's the tenant that holds it (PHEE-578; it was the
            // payee's bank)
            String tenant = required(existingVariables, INITIATOR_FSP_ID);
            String clientCorrelationId = required(existingVariables, "clientCorrelationId");
            String response;
            try {
                RequestSpecification requestSpec = new RequestSpecBuilder().build();
                requestSpec.relaxedHTTPSValidation();
                requestSpec.header("Platform-TenantId", tenant);
                requestSpec.header("Content-Type", "application/json");
                String authorization = operationsToken.authorization(tenant);
                if (authorization != null) {
                    requestSpec.header("Authorization", authorization);
                }
                Response answer = RestAssured.given(requestSpec).baseUri(operationsApiProperties.hostname()).when()
                        .get(operationsApiProperties.endpoints().transfers() + "&clientCorrelationId=" + clientCorrelationId).andReturn();
                if (answer.statusCode() != 200) {
                    throw new IllegalStateException("Operations answered the transfer search HTTP " + answer.statusCode());
                }
                response = answer.asString();
            } catch (RuntimeException e) {
                // a non-200 threw an AssertionError, which the job client didn't report: the job just timed out and
                // ran again, with nothing in the log (PHEE-578)
                logger.error("Transfer {}: status check failed: {}", clientCorrelationId, e.getMessage());
                // after a pause: retried at once, a few seconds' outage of the bff used every retry and stopped the
                // redemption at an incident
                client.newFailCommand(job.getKey()).retries(Math.max(job.getRetries() - 1, 0)).retryBackoff(STATUS_RETRY_BACKOFF)
                        .errorMessage(e.getMessage()).send().join();
                return;
            }

            String status = TransferStatusCheck.status(response);
            logger.info("Transfer {} status {}, check {} of {}", clientCorrelationId, status, retry + 1, maxRetry);
            // the voucher is re-activated, if at all, by send-failure-voucher
            existingVariables.putAll(TransferStatusCheck.variables(status, retry, maxRetry));

            client.newCompleteCommand(job.getKey()).variables(existingVariables).send().join();
        }).name("check-transfer-status").open();
    }

    /** A variable the check can't run without; its absence fails the job with the variable's name. */
    static String required(Map<String, Object> variables, String name) {
        Object value = variables.get(name);
        if (value == null) {
            throw new IllegalStateException("check-transfer-status: the workflow has no " + name);
        }
        return value.toString();
    }
}
