package org.mifos.pheevouchermanagementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.api.command.ClientException;
import io.camunda.zeebe.client.api.command.ClientStatusException;
import io.grpc.Status;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.mifos.pheevouchermanagementsystem.domain.Voucher;
import org.mifos.pheevouchermanagementsystem.exception.ZeebeClientStatusException;
import org.mifos.pheevouchermanagementsystem.repository.VoucherRepository;

class RedeemVoucherServiceTest {

    private static Voucher voucher(String status, LocalDate expiry) {
        Voucher voucher = new Voucher();
        voucher.setStatus(status);
        voucher.setExpiryDate(Date.valueOf(expiry));
        voucher.setRegisteringInstitutionId("SocialWelfare");
        return voucher;
    }

    private static final LocalDate NEXT_MONTH = LocalDate.now().plusMonths(1);

    @Test
    void aUsedVoucherIsRefusedAsUtilized() {
        assertEquals("Voucher number Utilized!", RedeemVoucherService.refusalReason(voucher("05", NEXT_MONTH), "SocialWelfare"));
    }

    @Test
    void anotherInstitutionsVoucherIsNotFound() {
        assertEquals("Voucher Not Found!", RedeemVoucherService.refusalReason(voucher("02", NEXT_MONTH), "SomeoneElse"));
        assertEquals("Voucher Not Found!", RedeemVoucherService.refusalReason(voucher("02", NEXT_MONTH), null));
    }

    @Test
    void anInactiveVoucherSaysItsStatus() {
        assertEquals("The voucher isn't active (status 06)",
                RedeemVoucherService.refusalReason(voucher("06", NEXT_MONTH), "SocialWelfare"));
    }

    @Test
    void anExpiredVoucherSaysSo() {
        assertEquals("The voucher has expired", RedeemVoucherService.refusalReason(voucher("02", LocalDate.now()), "SocialWelfare"));
    }

    @Test
    void anActiveVoucherAnotherRedemptionClaimedFirstIsUtilized() {
        assertEquals("Voucher number Utilized!", RedeemVoucherService.refusalReason(voucher("02", NEXT_MONTH), "SocialWelfare"));
    }

    @Test
    void aStartZeebeRefusedOrThatWasNeverSentCreatedNothing() {
        assertThat(RedeemVoucherService.startRefused(new ClientStatusException(Status.NOT_FOUND, null))).isTrue();
        assertThat(RedeemVoucherService.startRefused(new ClientStatusException(Status.RESOURCE_EXHAUSTED, null))).isTrue();
        assertThat(RedeemVoucherService.startRefused(new IllegalArgumentException("bad variables"))).isTrue();
    }

    @Test
    void aStartThatTimedOutOrLostItsGatewayMayHaveCreatedTheInstance() {
        assertThat(RedeemVoucherService
                .startRefused(new ZeebeClientStatusException("deadline", null, new ClientStatusException(Status.DEADLINE_EXCEEDED, null))))
                .isFalse();
        assertThat(RedeemVoucherService.startRefused(new ClientStatusException(Status.UNAVAILABLE, null))).isFalse();
        assertThat(RedeemVoucherService.startRefused(new ClientException("interrupted"))).isFalse();
    }

    private final VoucherRepository vouchers = mock(VoucherRepository.class);
    private final SendCallbackService callbacks = mock(SendCallbackService.class);

    private RedeemVoucherService service() {
        RedeemVoucherService service = new RedeemVoucherService(vouchers, new ObjectMapper());
        service.sendCallbackService = callbacks;
        return service;
    }

    private static Voucher claimed() {
        Voucher voucher = voucher("05", NEXT_MONTH);
        voucher.setSerialNo("S1");
        voucher.setAmount(BigDecimal.valueOf(3));
        return voucher;
    }

    @Test
    void aRefusedStartReopensTheVoucherAndTellsTheSource() {
        when(vouchers.changeStatus("S1", "05", "02")).thenReturn(1);

        service().workflowDidNotStart(claimed(), new ClientStatusException(Status.NOT_FOUND, null), "http://cb");

        verify(vouchers).changeStatus("S1", "05", "02");
        verify(callbacks).sendCallback(contains("\"status\":\"00\""), eq("http://cb"));
    }

    @Test
    void aStartThatMayHaveCreatedTheInstanceKeepsTheVoucherUsed() {
        service().workflowDidNotStart(claimed(), new ClientStatusException(Status.DEADLINE_EXCEEDED, null), "http://cb");

        verify(vouchers, never()).changeStatus(anyString(), anyString(), anyString());
        verify(callbacks).sendCallback(contains("\"status\":\"02\""), eq("http://cb"));
    }

    @Test
    void aVoucherThatCantBeReopenedIsReportedAsStuck() {
        when(vouchers.changeStatus("S1", "05", "02")).thenThrow(new IllegalStateException("database down"));

        service().workflowDidNotStart(claimed(), new ClientStatusException(Status.NOT_FOUND, null), "http://cb");

        verify(callbacks).sendCallback(contains("couldn't be re-opened"), eq("http://cb"));
    }
}
