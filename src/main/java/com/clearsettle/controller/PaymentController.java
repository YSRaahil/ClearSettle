
package com.clearsettle.controller;

import com.clearsettle.dto.PaymentRequest;
import com.clearsettle.dto.PaymentResponse;
import com.clearsettle.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping
    public ResponseEntity<PaymentResponse> processPayment(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody PaymentRequest request,
            Authentication authentication) {

        PaymentResponse response = paymentService.processPayment(
                authentication.getName(),
                idempotencyKey,
                request
        );

        return ResponseEntity.ok(response);
    }
}
