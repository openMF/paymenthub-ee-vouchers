package org.mifos.pheevouchermanagementsystem.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** PHEE-411: the batch-authorization.* names, the deprecated mock_schema.* fallbacks, and which one wins. */
class BatchAuthorizerSettingsTest {

    @Test
    void theNewNamesAreUsed_withNoWarning() {
        BatchAuthorizerSettings settings = BatchAuthorizerSettings.resolve("http://ams", "", "/authorize/", "");

        assertThat(settings.contactpoint()).isEqualTo("http://ams");
        assertThat(settings.endpoint()).isEqualTo("/authorize/");
        assertThat(settings.hasAuthorizer()).isTrue();
        assertThat(settings.warnings()).isEmpty();
    }

    @Test
    void theOldNamesStillWork_withADeprecationWarningEach() {
        BatchAuthorizerSettings settings = BatchAuthorizerSettings.resolve("", "http://mock", null, "/old/");

        assertThat(settings.contactpoint()).isEqualTo("http://mock");
        assertThat(settings.endpoint()).isEqualTo("/old/");
        assertThat(settings.warnings()).containsExactly(
                "mock_schema.hostname is deprecated and will be removed: set batch-authorization.contactpoint instead",
                "mock_schema.endpoints.batch_auth is deprecated and will be removed: set batch-authorization.endpoint instead");
    }

    @Test
    void whenBothAreSetTheNewNameWins_andTheOldOneIsReportedAsIgnored() {
        BatchAuthorizerSettings settings = BatchAuthorizerSettings.resolve("http://ams", "http://mock", "", "");

        assertThat(settings.contactpoint()).isEqualTo("http://ams");
        assertThat(settings.warnings()).containsExactly(
                "mock_schema.hostname is deprecated and ignored, because batch-authorization.contactpoint is set: remove it");
    }

    @Test
    void withNothingSetThereIsNoAuthorizer_andTheEndpointIsTheDefault() {
        BatchAuthorizerSettings settings = BatchAuthorizerSettings.resolve(null, null, null, null);

        assertThat(settings.hasAuthorizer()).isFalse();
        assertThat(settings.contactpoint()).isEmpty();
        assertThat(settings.endpoint()).isEqualTo("/batches/");
        assertThat(settings.warnings()).isEmpty();
    }
}
