package org.mifos.pheevouchermanagementsystem.service;

import static org.mifos.pheevouchermanagementsystem.util.RedemptionStatusEnum.FAILURE;
import static org.mifos.pheevouchermanagementsystem.util.RedemptionStatusEnum.OUTCOME_UNKNOWN;
import static org.mifos.pheevouchermanagementsystem.util.RedemptionStatusEnum.SUCCESS;
import static org.mifos.pheevouchermanagementsystem.util.UniqueIDGenerator.generateUniqueNumber;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.ACTIVE;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.UTILIZED;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.api.command.ClientException;
import io.camunda.zeebe.client.api.command.ClientStatusException;
import io.grpc.Status;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.security.spec.InvalidKeySpecException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import javax.crypto.BadPaddingException;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.NoSuchPaddingException;
import org.mifos.connector.common.util.SecurityUtil;
import org.mifos.pheevouchermanagementsystem.data.RedeemVoucherRequestDTO;
import org.mifos.pheevouchermanagementsystem.data.RedeemVoucherResponseDTO;
import org.mifos.pheevouchermanagementsystem.domain.Voucher;
import org.mifos.pheevouchermanagementsystem.exception.VoucherNotFoundException;
import org.mifos.pheevouchermanagementsystem.repository.VoucherRepository;
import org.mifos.pheevouchermanagementsystem.zeebe.ZeebeProcessStarter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
public class RedeemVoucherService {

    private final VoucherRepository voucherRepository;
    private final ObjectMapper objectMapper;
    private static final Logger logger = LoggerFactory.getLogger(RedeemVoucherService.class);
    @Autowired
    ZeebeProcessStarter zeebeProcessStarter;

    @Value("${paymentAdvice}")
    Boolean paymentAdvice;

    @Autowired
    EncryptionService encryptionService;
    @Autowired
    SendCallbackService sendCallbackService;

    @Autowired
    public RedeemVoucherService(VoucherRepository voucherRepository, ObjectMapper objectMapper) {
        this.voucherRepository = voucherRepository;
        this.objectMapper = objectMapper;
    }

    public RedeemVoucherResponseDTO redeemVoucher(RedeemVoucherRequestDTO redeemVoucherRequestDTO, String registeringInstitutionId) {
        String transactionId = generateUniqueNumber(10);
        Voucher voucher = null;
        try {
            // find voucher by voucher no / secret code
            String voucherNumber = encryptionService.decrypt(redeemVoucherRequestDTO.getVoucherSecretNumber());
            voucher = voucherRepository.findByVoucherNo(SecurityUtil.hash(voucherNumber))
                    .orElseThrow(() -> VoucherNotFoundException.voucherNotFound(redeemVoucherRequestDTO.getVoucherSecretNumber()));
            if (voucher.getStatus().equals(ACTIVE.getValue())
                    && voucher.getExpiryDate().toLocalDate().isAfter(LocalDate.now(ZoneId.systemDefault()))
                    && voucher.getVoucherNo().equals(SecurityUtil.hash(voucherNumber))
                    && voucher.getRegisteringInstitutionId().equals(registeringInstitutionId)
                    // claimed in one statement: of two redemptions at once, one wins (PHEE-578)
                    && voucherRepository.changeStatus(voucher.getSerialNo(), ACTIVE.getValue(), UTILIZED.getValue()) == 1) {
                voucher.setStatus(UTILIZED.getValue());
            } else {
                return new RedeemVoucherResponseDTO(FAILURE.getValue(), "Voucher Details Invalid!",
                        redeemVoucherRequestDTO.getVoucherSecretNumber(), voucher.getAmount().toString(),
                        LocalDateTime.now(ZoneId.systemDefault()).toString(), transactionId);
            }
        } catch (RuntimeException e) {
            logger.error(e.getMessage());
            return new RedeemVoucherResponseDTO(FAILURE.getValue(), "Voucher Not Found!", redeemVoucherRequestDTO.getVoucherSecretNumber(),
                    "", LocalDateTime.now(ZoneId.systemDefault()).toString(), transactionId);
        } catch (NoSuchPaddingException | IllegalBlockSizeException | NoSuchAlgorithmException | BadPaddingException
                | InvalidKeySpecException | InvalidKeyException e) {
            logger.error(e.getMessage());
            return new RedeemVoucherResponseDTO(FAILURE.getValue(), "Voucher number invalid!",
                    redeemVoucherRequestDTO.getVoucherSecretNumber(), "", LocalDateTime.now(ZoneId.systemDefault()).toString(),
                    transactionId);
        }
        return new RedeemVoucherResponseDTO(SUCCESS.getValue(), "Voucher redemption successful!",
                redeemVoucherRequestDTO.getVoucherSecretNumber(), voucher.getAmount().toString(),
                LocalDateTime.now(ZoneId.systemDefault()).toString(), transactionId);
    }

