package com.finflow.service;

import com.finflow.entity.*;
import com.finflow.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class FinFlowService {

    private final VendorRepository vendorRepo;
    private final InvoiceRepository invoiceRepo;
    private final PaymentTransactionRepository paymentRepo;
    private final StringRedisTemplate redisTemplate;
    private final KafkaTemplate<String, String> kafkaTemplate;

    private static final String SUMMARY_CACHE_KEY = "dashboard:summary";
    private static final String TOPIC_SETTLED = "invoice-settled-events";

    // API 1: Vendor Onboarding
    public Vendor createVendor(Vendor vendor) {
        vendor.setAvailableLimit(vendor.getCreditLimit());
        return vendorRepo.save(vendor);
    }

    // API 2: Create Invoice
    @Transactional
    public Invoice createInvoice(Long vendorId, Invoice invoice) {
        Vendor vendor = vendorRepo.findById(vendorId)
                .orElseThrow(() -> new RuntimeException("Vendor not found"));

        if (vendor.getAvailableLimit().compareTo(invoice.getAmount()) < 0) {
            throw new RuntimeException("Insufficient vendor credit limit");
        }

        vendor.setAvailableLimit(vendor.getAvailableLimit().subtract(invoice.getAmount()));
        vendorRepo.save(vendor);

        invoice.setVendor(vendor);
        invoice.setStatus("PENDING");
        invoice.setDiscountRate(BigDecimal.ZERO);
        invoice.setPayableAmount(invoice.getAmount());

        redisTemplate.delete(SUMMARY_CACHE_KEY); // Invalidate cache
        return invoiceRepo.save(invoice);
    }

    // API 3: List/Filter Invoices
    public List<Invoice> getInvoices(String status) {
        if (status != null && !status.isBlank()) {
            return invoiceRepo.findByStatus(status.toUpperCase());
        }
        return invoiceRepo.findAll();
    }

    // API 4: Approve with Dynamic Discounting
    @Transactional
    public Invoice approveInvoice(Long invoiceId, BigDecimal discountRate) {
        Invoice invoice = invoiceRepo.findById(invoiceId)
                .orElseThrow(() -> new RuntimeException("Invoice not found"));

        if (!"PENDING".equals(invoice.getStatus())) {
            throw new RuntimeException("Only PENDING invoices can be approved");
        }

        BigDecimal rate = discountRate != null ? discountRate : BigDecimal.ZERO;
        BigDecimal discount = invoice.getAmount()
                .multiply(rate)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

        invoice.setDiscountRate(rate);
        invoice.setPayableAmount(invoice.getAmount().subtract(discount));
        invoice.setStatus("APPROVED");

        redisTemplate.delete(SUMMARY_CACHE_KEY);
        return invoiceRepo.save(invoice);
    }

    // API 5: Idempotent Payment Settlement + Kafka Event
    @Transactional
    public PaymentTransaction settlePayment(Long invoiceId, String idempotencyKey) {
        String lockKey = "idempotency:" + idempotencyKey;
        Boolean isNew = redisTemplate.opsForValue().setIfAbsent(lockKey, "PROCESSING", Duration.ofMinutes(10));

        if (Boolean.FALSE.equals(isNew)) {
            return paymentRepo.findByIdempotencyKey(idempotencyKey)
                    .orElseThrow(() -> new RuntimeException("Duplicate request in progress"));
        }

        Invoice invoice = invoiceRepo.findById(invoiceId)
                .orElseThrow(() -> new RuntimeException("Invoice not found"));

        if (!"APPROVED".equals(invoice.getStatus())) {
            throw new RuntimeException("Invoice must be APPROVED before settlement");
        }

        invoice.setStatus("PAID");
        invoiceRepo.save(invoice);

        // Restore vendor available credit limit
        Vendor vendor = invoice.getVendor();
        vendor.setAvailableLimit(vendor.getAvailableLimit().add(invoice.getAmount()));
        vendorRepo.save(vendor);

        PaymentTransaction tx = PaymentTransaction.builder()
                .invoiceId(invoice.getId())
                .idempotencyKey(idempotencyKey)
                .amountPaid(invoice.getPayableAmount())
                .status("SUCCESS")
                .createdAt(LocalDateTime.now())
                .build();
        PaymentTransaction savedTx = paymentRepo.save(tx);

        redisTemplate.delete(SUMMARY_CACHE_KEY);

        // Publish async reconciliation event to Kafka
        String eventPayload = String.format("{\"txId\":%d,\"invoiceId\":%d,\"amount\":%s}",
                savedTx.getId(), invoice.getId(), savedTx.getAmountPaid());
        kafkaTemplate.send(TOPIC_SETTLED, String.valueOf(invoice.getId()), eventPayload);

        return savedTx;
    }

    // API 6: Dashboard Summary with Redis Caching
    public Map<String, Object> getDashboardSummary() {
        List<Invoice> all = invoiceRepo.findAll();
        BigDecimal pendingAmount = all.stream()
                .filter(i -> !"PAID".equals(i.getStatus()))
                .map(Invoice::getPayableAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal totalDiscountSaved = all.stream()
                .filter(i -> "PAID".equals(i.getStatus()))
                .map(i -> i.getAmount().subtract(i.getPayableAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalInvoices", all.size());
        summary.put("pendingPayableAmount", pendingAmount);
        summary.put("totalDiscountSaved", totalDiscountSaved);

        redisTemplate.opsForValue().set(SUMMARY_CACHE_KEY, summary.toString(), Duration.ofMinutes(5));
        return summary;
    }
}