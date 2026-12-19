package org.mifos.pheevouchermanagementsystem.service;

import static org.mifos.pheevouchermanagementsystem.service.ActivateVoucherService.validateRegisteringInstitutionId;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.ACTIVE;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.CANCELLED;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.EXPIRED;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.SUSPENDED;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.UTILIZED;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.mifos.pheevouchermanagementsystem.data.FailedCaseDTO;
import org.mifos.pheevouchermanagementsystem.data.RequestDTO;
import org.mifos.pheevouchermanagementsystem.data.VoucherInstruction;
import org.mifos.pheevouchermanagementsystem.data.VoucherLifecycleCallbackResponseDTO;
import org.mifos.pheevouchermanagementsystem.domain.Voucher;
import org.mifos.pheevouchermanagementsystem.exception.VoucherNotFoundException;
import org.mifos.pheevouchermanagementsystem.repository.ErrorTrackingRepository;
import org.mifos.pheevouchermanagementsystem.repository.VoucherRepository;
import org.mifos.pheevouchermanagementsystem.util.UniqueIDGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
public class VoucherLifecycleService {

    private final VoucherRepository voucherRepository;
    private final ErrorTrackingRepository errorTrackingRepository;
    private final SendCallbackService sendCallbackService;
    private final ObjectMapper objectMapper;

    private static final Logger logger = LoggerFactory.getLogger(VoucherLifecycleService.class);

    @Autowired
    public VoucherLifecycleService(VoucherRepository voucherRepository, ErrorTrackingRepository errorTrackingRepository,
            SendCallbackService sendCallbackService, ObjectMapper objectMapper) {
        this.voucherRepository = voucherRepository;
        this.errorTrackingRepository = errorTrackingRepository;
        this.sendCallbackService = sendCallbackService;
        this.objectMapper = objectMapper;
    }

