package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import static org.mifos.connector.common.zeebe.ZeebeVariables.TRANSACTION_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.CACHED_TRANSACTION_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.CALLBACK;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.HOST;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.INITIATOR_FSP_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.PARTY_LOOKUP_FSP_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.PAYEE_IDENTITY;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.PAYER_IDENTIFIER;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.PAYER_IDENTIFIER_TYPE;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.PAYMENT_MODALITY;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.REGISTERING_INSTITUTION_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeVariables.REQUEST_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.worker.Worker.ACCOUNT_LOOKUP;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.ZeebeClient;
import java.time.Duration;
import java.util.Map;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.support.DefaultExchange;
import org.mifos.pheevouchermanagementsystem.config.IdentityAccountMapperProperties;
import org.mifos.pheevouchermanagementsystem.config.PayerProperties;
import org.mifos.pheevouchermanagementsystem.config.VoucherProperties;
import org.mifos.pheevouchermanagementsystem.config.ZeebeProperties;
import org.mifos.pheevouchermanagementsystem.data.AccountLookupResponseDTO;
import org.mifos.pheevouchermanagementsystem.util.AccountLookupResults;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AccountLookupWorker extends BaseWorker {

    @Autowired
    private ZeebeClient zeebeClient;

    @Autowired
    private ProducerTemplate producerTemplate;
    @Autowired
    private CamelContext camelContext;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private IdentityAccountMapperProperties identityAccountMapperProperties;
    @Autowired
    private VoucherProperties voucherProperties;
    @Autowired
    private PayerProperties payerProperties;
    @Autowired
    private ZeebeProperties zeebeProperties;
    @Value("${defaultPaymentModality}")
    private String paymentModality;
    private static final Logger logger = LoggerFactory.getLogger(AccountLookupWorker.class);
    private static final Duration LOOKUP_RETRY_BACKOFF = Duration.ofSeconds(5);

    @Override
    public void setup() {
        logger.info("## generating " + ACCOUNT_LOOKUP + "zeebe worker");
        zeebeClient.newWorker().jobType("payee-account-Lookup-voucher").handler((client, job) -> {
            logger.info("Job '{}' started from process '{}' with key {}", job.getType(), job.getBpmnProcessId(), job.getKey());
            Map<String, Object> existingVariables = job.getVariablesAsMap();
            existingVariables.put(CACHED_TRANSACTION_ID, job.getKey());
            existingVariables.put(PAYER_IDENTIFIER, payerProperties.identifier());
            existingVariables.put(PAYER_IDENTIFIER_TYPE, payerProperties.identifierType());

            existingVariables.put(INITIATOR_FSP_ID, payerProperties.tenant());
            existingVariables.put(REQUEST_ID, job.getKey());

            Exchange exchange = new DefaultExchange(camelContext);
            exchange.setProperty(HOST, identityAccountMapperProperties.hostname());
            exchange.setProperty(CALLBACK, identityAccountMapperProperties.hostname() + "/accountLookupCallback");
            exchange.setProperty(TRANSACTION_ID, existingVariables.get(TRANSACTION_ID));
            exchange.setProperty(REQUEST_ID, job.getKey());
            exchange.setProperty(REGISTERING_INSTITUTION_ID, existingVariables.get("registeringInstitutionId").toString());
            exchange.setProperty(PAYEE_IDENTITY, existingVariables.get("payeeIdentity").toString());
            exchange.setProperty(PAYMENT_MODALITY, paymentModality);
            producerTemplate.send("direct:send-account-lookup", exchange);

            Object status = exchange.getIn().getHeader(Exchange.HTTP_RESPONSE_CODE);
            existingVariables.put("statusCode", status);

            // account-mapper didn't take the request (a non-2xx, or unreachable): no callback will come, so the flow
            // would wait for an account-lookup message for ever. Fail the job instead: Zeebe retries it, then raises
            // an incident that says why.
            if (!AccountLookupResults.accepted(status)) {
                Exception failure = exchange.getException() != null ? exchange.getException()
                        : exchange.getProperty(Exchange.EXCEPTION_CAUGHT, Exception.class);
                String reason = "account-mapper didn't accept the account lookup (HTTP " + status + ")"
                        + (failure == null ? "" : ": " + failure.getClass().getSimpleName());
                logger.error("{} for job {}, {} retries left", reason, job.getKey(), Math.max(job.getRetries() - 1, 0));
                client.newFailCommand(job.getKey()).retries(Math.max(job.getRetries() - 1, 0)).retryBackoff(LOOKUP_RETRY_BACKOFF)
                        .errorMessage(reason).send().join();
                return;
            }

            if ("200".equals(String.valueOf(status))) {
                AccountLookupResponseDTO accountLookupResponseDTO = null;

                String response = exchange.getIn().getBody(String.class);

                accountLookupResponseDTO = objectMapper.readValue(response, AccountLookupResponseDTO.class);
                // an empty modality list is a failed lookup, not an IndexOutOfBounds (PHEE-510)
                existingVariables.putAll(AccountLookupResults.variables(accountLookupResponseDTO));
                if (!AccountLookupResults.failed(accountLookupResponseDTO)) {
                    existingVariables.put(PARTY_LOOKUP_FSP_ID,
                            accountLookupResponseDTO.getPaymentModalityList().get(0).getBankingInstitutionCode());
                }
            }

            client.newCompleteCommand(job.getKey()).variables(existingVariables).send().join();
        }).name("payee-account-Lookup-voucher").maxJobsActive(zeebeProperties.client().evenlyAllocatedMaxJobs()).open();

    }
}
