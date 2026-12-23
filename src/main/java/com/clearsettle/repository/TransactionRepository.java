
package com.clearsettle.repository;

import com.clearsettle.entity.Transaction;
import com.clearsettle.entity.TransactionType;
import com.clearsettle.entity.TransactionStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface TransactionRepository
        extends JpaRepository<Transaction, UUID> {

    Optional<Transaction> findBySenderIdAndIdempotencyKey(
            UUID senderId,
            String idempotencyKey
    );

    boolean existsBySenderIdAndIdempotencyKey(
            UUID senderId,
            String idempotencyKey
    );

    @Query("""
        SELECT t
        FROM Transaction t
        JOIN FETCH t.sender
        JOIN FETCH t.receiver
        WHERE t.id = :transactionId
    """)
    Optional<Transaction> findWithPartiesById(
            @Param("transactionId") UUID transactionId
    );

    Optional<Transaction> findByOriginalTransaction_Id(
            UUID originalTransactionId
    );
    @Query("""
        SELECT t
        FROM Transaction t
        WHERE t.sender.id = :senderId
                AND t.transactionType = :type
                AND t.idempotencyKey = :key
        """)
        Optional<Transaction> findBySenderAndTypeAndKey(
                @Param("senderId") UUID senderId,
                @Param("type") TransactionType type,
                @Param("key") String key
        );
    @Query("""
        SELECT COUNT(t)
        FROM Transaction t
        WHERE t.sender.id = :senderId
                AND t.transactionType = :type
                AND t.status = :status
                AND t.createdAt < :beforeTime
        """)
long countPreviousTransactions(
        @Param("senderId") UUID senderId,
        @Param("type") TransactionType type,
        @Param("status") TransactionStatus status,
        @Param("beforeTime") Instant beforeTime
);


    @Query("""
        SELECT COUNT(t)
        FROM Transaction t
        WHERE t.sender.id = :senderId
          AND t.transactionType = :type
          AND t.status = :status
          AND t.createdAt >= :startTime
          AND t.createdAt <= :endTime
    """)
    long countTransactionsInTimeWindow(
            @Param("senderId") UUID senderId,
            @Param("type") TransactionType type,
            @Param("status") TransactionStatus status,
            @Param("startTime") Instant startTime,
            @Param("endTime") Instant endTime
    );
}
