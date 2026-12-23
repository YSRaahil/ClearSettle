
package com.clearsettle.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "transactions",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uq_transaction_idempotency",
            columnNames = {"sender_user_id", "idempotency_key"}
        ),
        @UniqueConstraint(
            name = "uq_transaction_original_refund",
            columnNames = {"original_transaction_id"}
        )
    },
    indexes = {
        @Index(
            name = "idx_transactions_sender_created",
            columnList = "sender_user_id, created_at"
        ),
        @Index(
            name = "idx_transactions_receiver_created",
            columnList = "receiver_user_id, created_at"
        ),
        @Index(
            name = "idx_transactions_status",
            columnList = "status"
        )
    }
)
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sender_user_id", nullable = false)
    private User sender;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receiver_user_id", nullable = false)
    private User receiver;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency = "INR";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionStatus status = TransactionStatus.INITIATED;

    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false, length = 20)
    private TransactionType transactionType = TransactionType.PAYMENT;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "original_transaction_id")
    private Transaction originalTransaction;

    @Column(name = "refund_reason", length = 255)
    private String refundReason;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Transaction() {
    }

    // Existing payment constructor.
    // Preserves compatibility with PaymentService.
    public Transaction(
            User sender,
            User receiver,
            BigDecimal amount,
            String currency,
            TransactionStatus status,
            String idempotencyKey,
            String requestHash
    ) {
        this.sender = sender;
        this.receiver = receiver;
        this.amount = amount;
        this.currency = currency;
        this.status = status;
        this.transactionType = TransactionType.PAYMENT;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
    }

    // Refund constructor.
    public Transaction(
            User sender,
            User receiver,
            BigDecimal amount,
            String currency,
            Transaction originalTransaction,
            String refundReason,
            String idempotencyKey,
            String requestHash
    ) {
        this.sender = sender;
        this.receiver = receiver;
        this.amount = amount;
        this.currency = currency;
        this.status = TransactionStatus.COMPLETED;
        this.transactionType = TransactionType.REFUND;
        this.originalTransaction = originalTransaction;
        this.refundReason = refundReason;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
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

    public User getSender() {
        return sender;
    }

    public void setSender(User sender) {
        this.sender = sender;
    }

    public User getReceiver() {
        return receiver;
    }

    public void setReceiver(User receiver) {
        this.receiver = receiver;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public TransactionStatus getStatus() {
        return status;
    }

    public void setStatus(TransactionStatus status) {
        this.status = status;
    }

    public TransactionType getTransactionType() {
        return transactionType;
    }

    public Transaction getOriginalTransaction() {
        return originalTransaction;
    }

    public String getRefundReason() {
        return refundReason;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public void setRequestHash(String requestHash) {
        this.requestHash = requestHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
