package com.clearsettle.exception;

import org.springframework.http.HttpStatus;

public class PaymentException extends RuntimeException {

    private final HttpStatus status;

    public PaymentException(String message, HttpStatus status) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public static PaymentException invalidRequest(String message) {
        return new PaymentException(message, HttpStatus.BAD_REQUEST);
    }

    public static PaymentException notFound(String message) {
        return new PaymentException(message, HttpStatus.NOT_FOUND);
    }

    public static PaymentException forbidden(String message) {
        return new PaymentException(message, HttpStatus.FORBIDDEN);
    }

    public static PaymentException insufficientBalance() {
        return new PaymentException(
                "Insufficient wallet balance",
                HttpStatus.UNPROCESSABLE_ENTITY
        );
    }

    public static PaymentException idempotencyConflict() {
        return new PaymentException(
                "Idempotency key was already used with a different request",
                HttpStatus.CONFLICT
        );
    }

    public static PaymentException concurrentConflict() {
        return new PaymentException(
                "Payment encountered a concurrent modification. Please retry.",
                HttpStatus.CONFLICT
        );
    }

    public static PaymentException alreadyRefunded() {
        return new PaymentException(
                "This payment has already been refunded",
                HttpStatus.CONFLICT
        );
    }
}