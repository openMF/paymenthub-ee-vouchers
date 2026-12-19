package org.mifos.pheevouchermanagementsystem.service;

import static org.mifos.pheevouchermanagementsystem.util.RedemptionStatusEnum.FAILURE;
import static org.mifos.pheevouchermanagementsystem.util.RedemptionStatusEnum.SUCCESS;
import static org.mifos.pheevouchermanagementsystem.util.UniqueIDGenerator.generateUniqueNumber;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.ACTIVE;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.UTILIZED;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.security.spec.InvalidKeySpecException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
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
                    // nothing was paid: the voucher can be used again, and the source is told rather than left waiting
                    logger.error("Voucher {}: the redemption workflow didn't start: {}", voucher.getSerialNo(), e.getMessage());
                    voucherRepository.changeStatus(voucher.getSerialNo(), UTILIZED.getValue(), ACTIVE.getValue());
                    sendCallbackService.sendCallback(
                            objectMapper.writeValueAsString(new RedeemVoucherResponseDTO(FAILURE.getValue(),
                                    "The redemption couldn't start; the voucher can be used again", voucher.getSerialNo(),
                                    voucher.getAmount().toString(), LocalDateTime.now(ZoneId.systemDefault()).toString(), null)),
                            callbackURL);
                }
            } else {
                // the reason and the serial number, so the source can tell which voucher was refused and why; it was
                // always "Utilized!" and echoed the encrypted secret (PHEE-578)
                boolean ownVoucher = registeringInstitutionId != null
                        && registeringInstitutionId.equals(voucher.getRegisteringInstitutionId());
                sendFailure(refusalReason(voucher, registeringInstitutionId), ownVoucher ? voucher.getSerialNo() : null, callbackURL);
            }
        } catch (RuntimeException | NoSuchPaddingException | IllegalBlockSizeException | NoSuchAlgorithmException | BadPaddingException
                | InvalidKeySpecException | InvalidKeyException | JsonProcessingException e) {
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
        try {
            sendCallbackService.sendCallback(objectMapper.writeValueAsString(new RedeemVoucherResponseDTO(FAILURE.getValue(), message,
                    serialNo, "", LocalDateTime.now(ZoneId.systemDefault()).toString(), null)), callbackURL);
        } catch (JsonProcessingException | RuntimeException e) {
            logger.error("The redemption's failure callback wasn't sent: {}", e.getMessage());
        }
    }
}
