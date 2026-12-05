package org.mifos.pheevouchermanagementsystem.camel.processor;

import static org.mifos.pheevouchermanagementsystem.camel.config.CamelProperties.CACHED_TRANSACTION_ID;
import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeMessages.ACCOUNT_LOOKUP;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.ZeebeClient;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.mifos.pheevouchermanagementsystem.data.AccountLookupResponseDTO;
import org.mifos.pheevouchermanagementsystem.util.AccountLookupResults;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class AccountLookupCallbackProcessor implements Processor {

    private final Logger logger = LoggerFactory.getLogger(this.getClass());

    /** Set when the callback can't be correlated: the route answers 400, so the sender sees it was rejected. */
    public static final String REJECTED = "accountLookupCallbackRejected";

    @Autowired(required = false)
    private ZeebeClient zeebeClient;
    @Autowired
    private ObjectMapper objectMapper;

    @Override
    public void process(Exchange exchange) throws Exception {
        String response = exchange.getIn().getBody(String.class);
        AccountLookupResponseDTO accountLookupResponseDTO;
        try {
            accountLookupResponseDTO = objectMapper.readValue(response, AccountLookupResponseDTO.class);
        } catch (IOException e) {
            // nothing to correlate it on: publishing with a null key went nowhere anyway
            logger.error("Account lookup callback that can't be read: {}", e.getClass().getSimpleName());
            exchange.setProperty(REJECTED, true);
            return;
        }
        if (accountLookupResponseDTO.getRequestId() == null) {
            logger.error("Account lookup callback without a requestId");
            exchange.setProperty(REJECTED, true);
            return;
        }
        exchange.setProperty(CACHED_TRANSACTION_ID, accountLookupResponseDTO.getRequestId());
        Map<String, Object> variables = AccountLookupResults.variables(accountLookupResponseDTO);

        if (zeebeClient != null) {
            zeebeClient.newPublishMessageCommand().messageName(ACCOUNT_LOOKUP).correlationKey(accountLookupResponseDTO.getRequestId())
                    .timeToLive(Duration.ofMillis(50000)).variables(variables).send().join();
        }
    }
}
