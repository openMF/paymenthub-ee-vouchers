package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.CACHED_TRANSACTION_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.worker.Worker.BATCH_AUTH;

import io.camunda.zeebe.client.ZeebeClient;
import io.restassured.RestAssured;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.specification.RequestSpecification;
import java.math.BigDecimal;
import java.util.Map;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.mifos.pheevouchermanagementsystem.config.BatchAuthorizerSettings;
import org.mifos.pheevouchermanagementsystem.config.PayerProperties;
import org.mifos.pheevouchermanagementsystem.config.VoucherProperties;
import org.mifos.pheevouchermanagementsystem.config.ZeebeProperties;
import org.mifos.pheevouchermanagementsystem.data.AuthorizationRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class BatchAuthorizationWorker extends BaseWorker {

    // between attempts, so the retries don't all land while the authorizer restarts (review)
    private static final java.time.Duration RETRY_BACKOFF = java.time.Duration.ofSeconds(10);

    @Autowired
    private ZeebeClient zeebeClient;
    @Autowired
    private ProducerTemplate producerTemplate;
    @Autowired
    private CamelContext camelContext;
    @Autowired
    private ZeebeProperties zeebeProperties;
    // The payer bank's authorizer (PHEE-411). The old mock_schema.* names are read too, as deprecated fallbacks. The
    // base path stays a constant: each batch's endpoint is built per job (PHEE-410).
    @Value("${batch-authorization.contactpoint:}")
    private String contactpoint;
    @Value("${batch-authorization.endpoint:}")
    private String endpoint;
    @Value("${mock_schema.hostname:}")
    private String oldContactpoint;
    @Value("${mock_schema.endpoints.batch_auth:}")
    private String oldEndpoint;
    @Autowired
    private VoucherProperties voucherProperties;
    @Autowired
    private PayerProperties payerProperties;

    @Override
    public void setup() {
        logger.info("## generating " + BATCH_AUTH.getValue() + "zeebe worker");
        BatchAuthorizerSettings authorizer = BatchAuthorizerSettings.resolve(contactpoint, oldContactpoint, endpoint, oldEndpoint);
        authorizer.warnings().forEach(logger::warn);
        zeebeClient.newWorker().jobType(BATCH_AUTH.getValue()).handler((client, job) -> {
            logger.info("Job '{}' started from process '{}' with key {}", job.getType(), job.getBpmnProcessId(), job.getKey());
            if (!authorizer.hasAuthorizer()) {
                // retrying can't supply an authorizer: raise an incident that says so
                client.newFailCommand(job.getKey()).retries(0).errorMessage(
                        "No batch authorizer is configured (" + BatchAuthorizerSettings.CONTACTPOINT + "); the batch can't be authorized")
                        .send().join();
                return;
            }
            Map<String, Object> existingVariables = job.getVariablesAsMap();
            Object batchIdVariable = existingVariables.get("batchId");
            if (batchIdVariable == null || String.valueOf(batchIdVariable).isBlank()) {
                // String.valueOf(null) was "null", and the request went to /batches/null (review)
                client.newFailCommand(job.getKey()).retries(0).errorMessage("The job has no batchId variable").send().join();
                return;
            }
            String batchId = String.valueOf(batchIdVariable);
            RequestSpecification requestSpec = new RequestSpecBuilder().build();
            requestSpec.relaxedHTTPSValidation();
            requestSpec.header("X-Client-Correlation-ID", job.getKey());
            requestSpec.header("Content-Type", "application/json");
            requestSpec.header("X-CallbackURL", voucherProperties.hostname() + "/authorization/callbacks");
            // the payer's bank resolves the payer in this tenant; connector-ams-mifosx answers 400 without it
            // (PHEE-411)
            requestSpec.header("Platform-TenantId", payerProperties.tenant());
            requestSpec.queryParam("command", "authorize");
            AuthorizationRequest authorizationRequest = new AuthorizationRequest();
            authorizationRequest.setBatchId(batchId);
            authorizationRequest.setPayerIdentifier(payerProperties.identifier());
            authorizationRequest.setPayerIdentifierType(payerProperties.identifierType());
            String totalAmount = existingVariables.get("totalAmount").toString();
            authorizationRequest.setAmount(new BigDecimal(totalAmount));
            authorizationRequest.setCurrency(existingVariables.get("currency").toString());

            int status;
            try {
                status = RestAssured.given(requestSpec).baseUri(authorizer.contactpoint()).body(authorizationRequest).when()
                        .post(BatchAuthorization.endpointFor(authorizer.endpoint(), batchId)).andReturn().statusCode();
            } catch (Exception e) {
                // RestAssured throws a refused connection (ConnectException) without declaring it: caught too, so it
                // gets the backoff, not Zeebe's default fail with none
                logger.warn("Batch {}: the authorization request failed: {}", batchId, e.getMessage());
                client.newFailCommand(job.getKey()).retries(Math.max(job.getRetries() - 1, 0)).retryBackoff(RETRY_BACKOFF)
                        .errorMessage("Authorization request failed: " + e.getMessage()).send().join();
                return;
            }
            if (!BatchAuthorization.accepted(status)) {
                // it was treated as sent, and the workflow waited for a decision that never came
                logger.warn("Batch {}: the authorizer refused the request with HTTP {}", batchId, status);
                client.newFailCommand(job.getKey()).retries(Math.max(job.getRetries() - 1, 0)).retryBackoff(RETRY_BACKOFF)
                        .errorMessage("The authorizer refused the request with HTTP " + status).send().join();
                return;
            }
            // the callback is correlated by this job's key
            client.newCompleteCommand(job.getKey()).variables(Map.of(CACHED_TRANSACTION_ID, job.getKey())).send().join();
        }).name(BATCH_AUTH.getValue()).maxJobsActive(zeebeProperties.client().evenlyAllocatedMaxJobs()).open();
    }
}
