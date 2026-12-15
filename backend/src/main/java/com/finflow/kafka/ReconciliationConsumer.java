package com.finflow.kafka;

import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class ReconciliationConsumer {

    @KafkaListener(topics = "invoice-settled-events", groupId = "finflow-reconciliation-group")
    public void consumeSettlementEvent(String message) {
        log.info("[RECONCILIATION AUDIT] Received settled event from Kafka: {}", message);
    }
}