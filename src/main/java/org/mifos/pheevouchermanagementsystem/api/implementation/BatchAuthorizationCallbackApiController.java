package org.mifos.pheevouchermanagementsystem.api.implementation;

import static org.mifos.pheevouchermanagementsystem.zeebe.ZeebeMessages.BATCH_AUTHORIZATION;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.ZeebeClient;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import org.mifos.pheevouchermanagementsystem.api.definition.BatchAuthorizationCallbackApi;
import org.mifos.pheevouchermanagementsystem.zeebe.worker.BatchAuthorization;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BatchAuthorizationCallbackApiController implements BatchAuthorizationCallbackApi {

    private final Logger logger = LoggerFactory.getLogger(this.getClass());

    @Autowired(required = false)
    private ZeebeClient zeebeClient;
    @Autowired
    private ObjectMapper objectMapper;

    @Override
    public ResponseEntity<Object> accountLookupCallback(String response)
            throws ExecutionException, InterruptedException, JsonProcessingException {
        BatchAuthorization.Callback callback;
        try {
            callback = BatchAuthorization.readCallback(response, objectMapper);
        } catch (BatchAuthorization.InvalidCallbackException e) {
            // it used to publish with a null correlation key, which failed as a 500
            logger.warn("Batch authorization callback refused: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
        }
        if (zeebeClient != null) {
            zeebeClient.newPublishMessageCommand().messageName(BATCH_AUTHORIZATION).correlationKey(callback.correlationId())
                    .timeToLive(Duration.ofMillis(50000)).variables(callback.variables()).send().join();
        }
        return ResponseEntity.status(HttpStatus.OK).body("Accepted");
    }
}
