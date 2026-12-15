package com.finflow.controller;

import com.finflow.entity.*;
import com.finflow.service.FinFlowService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
public class FinFlowController {

    private final FinFlowService service;

    @PostMapping("/vendors")
    public ResponseEntity<Vendor> createVendor(@RequestBody Vendor vendor) {
        return ResponseEntity.ok(service.createVendor(vendor));
    }

    @PostMapping("/invoices")
    public ResponseEntity<Invoice> createInvoice(@RequestParam Long vendorId, @RequestBody Invoice invoice) {
        return ResponseEntity.ok(service.createInvoice(vendorId, invoice));
    }

    @GetMapping("/invoices")
    public ResponseEntity<List<Invoice>> getInvoices(@RequestParam(required = false) String status) {
        return ResponseEntity.ok(service.getInvoices(status));
    }

    @PatchMapping("/invoices/{id}/approve")
    public ResponseEntity<Invoice> approveInvoice(
            @PathVariable Long id,
            @RequestParam(defaultValue = "2.5") BigDecimal discountRate) {
        return ResponseEntity.ok(service.approveInvoice(id, discountRate));
    }

    @PostMapping("/payments/settle")
    public ResponseEntity<PaymentTransaction> settlePayment(
            @RequestParam Long invoiceId,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return ResponseEntity.ok(service.settlePayment(invoiceId, idempotencyKey));
    }

    @GetMapping("/dashboard/summary")
    public ResponseEntity> getSummary() {
        return ResponseEntity.ok(service.getDashboardSummary());
    }
}