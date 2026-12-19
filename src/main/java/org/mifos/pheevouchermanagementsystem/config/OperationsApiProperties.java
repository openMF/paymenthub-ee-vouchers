package org.mifos.pheevouchermanagementsystem.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The operations API this connector polls for the transfer status of a redemption. Both values are required, as they
 * were when they were bare {@code @Value} fields.
 */
@Validated
@ConfigurationProperties(prefix = "operations")
public record OperationsApiProperties(@NotNull String hostname, @NotNull @Valid Endpoints endpoints, @DefaultValue("") String username,
        @DefaultValue("") String password, @DefaultValue("client") String clientId, @DefaultValue("") String clientSecret) {

    /**
     * @param auth
     *            the OAuth token path, used when a username is set: the BFF answers its transfer search only with a
     *            token (PHEE-578)
     */
    public record Endpoints(@NotNull String transfers, @DefaultValue("/oauth/token") String auth) {
    }

    /** Whether vouchers logs in to operations: only when a username is set. */
    public boolean authenticates() {
        return username != null && !username.isBlank();
    }

    public String authUrl() {
        return hostname + endpoints.auth();
    }
}
