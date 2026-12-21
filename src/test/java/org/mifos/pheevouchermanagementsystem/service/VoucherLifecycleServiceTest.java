package org.mifos.pheevouchermanagementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mifos.pheevouchermanagementsystem.data.FailedCaseDTO;
import org.mifos.pheevouchermanagementsystem.data.RequestDTO;
import org.mifos.pheevouchermanagementsystem.data.VoucherInstruction;
import org.mifos.pheevouchermanagementsystem.domain.Voucher;
import org.mifos.pheevouchermanagementsystem.repository.ErrorTrackingRepository;
import org.mifos.pheevouchermanagementsystem.repository.VoucherRepository;

/**
 * PHEE-578: suspend, cancel and reactivate change a voucher's status only if it still has the status they read. A
 * whole-entity save overwrote a redemption that claimed the voucher meanwhile, so a voucher being paid could become
 * SUSPENDED, be reactivated and be paid again.
 */
class VoucherLifecycleServiceTest {

    private final VoucherRepository vouchers = mock(VoucherRepository.class);
    private final VoucherLifecycleService service = new VoucherLifecycleService(vouchers, mock(ErrorTrackingRepository.class),
            mock(SendCallbackService.class), new ObjectMapper());

    private Voucher active() {
        Voucher voucher = new Voucher();
        voucher.setSerialNo("S1");
        voucher.setStatus("02");
        voucher.setRegisteringInstitutionId("SocialWelfare");
        when(vouchers.existsBySerialNo("S1")).thenReturn(true);
        when(vouchers.findBySerialNo("S1")).thenReturn(Optional.of(voucher));
        return voucher;
    }

    private static List<VoucherInstruction> instructionFor(String serialNo) {
        VoucherInstruction instruction = new VoucherInstruction();
        instruction.setSerialNumber(serialNo);
        return List.of(instruction);
    }

    @Test
    void aSuspendChangesOnlyTheStatusItRead() {
        active();
        when(vouchers.changeStatus("S1", "02", "06")).thenReturn(1);
        List<FailedCaseDTO> failed = new ArrayList<>();

        service.validateAndSuspendVouchers(instructionFor("S1"), new RequestDTO(), failed, "SocialWelfare");

        assertThat(failed).isEmpty();
    }

    @Test
    void aVoucherRedeemedWhileBeingSuspendedStaysRedeemedAndTheSuspendIsReportedAsFailed() {
        active();
        // the redemption claimed it between the read and the update
        when(vouchers.changeStatus("S1", "02", "06")).thenReturn(0);
        List<FailedCaseDTO> failed = new ArrayList<>();

        service.validateAndSuspendVouchers(instructionFor("S1"), new RequestDTO(), failed, "SocialWelfare");

        assertThat(failed).hasSize(1);
    }

    @Test
    void aCancelThatLosesTheRaceIsReportedAsFailed() {
        active();
        when(vouchers.changeStatus("S1", "02", "03")).thenReturn(0);
        List<FailedCaseDTO> failed = new ArrayList<>();

        service.validateAndCancelVouchers(instructionFor("S1"), new RequestDTO(), failed, "SocialWelfare");

        assertThat(failed).hasSize(1);
    }
}
