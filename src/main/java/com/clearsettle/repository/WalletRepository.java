
package com.clearsettle.repository;

import com.clearsettle.entity.Wallet;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface WalletRepository
        extends JpaRepository<Wallet, UUID> {

    Optional<Wallet> findByUserId(UUID userId);

    Optional<Wallet> findByUser_Email(String email);

    boolean existsByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT w
        FROM Wallet w
        WHERE w.user.id = :userId
    """)
    Optional<Wallet> findByUserIdForUpdate(
            @Param("userId") UUID userId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT w
        FROM Wallet w
        WHERE w.id = :walletId
    """)
    Optional<Wallet> findByIdForUpdate(
            @Param("walletId") UUID walletId
    );
    @Query("""
        SELECT w.id
        FROM Wallet w
        WHERE w.user.id = :userId
    """)
    Optional<UUID> findWalletIdByUserId(
        @Param("userId") UUID userId
    );
}
