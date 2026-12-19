package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import static org.mifos.pheevouchermanagementsystem.util.RedemptionStatusEnum.FAILURE;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.ACTIVE;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.ZeebeClient;
import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.mifos.pheevouchermanagementsystem.data.RedeemVoucherResponseDTO;
import org.mifos.pheevouchermanagementsystem.domain.Voucher;
import org.mifos.pheevouchermanagementsystem.exception.VoucherNotFoundException;
import org.mifos.pheevouchermanagementsystem.repository.VoucherRepository;
import org.mifos.pheevouchermanagementsystem.service.SendCallbackService;
import org.mifos.pheevouchermanagementsystem.util.RedemptionFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class SendErrorWorker {

    @Autowired
    private ZeebeClient zeebeClient;

    @Autowired
    private ProducerTemplate producerTemplate;
    @Autowired
    private CamelContext camelContext;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private VoucherRepository voucherRepository;
    @Autowired
    private SendCallbackService sendCallbackService;

    private static final Logger logger = LoggerFactory.getLogger(SendErrorWorker.class);

    @PostConstruct
    public void setup() {
        zeebeClient.newWorker().jobType("send-failure-voucher").handler((client, job) -> {
            logger.info("Job '{}' started from process '{}' with key {}", job.getType(), job.getBpmnProcessId(), job.getKey());
            Map<String, Object> existingVariables = job.getVariablesAsMap();
            String serialNumber = String.valueOf(existingVariables.get("voucherSerialNumber"));
            String reason = RedemptionFailure.reason(existingVariables);
            if (RedemptionFailure.reactivate(existingVariables)) {
                try {
                    Voucher voucher = voucherRepository.findBySerialNo(serialNumber)
                            .orElseThrow(() -> VoucherNotFoundException.voucherNotFound(serialNumber));
                    voucher.setStatus(ACTIVE.getValue());
                    voucherRepository.save(voucher);
                } catch (RuntimeException e) {
                    logger.error(e.getMessage());
                }
            } else {
                logger.error("Voucher {} stays UTILIZED: {}", serialNumber, reason);
            }
            // the source was told only of a redemption that succeeded (PHEE-578)
            Object callbackUrl = existingVariables.get("callbackURL");
            if (callbackUrl != null) {
                RedeemVoucherResponseDTO failure = new RedeemVoucherResponseDTO(FAILURE.getValue(), reason, serialNumber, null,
                        LocalDateTime.now(ZoneId.systemDefault()).toString(), String.valueOf(existingVariables.get("transactionId")));
                sendCallbackService.sendCallback(objectMapper.writeValueAsString(failure), callbackUrl.toString());
            }
            client.newCompleteCommand(job.getKey()).variables(existingVariables).send().join();
        }).name("send-failure-voucher").open();
    }
}
