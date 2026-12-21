package org.mifos.pheevouchermanagementsystem.service;

import io.restassured.RestAssured;
import io.restassured.response.Response;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.mifos.pheevouchermanagementsystem.config.OperationsApiProperties;
import org.springframework.stereotype.Service;

/**
 * An operations access token, for the transfer status check (PHEE-578). The BFF answers its transfer search only with
 * one, so the check got a 401 and redemption never learnt the payment's outcome. The same password grant bulk-processor
 * uses: the {@code operations.username} and {@code operations.password} user, per tenant, with the OAuth client
 * {@code operations.client-id} / {@code operations.client-secret}.
 */
@Service
public class OperationsToken {

    private final OperationsApiProperties operations;

    public OperationsToken(OperationsApiProperties operations) {
        this.operations = operations;
    }

    /** The Authorization header's value for the tenant, or null when vouchers doesn't log in (no username set). */
    public String authorization(String tenant) {
        if (!operations.authenticates()) {
            return null;
        }
        Response response = RestAssured.given().relaxedHTTPSValidation().header("Authorization", basic(operations))
                .header("Platform-TenantId", tenant).contentType("application/x-www-form-urlencoded")
                .body(passwordGrantForm(operations.username(), operations.password())).post(operations.authUrl());
        String token = response.statusCode() == 200 ? response.jsonPath().getString("access_token") : null;
        if (token == null || token.isBlank()) {
            // the body may hold credentials' echo or a token fragment: the status only
            throw new IllegalStateException(
                    "Operations refused vouchers' login for tenant " + tenant + " (HTTP " + response.statusCode() + ")");
        }
        return "Bearer " + token;
    }

    /** A form body, not a query string, so the credentials stay out of access logs. */
    static String passwordGrantForm(String username, String password) {
        return "grant_type=password&username=" + URLEncoder.encode(username, StandardCharsets.UTF_8) + "&password="
                + URLEncoder.encode(password, StandardCharsets.UTF_8);
    }

    static String basic(OperationsApiProperties operations) {
        return "Basic " + Base64.getEncoder()
                .encodeToString((operations.clientId() + ":" + operations.clientSecret()).getBytes(StandardCharsets.UTF_8));
    }
}
