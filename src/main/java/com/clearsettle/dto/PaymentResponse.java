
package com.clearsettle.dto;

import com.clearsettle.entity.TransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentResponse(

        UUID transactionId,

        UUID senderWalletId,

        UUID receiverWalletId,

        BigDecimal amount,

        String currency,

        TransactionStatus status,

        String message,

        Instant createdAt

) {
}
