package org.mifos.pheevouchermanagementsystem.camel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.ZeebeClient;
import io.camunda.zeebe.client.api.command.PublishMessageCommandStep1;
import java.util.Map;
import org.apache.camel.Exchange;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.Test;
import org.mifos.pheevouchermanagementsystem.camel.processor.AccountLookupCallbackProcessor;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * PHEE-510: account-mapper answers a payee it can't find with an empty modality list; vouchers read get(0),
 * threw, and published nothing, so the voucher flow waited.
 */
class AccountLookupCallbackProcessorTest {

    private final ZeebeClient zeebe = mock(ZeebeClient.class, Answers.RETURNS_DEEP_STUBS);
    private final AccountLookupCallbackProcessor processor = new AccountLookupCallbackProcessor();

    @SuppressWarnings("unchecked")
    private Map<String, Object> publish(String body, String expectedKey) throws Exception {
        ReflectionTestUtils.setField(processor, "zeebeClient", zeebe);
        ReflectionTestUtils.setField(processor, "objectMapper", new ObjectMapper());
        ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
        PublishMessageCommandStep1.PublishMessageCommandStep3 step = mock(PublishMessageCommandStep1.PublishMessageCommandStep3.class,
                Answers.RETURNS_DEEP_STUBS);
        when(zeebe.newPublishMessageCommand().messageName(anyString()).correlationKey(expectedKey).timeToLive(any())
                .variables(variables.capture())).thenReturn(step);
        Exchange exchange = new DefaultExchange(new DefaultCamelContext());
        exchange.getIn().setBody(body);

        processor.process(exchange);

        return variables.getValue();
    }

    @Test
    void aFailedLookupIsPublishedAsFailedWithItsRequestId() throws Exception {
        Map<String, Object> variables = publish(
                "{\"requestId\":\"r-1\",\"payeeIdentity\":\"nobody\",\"paymentModalityList\":[],\"isValidated\":false}", "r-1");

        assertThat(variables).containsEntry("accountLookupFailed", true);
    }

    @Test
    void aFoundPayeeIsPublishedWithItsModality() throws Exception {
        Map<String, Object> variables = publish("{\"requestId\":\"r-2\",\"payeeIdentity\":\"0495822412\",\"paymentModalityList\":"
                + "[{\"paymentModality\":\"01\",\"financialAddress\":\"0495822412\",\"bankingInstitutionCode\":\"bluebank\"}],\"isValidated\":true}",
                "r-2");

        assertThat(variables).containsEntry("accountLookupFailed", false).containsEntry("tenantId", "bluebank");
    }

    @Test
    void aCallbackThatCannotBeCorrelatedIsNotPublished() throws Exception {
        ReflectionTestUtils.setField(processor, "zeebeClient", zeebe);
        ReflectionTestUtils.setField(processor, "objectMapper", new ObjectMapper());
        Exchange exchange = new DefaultExchange(new DefaultCamelContext());
        exchange.getIn().setBody("\"Payee Identity does not exist.\"");

        processor.process(exchange);

        verify(zeebe, never()).newPublishMessageCommand();
    }

    @Test
    void aPayeeTheValidatorRejectedIsFailedEvenWithItsModalities() throws Exception {
        Map<String, Object> variables = publish("{\"requestId\":\"r-3\",\"payeeIdentity\":\"0495822412\",\"paymentModalityList\":"
                + "[{\"paymentModality\":\"01\",\"financialAddress\":\"0495822412\",\"bankingInstitutionCode\":\"bluebank\"}],\"isValidated\":false}",
                "r-3");

        assertThat(variables).containsEntry("accountLookupFailed", true).doesNotContainKey("payeePartyId");
    }

    @Test
    void aCallbackThatCannotBeCorrelatedIsRejected() throws Exception {
        ReflectionTestUtils.setField(processor, "zeebeClient", zeebe);
        ReflectionTestUtils.setField(processor, "objectMapper", new ObjectMapper());
        Exchange unreadable = new DefaultExchange(new DefaultCamelContext());
        unreadable.getIn().setBody("not json");
        Exchange noRequestId = new DefaultExchange(new DefaultCamelContext());
        noRequestId.getIn().setBody("{\"payeeIdentity\":\"x\",\"paymentModalityList\":[]}");
        Exchange good = new DefaultExchange(new DefaultCamelContext());
        good.getIn().setBody("{\"requestId\":\"r-4\",\"paymentModalityList\":[],\"isValidated\":false}");

        processor.process(unreadable);
        processor.process(noRequestId);
        processor.process(good);

        assertThat(unreadable.getProperty(AccountLookupCallbackProcessor.REJECTED)).isEqualTo(true);
        assertThat(noRequestId.getProperty(AccountLookupCallbackProcessor.REJECTED)).isEqualTo(true);
        assertThat(good.getProperty(AccountLookupCallbackProcessor.REJECTED)).isNull();
    }
}
