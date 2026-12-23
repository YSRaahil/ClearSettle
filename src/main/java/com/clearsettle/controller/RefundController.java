
package com.clearsettle.controller;

import com.clearsettle.dto.PaymentResponse;
import com.clearsettle.dto.RefundRequest;
import com.clearsettle.service.RefundService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/refunds")
public class RefundController {

    private final RefundService refundService;

    public RefundController(RefundService refundService) {
        this.refundService = refundService;
    }

    @PostMapping("/{transactionId}")
    public ResponseEntity<PaymentResponse> refundPayment(
            Authentication authentication,
            @PathVariable UUID transactionId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody RefundRequest request) {

        PaymentResponse response = refundService.processRefund(
                authentication.getName(),
                transactionId,
                idempotencyKey,
                request
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}
