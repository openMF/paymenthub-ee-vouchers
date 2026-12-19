package org.mifos.pheevouchermanagementsystem.zeebe.worker;

import static org.mifos.pheevouchermanagementsystem.util.RedemptionStatusEnum.FAILURE;
import static org.mifos.pheevouchermanagementsystem.util.RedemptionStatusEnum.OUTCOME_UNKNOWN;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.ACTIVE;
import static org.mifos.pheevouchermanagementsystem.util.VoucherStatusEnum.UTILIZED;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.ZeebeClient;
import io.camunda.zeebe.client.api.response.ActivatedJob;
import io.camunda.zeebe.client.api.worker.JobClient;
import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.mifos.pheevouchermanagementsystem.data.RedeemVoucherResponseDTO;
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
        zeebeClient.newWorker().jobType("send-failure-voucher").handler(this::handle).name("send-failure-voucher").open();
    }

    /**
     * Re-opens the voucher when nothing was paid, and tells the source: FAILURE, or OUTCOME_UNKNOWN when it may be
     * paid.
     */
    void handle(JobClient client, ActivatedJob job) throws JsonProcessingException {
        logger.info("Job '{}' started from process '{}' with key {}", job.getType(), job.getBpmnProcessId(), job.getKey());
        Map<String, Object> existingVariables = job.getVariablesAsMap();
        String serialNumber = String.valueOf(existingVariables.get("voucherSerialNumber"));
        String reason = RedemptionFailure.reason(existingVariables);
        boolean reactivate = RedemptionFailure.reactivate(existingVariables);
        if (reactivate) {
            // only from UTILIZED: a repeat of this job mustn't re-open a voucher another redemption has claimed
            // since
            if (voucherRepository.changeStatus(serialNumber, UTILIZED.getValue(), ACTIVE.getValue()) == 1) {
                logger.info("Voucher {} can be used again: {}", serialNumber, reason);
            } else {
                logger.warn("Voucher {} wasn't re-activated: it isn't UTILIZED any more", serialNumber);
            }
        } else {
            logger.error("Voucher {} stays UTILIZED: {}", serialNumber, reason);
        }
        // the source was told only of a redemption that succeeded (PHEE-578). A payment that may still complete is
        // OUTCOME_UNKNOWN, not FAILURE, so the source doesn't take it as not paid
        Object callbackUrl = existingVariables.get("callbackURL");
        if (callbackUrl != null) {
            Object amount = existingVariables.get("amount");
            RedeemVoucherResponseDTO failure = new RedeemVoucherResponseDTO((reactivate ? FAILURE : OUTCOME_UNKNOWN).getValue(), reason,
                    serialNumber, amount == null ? null : amount.toString(), LocalDateTime.now(ZoneId.systemDefault()).toString(),
                    String.valueOf(existingVariables.get("transactionId")));
            sendCallbackService.sendCallback(objectMapper.writeValueAsString(failure), callbackUrl.toString());
        }
        client.newCompleteCommand(job.getKey()).variables(existingVariables).send().join();
    }
}
