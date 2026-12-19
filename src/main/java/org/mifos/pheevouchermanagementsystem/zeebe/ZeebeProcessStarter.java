package org.mifos.pheevouchermanagementsystem.zeebe;

import io.camunda.zeebe.client.ZeebeClient;
import io.camunda.zeebe.client.api.command.ClientStatusException;
import io.camunda.zeebe.client.api.response.ProcessInstanceEvent;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.mifos.connector.common.zeebe.ZeebeVariables;
import org.mifos.pheevouchermanagementsystem.exception.ZeebeClientStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class ZeebeProcessStarter {

    private static final Logger logger = LoggerFactory.getLogger(ZeebeProcessStarter.class);

    @Autowired
    private ZeebeClient zeebeClient;

    public String startZeebeWorkflow(String workflowId, String request, Map<String, Object> extraVariables) {
        String transactionId = generateTransactionId();

        Map<String, Object> variables = new HashMap<>();
        variables.put(org.mifos.connector.common.zeebe.ZeebeVariables.TRANSACTION_ID, transactionId);
        variables.put(org.mifos.connector.common.zeebe.ZeebeVariables.CHANNEL_REQUEST, request);
        variables.put(ZeebeVariables.ORIGIN_DATE, Instant.now().toEpochMilli());
        if (extraVariables != null) {
            variables.putAll(extraVariables);
        }

        try {
            ProcessInstanceEvent instance = zeebeClient.newCreateInstanceCommand().bpmnProcessId(workflowId).latestVersion()
                    .variables(variables).send().join();
            logger.info("zeebee workflow instance from process {} started with transactionId {}, instance key: {}", workflowId,
                    transactionId, instance.getProcessInstanceKey());
        } catch (ClientStatusException ex) {
            // redeem-and-pay sends no requestId: String.valueOf, not toString(), so the status code isn't hidden by an
            // NPE
            throw new ZeebeClientStatusException(ex.getMessage(),
                    extraVariables == null ? null : String.valueOf(extraVariables.get("requestId")), ex);
        }
        return transactionId;
    }

    private String generateTransactionId() {
        return UUID.randomUUID().toString();
    }
}
