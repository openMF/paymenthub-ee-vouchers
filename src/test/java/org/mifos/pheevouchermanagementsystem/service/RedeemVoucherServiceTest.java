package org.mifos.pheevouchermanagementsystem.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Date;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.mifos.pheevouchermanagementsystem.domain.Voucher;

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
}
