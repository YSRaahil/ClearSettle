
package com.clearsettle.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record WalletResponse(
        UUID walletId,
        BigDecimal balance,
        Long version,
        Instant createdAt,
        Instant updatedAt
) {
}
