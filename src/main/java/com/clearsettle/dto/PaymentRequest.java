
package com.clearsettle.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record PaymentRequest(

        @NotNull(message = "Receiver wallet ID is required")
        UUID receiverWalletId,

        @NotNull(message = "Payment amount is required")
        @Positive(message = "Payment amount must be greater than zero")
        @Digits(
                integer = 15,
                fraction = 4,
                message = "Amount must have at most 15 integer digits and 4 decimal places"
        )
        BigDecimal amount,

        @Size(max = 255, message = "Description cannot exceed 255 characters")
        String description

) {
}