    @Async("asyncExecutor")
    public void suspendVoucher(RequestDTO request, String callbackURL, String registeringInstitutionId) {
        List<VoucherInstruction> voucherInstructionList = request.getVoucherInstructions();
        List<FailedCaseDTO> failedCaseList = new ArrayList<>();
        validateAndSuspendVouchers(voucherInstructionList, request, failedCaseList, registeringInstitutionId);
        try {
            sendCallbackService.sendCallback(
                    objectMapper.writeValueAsString(new VoucherLifecycleCallbackResponseDTO(UniqueIDGenerator.generateUniqueNumber(12),
                            request.getRequestID(), failedCaseList.size(), failedCaseList)),
                    callbackURL);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }

    @Async("asyncExecutor")
    public void reactivateVoucher(RequestDTO request, String callbackURL, String registeringInstitutionId) {
        List<VoucherInstruction> voucherInstructionList = request.getVoucherInstructions();
        List<FailedCaseDTO> failedCaseList = new ArrayList<>();
        validateAndReactivateVouchers(voucherInstructionList, request, failedCaseList, registeringInstitutionId);
        try {
            sendCallbackService.sendCallback(
                    objectMapper.writeValueAsString(new VoucherLifecycleCallbackResponseDTO(UniqueIDGenerator.generateUniqueNumber(12),
                            request.getRequestID(), failedCaseList.size(), failedCaseList)),
                    callbackURL);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }

    @Async("asyncExecutor")
    public void cancelVoucher(RequestDTO request, String callbackURL, String registeringInstitutionId) {
        List<VoucherInstruction> voucherInstructionList = request.getVoucherInstructions();
        List<FailedCaseDTO> failedCaseList = new ArrayList<>();
        validateAndCancelVouchers(voucherInstructionList, request, failedCaseList, registeringInstitutionId);
        try {
            sendCallbackService.sendCallback(
                    objectMapper.writeValueAsString(new VoucherLifecycleCallbackResponseDTO(UniqueIDGenerator.generateUniqueNumber(12),
                            request.getRequestID(), failedCaseList.size(), failedCaseList)),
                    callbackURL);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }

    public void validateAndReactivateVouchers(List<VoucherInstruction> voucherInstructionList, RequestDTO request,
            List<FailedCaseDTO> failedCaseList, String registeringInstitutionId) {
        voucherInstructionList.stream().forEach(voucherInstruction -> {
            String requestID = request.getRequestID();
            Boolean isValidated = validateVoucherForReactivate(voucherInstruction, request);
            if (isValidated) {
                Voucher voucher = fetchVoucher(voucherInstruction);
                if (validateRegisteringInstitutionId(voucher, registeringInstitutionId)) {
                    if (!changeStatus(voucher, ACTIVE.getValue())) {
                        failedCaseList.add(new FailedCaseDTO(voucherInstruction.getSerialNumber(), STATUS_CHANGED_MEANWHILE));
                    }
                } else {
                    FailedCaseDTO failedCase = new FailedCaseDTO(voucherInstruction.getSerialNumber(),
                            "The voucher provided in the request does not correspond to the same registering ID.");
                    failedCaseList.add(failedCase);
                }
            } else {
                FailedCaseDTO failedCase = new FailedCaseDTO(voucherInstruction.getSerialNumber(), "Voucher validation failed.");
                failedCaseList.add(failedCase);
            }
        });
    }

    public void validateAndSuspendVouchers(List<VoucherInstruction> voucherInstructionList, RequestDTO request,
            List<FailedCaseDTO> failedCaseList, String registeringInstitutionId) {
        voucherInstructionList.stream().forEach(voucherInstruction -> {
            String requestID = request.getRequestID();
            Boolean isValidated = validateVoucherForSuspend(voucherInstruction, request);
            if (isValidated) {
                Voucher voucher = fetchVoucher(voucherInstruction);
                if (validateRegisteringInstitutionId(voucher, registeringInstitutionId)) {
                    if (!changeStatus(voucher, SUSPENDED.getValue())) {
                        failedCaseList.add(new FailedCaseDTO(voucherInstruction.getSerialNumber(), STATUS_CHANGED_MEANWHILE));
                    }
                } else {
                    FailedCaseDTO failedCase = new FailedCaseDTO(voucherInstruction.getSerialNumber(),
                            "The voucher provided in the request does not correspond to the same registering ID.");
                    failedCaseList.add(failedCase);
                }
            } else {
                FailedCaseDTO failedCase = new FailedCaseDTO(voucherInstruction.getSerialNumber(), "Voucher validation failed.");
                failedCaseList.add(failedCase);
            }
        });
    }

    public void validateAndCancelVouchers(List<VoucherInstruction> voucherInstructionList, RequestDTO request,
            List<FailedCaseDTO> failedCaseList, String registeringInstitutionId) {
        voucherInstructionList.stream().forEach(voucherInstruction -> {
            String requestID = request.getRequestID();
            Boolean isValidated = validateVoucherForCancel(voucherInstruction, request);
            if (isValidated) {
                Voucher voucher = fetchVoucher(voucherInstruction);
                if (validateRegisteringInstitutionId(voucher, registeringInstitutionId)) {
                    if (!changeStatus(voucher, CANCELLED.getValue())) {
                        failedCaseList.add(new FailedCaseDTO(voucherInstruction.getSerialNumber(), STATUS_CHANGED_MEANWHILE));
                    }
                } else {
                    FailedCaseDTO failedCase = new FailedCaseDTO(voucherInstruction.getSerialNumber(),
                            "The voucher provided in the request does not correspond to the same registering ID.");
                    failedCaseList.add(failedCase);
                }
            } else {
                FailedCaseDTO failedCase = new FailedCaseDTO(voucherInstruction.getSerialNumber(), "Voucher validation failed.");
                failedCaseList.add(failedCase);
            }
        });
    }

    public Boolean validateVoucherForReactivate(VoucherInstruction voucherInstruction, RequestDTO request) {
        if (voucherRepository.existsBySerialNo(voucherInstruction.getSerialNumber())) {
            Voucher voucher = fetchVoucher(voucherInstruction);
            return !voucher.getStatus().equals(EXPIRED.getValue()) && !voucher.getStatus().equals(UTILIZED.getValue())
                    && !voucher.getStatus().equals(CANCELLED.getValue());
        }
        return false;
    }

    public Boolean validateVoucherForCancel(VoucherInstruction voucherInstruction, RequestDTO request) {
        if (voucherRepository.existsBySerialNo(voucherInstruction.getSerialNumber())) {
            Voucher voucher = fetchVoucher(voucherInstruction);
            return !voucher.getStatus().equals(EXPIRED.getValue()) && !voucher.getStatus().equals(UTILIZED.getValue())
                    && !voucher.getStatus().equals(CANCELLED.getValue());
        }
        return false;
    }

    public Boolean validateVoucherForSuspend(VoucherInstruction voucherInstruction, RequestDTO request) {
        if (voucherRepository.existsBySerialNo(voucherInstruction.getSerialNumber())) {
            Voucher voucher = fetchVoucher(voucherInstruction);
            return !voucher.getStatus().equals(EXPIRED.getValue()) && !voucher.getStatus().equals(CANCELLED.getValue())
                    && !voucher.getStatus().equals(UTILIZED.getValue());
        }
        return false;
    }

    static final String STATUS_CHANGED_MEANWHILE = "The voucher's status changed while the request was handled (it may have been redeemed); "
            + "it was not changed.";

    /**
     * Moves the voucher to {@code status} only if it still has the status it was read with, in one statement
     * (PHEE-578). Saving the whole entity overwrote a redemption that claimed the voucher meanwhile: a voucher being
     * paid could become SUSPENDED, be reactivated and be paid again.
     *
     * @return whether the status was changed
     */
    public boolean changeStatus(Voucher voucher, String status) {
        try {
            return voucherRepository.changeStatus(voucher.getSerialNo(), voucher.getStatus(), status) == 1;
        } catch (RuntimeException e) {
            logger.error("Voucher {}: the status wasn't changed to {}: {}", voucher.getSerialNo(), status, e.getMessage());
            return false;
        }
    }

    public Voucher fetchVoucher(VoucherInstruction voucherInstruction) {
        return voucherRepository.findBySerialNo(voucherInstruction.getSerialNumber())
                .orElseThrow(() -> VoucherNotFoundException.voucherNotFound(voucherInstruction.getSerialNumber()));
    }
}
