package com.clearsettle.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "wallets",
    indexes = {
        @Index(name = "idx_wallet_user", columnList = "user_id")
    }
)
public class Wallet {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal balance = BigDecimal.ZERO;

    @Version
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Wallet() {
    }

    public static Wallet create(User user, BigDecimal balance) {
        Wallet wallet = new Wallet();
        wallet.setUser(user);
        wallet.setBalance(balance);
        return wallet;
    }

    // Debit funds from the wallet
    public void debit(BigDecimal amount) {
        validateAmount(amount);

        if (balance.compareTo(amount) < 0) {
            throw new IllegalStateException(
                "Insufficient wallet balance"
            );
        }

        balance = balance.subtract(amount);
    }

    // Credit funds to the wallet
    public void credit(BigDecimal amount) {
        validateAmount(amount);

        BigDecimal newBalance = balance.add(amount);

        validateBalance(newBalance);

        balance = newBalance;
    }

    // Validate monetary amount
    private void validateAmount(BigDecimal amount) {
        if (amount == null
                || amount.signum() <= 0
                || amount.stripTrailingZeros().scale() > 4
                || amount.precision() > 19) {

            throw new IllegalArgumentException(
                "Invalid monetary amount"
            );
        }
    }

    // Validate wallet balance against NUMERIC(19,4)
    private void validateBalance(BigDecimal balance) {
    if (balance == null
            || balance.signum() < 0
            || balance.stripTrailingZeros().scale() > 4
            || balance.precision() - balance.scale() > 15) {

        throw new IllegalArgumentException(
            "Wallet balance exceeds supported precision"
        );
    }
}

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public void setBalance(BigDecimal balance) {
        validateBalance(balance);
        this.balance = balance;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