    @Async("asyncExecutor")
    public void redeemAndPay(RedeemVoucherRequestDTO redeemVoucherRequestDTO, String callbackURL, String registeringInstitutionId) {
        try {
            String voucherNumber = encryptionService.decrypt(redeemVoucherRequestDTO.getVoucherSecretNumber());
            Voucher voucher = voucherRepository.findByVoucherNo(SecurityUtil.hash(voucherNumber))
                    .orElseThrow(() -> VoucherNotFoundException.voucherNotFound(redeemVoucherRequestDTO.getVoucherSecretNumber()));
            if (voucher.getStatus().equals(ACTIVE.getValue())
                    && voucher.getExpiryDate().toLocalDate().isAfter(LocalDate.now(ZoneId.systemDefault()))
                    && voucher.getVoucherNo().equals(SecurityUtil.hash(voucherNumber))
                    && voucher.getRegisteringInstitutionId().equals(registeringInstitutionId)
                    // claimed in one statement: of two redemptions at once, only one starts a payment (PHEE-578)
                    && voucherRepository.changeStatus(voucher.getSerialNo(), ACTIVE.getValue(), UTILIZED.getValue()) == 1) {
                Map<String, Object> extraVariables = new HashMap<>();
                extraVariables.put("payeeIdentity", voucher.getPayeeFunctionalId());
                extraVariables.put("registeringInstitutionId", registeringInstitutionId);
                extraVariables.put("callbackURL", callbackURL);
                extraVariables.put("amount", voucher.getAmount());
                extraVariables.put("currency", voucher.getCurrency());
                // the serial number, which the workers look the voucher up by; it was the secret number, so a failed
                // redemption never found its voucher to re-activate it (PHEE-578)
                extraVariables.put("voucherSerialNumber", voucher.getSerialNo());
                extraVariables.put("paymentAdvice", paymentAdvice);
                try {
                    zeebeProcessStarter.startZeebeWorkflow("redeem_and_pay_voucher", null, extraVariables);
                } catch (RuntimeException e) {
                    workflowDidNotStart(voucher, e, callbackURL);
                }
            } else {
                // the reason and the serial number, so the source can tell which voucher was refused and why; it was
                // always "Utilized!" and echoed the encrypted secret (PHEE-578)
                boolean ownVoucher = registeringInstitutionId != null
                        && registeringInstitutionId.equals(voucher.getRegisteringInstitutionId());
                sendFailure(refusalReason(voucher, registeringInstitutionId), ownVoucher ? voucher.getSerialNo() : null, callbackURL);
            }
        } catch (RuntimeException | NoSuchPaddingException | IllegalBlockSizeException | NoSuchAlgorithmException | BadPaddingException
                | InvalidKeySpecException | InvalidKeyException e) {
            logger.error(e.getMessage());
            // the source is told rather than left waiting for a callback that never comes (PHEE-578)
            String message = e instanceof VoucherNotFoundException ? "Voucher Not Found!"
                    : e instanceof RuntimeException ? "The redemption couldn't be processed" : "Voucher number invalid!";
            sendFailure(message, null, callbackURL);
        }
    }

