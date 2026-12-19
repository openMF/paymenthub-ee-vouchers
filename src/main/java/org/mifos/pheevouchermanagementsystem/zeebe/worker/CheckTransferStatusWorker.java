package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.INITIATOR_FSP_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.MAX_RETRY;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.RETRY;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.THRESHOLD_DELAY;

import io.camunda.zeebe.client.ZeebeClient;
import io.restassured.RestAssured;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.builder.ResponseSpecBuilder;
import io.restassured.specification.RequestSpecification;
import jakarta.annotation.PostConstruct;
import java.util.Map;
import org.mifos.pheevouchermanagementsystem.config.OperationsApiProperties;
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
    @Value("${maxRetry}")
    private int maxRetry;
    @Value("${thresholdDelay}")
    private String thresholdDelay;

    private static final Logger logger = LoggerFactory.getLogger(CheckTransferStatusWorker.class);

    @PostConstruct
    public void setup() {
        zeebeClient.newWorker().jobType("check-transfer-status").handler((client, job) -> {
            logger.info("Job '{}' started from process '{}' with key {}", job.getType(), job.getBpmnProcessId(), job.getKey());

            Map<String, Object> existingVariables = job.getVariablesAsMap();

            existingVariables.put(THRESHOLD_DELAY, thresholdDelay);
            existingVariables.put(MAX_RETRY, maxRetry);

            int retry = existingVariables.get(RETRY) instanceof Number polls ? polls.intValue() : 0;
            RequestSpecification requestSpec = new RequestSpecBuilder().build();
            requestSpec.relaxedHTTPSValidation();
            // the transfer started at the payer's bank, so that's the tenant that holds it (PHEE-578; it was the
            // payee's bank)
            requestSpec.header("Platform-TenantId", existingVariables.get(INITIATOR_FSP_ID).toString());
            requestSpec.header("Content-Type", "application/json");
            String clientCorrelationId = existingVariables.get("clientCorrelationId").toString();

            String response = RestAssured.given(requestSpec).baseUri(operationsApiProperties.hostname()).expect()
                    .spec(new ResponseSpecBuilder().expectStatusCode(200).build()).when()
                    .get(operationsApiProperties.endpoints().transfers() + "&clientCorrelationId=" + clientCorrelationId).andReturn()
                    .asString();

            String status = TransferStatusCheck.status(response);
            logger.info("Transfer {} status {}, check {} of {}", clientCorrelationId, status, retry + 1, maxRetry);
            // the voucher is re-activated, if at all, by send-failure-voucher
            existingVariables.putAll(TransferStatusCheck.variables(status, retry, maxRetry));

            client.newCompleteCommand(job.getKey()).variables(existingVariables).send().join();
        }).name("check-transfer-status").open();
    }
}
