package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.mifos.pheevouchermanagementsystem.data.AuthorizationResponse;

/**
 * The batch authorization request and its callback (GovStack getAuthorization: the payer bank confirms the batch's
 * funds), without the HTTP and Zeebe plumbing, so each rule can be tested (PHEE-410).
 */
public final class BatchAuthorization {

    /** The callback's answers: Y (authorized) and N (declined). */
    static final Set<String> STATUSES = Set.of("Y", "N");

    private BatchAuthorization() {}

    /**
     * The path for one batch's authorization. A new string per batch: the worker used to append each batch ID to a
     * shared field, so the second batch posted to {@code /batches/B1B2}.
     */
    public static String endpointFor(String basePath, String batchId) {
        if (batchId == null || batchId.isBlank()) {
            throw new IllegalArgumentException("The job has no batchId");
        }
        String base = basePath.endsWith("/") ? basePath : basePath + "/";
        return base + URLEncoder.encode(batchId, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** The authorizer took the request: it answers 202 and calls back with the decision. */
    public static boolean accepted(int httpStatus) {
        return httpStatus >= 200 && httpStatus < 300;
    }

    /** A callback that can't be used: answered 400, and nothing is published. */
    public static final class InvalidCallbackException extends Exception {

        private static final long serialVersionUID = 1L;

        InvalidCallbackException(String message) {
            super(message);
        }

        InvalidCallbackException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** A usable callback: the workflow it answers, and the variables to give it. */
    public record Callback(String correlationId, Map<String, Object> variables) {
    }

    /**
     * Reads the authorizer's callback.
     *
     * @throws InvalidCallbackException
     *             if the body isn't JSON, has no {@code clientCorrelationId}, or its {@code status} isn't Y or N
     */
    public static Callback readCallback(String body, ObjectMapper objectMapper) throws InvalidCallbackException {
        AuthorizationResponse response;
        try {
            response = objectMapper.readValue(body, AuthorizationResponse.class);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new InvalidCallbackException("The callback body isn't an authorization response", e);
        }
        if (response == null || response.getClientCorrelationId() == null || response.getClientCorrelationId().isBlank()) {
            throw new InvalidCallbackException("The callback has no clientCorrelationId");
        }
        if (response.getStatus() == null || !STATUSES.contains(response.getStatus())) {
            throw new InvalidCallbackException("The callback's status must be Y or N");
        }
        Map<String, Object> variables = new HashMap<>();
        variables.put("status", response.getStatus());
        // a decline's reason used to be dropped
        variables.put("authorizationReason", response.getReason() == null ? "" : response.getReason());
        return new Callback(response.getClientCorrelationId(), variables);
    }
}