    /** Why a voucher found by its secret can't be redeemed now. */
    static String refusalReason(Voucher voucher, String registeringInstitutionId) {
        if (registeringInstitutionId == null || !registeringInstitutionId.equals(voucher.getRegisteringInstitutionId())) {
            return "Voucher Not Found!";
        }
        if (UTILIZED.getValue().equals(voucher.getStatus())) {
            return "Voucher number Utilized!";
        }
        if (!ACTIVE.getValue().equals(voucher.getStatus())) {
            return "The voucher isn't active (status " + voucher.getStatus() + ")";
        }
        if (!voucher.getExpiryDate().toLocalDate().isAfter(LocalDate.now(ZoneId.systemDefault()))) {
            return "The voucher has expired";
        }
        // it was ACTIVE when read and another redemption claimed it first
        return "Voucher number Utilized!";
    }

    private void sendFailure(String message, String serialNo, String callbackURL) {
        send(FAILURE.getValue(), message, serialNo, "", callbackURL);
    }

    private void send(String status, String message, String serialNo, String amount, String callbackURL) {
        try {
            sendCallbackService.sendCallback(objectMapper.writeValueAsString(new RedeemVoucherResponseDTO(status, message, serialNo, amount,
                    LocalDateTime.now(ZoneId.systemDefault()).toString(), null)), callbackURL);
        } catch (JsonProcessingException | RuntimeException e) {
            logger.error("The redemption's callback wasn't sent: {}", e.getMessage());
        }
    }

    /**
     * The redemption workflow's start failed. Only when Zeebe refused the command (or it was never sent) is nothing
     * paid, so only then is the voucher re-opened. A timeout or a lost connection may come after the broker created the
     * instance, which then pays: the voucher stays used and the source is told the outcome is unknown (PHEE-578).
     */
    void workflowDidNotStart(Voucher voucher, RuntimeException failure, String callbackURL) {
        String serialNo = voucher.getSerialNo();
        String amount = String.valueOf(voucher.getAmount());
        if (!startRefused(failure)) {
            logger.error("Voucher {}: the redemption workflow may have started ({}); the voucher stays used until an operator checks it",
                    serialNo, failure.getMessage());
            send(OUTCOME_UNKNOWN.getValue(), "The redemption may have started; the voucher stays used until its payment is checked",
                    serialNo, amount, callbackURL);
            return;
        }
        logger.error("Voucher {}: the redemption workflow didn't start: {}", serialNo, failure.getMessage());
        boolean reopened;
        try {
            reopened = voucherRepository.changeStatus(serialNo, UTILIZED.getValue(), ACTIVE.getValue()) == 1;
        } catch (RuntimeException e) {
            reopened = false;
        }
        if (reopened) {
            send(FAILURE.getValue(), "The redemption couldn't start; the voucher can be used again", serialNo, amount, callbackURL);
        } else {
            logger.error("Voucher {}: the redemption didn't start and the voucher couldn't be re-opened; it stays UTILIZED", serialNo);
            send(FAILURE.getValue(), "The redemption couldn't start, and the voucher couldn't be re-opened: ask the operator to re-open it",
                    serialNo, amount, callbackURL);
        }
    }

    private static final Set<Status.Code> REFUSED = Set.of(Status.Code.NOT_FOUND, Status.Code.INVALID_ARGUMENT,
            Status.Code.RESOURCE_EXHAUSTED, Status.Code.FAILED_PRECONDITION, Status.Code.PERMISSION_DENIED, Status.Code.UNAUTHENTICATED);

    /**
     * Whether a failed workflow start surely created no instance: Zeebe refused the command, or it was never sent. A
     * client error with another status (a deadline, an unavailable gateway) may come after the instance was created.
     */
    static boolean startRefused(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof ClientStatusException status) {
                return REFUSED.contains(status.getStatusCode());
            }
            if (t instanceof ClientException) {
                return false;
            }
        }
        return true;
    }
}
