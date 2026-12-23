package com.clearsettle.service;

import java.util.Optional;
import java.util.UUID;

import com.clearsettle.dto.PaymentResponse;
import com.clearsettle.dto.RefundRequest;
import com.clearsettle.entity.Transaction;
import com.clearsettle.entity.TransactionStatus;
import com.clearsettle.entity.TransactionType;
import com.clearsettle.entity.User;
import com.clearsettle.entity.Wallet;
import com.clearsettle.exception.PaymentException;
import com.clearsettle.repository.TransactionRepository;
import com.clearsettle.repository.UserRepository;
import com.clearsettle.repository.WalletRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RefundService {

    private static final Logger log =
            LoggerFactory.getLogger(RefundService.class);

    private final UserRepository userRepository;
    private final WalletRepository walletRepository;
    private final TransactionRepository transactionRepository;
    private final IdempotencyService idempotencyService;
    private final TransactionTemplate transactionTemplate;

    public RefundService(
            UserRepository userRepository,
            WalletRepository walletRepository,
            TransactionRepository transactionRepository,
            IdempotencyService idempotencyService,
            PlatformTransactionManager transactionManager) {

        this.userRepository = userRepository;
        this.walletRepository = walletRepository;
        this.transactionRepository = transactionRepository;
        this.idempotencyService = idempotencyService;

        this.transactionTemplate =
                new TransactionTemplate(transactionManager);
    }

    public PaymentResponse processRefund(
            String authenticatedEmail,
            UUID originalTransactionId,
            String idempotencyKey,
            RefundRequest request) {

        String reason = validateRequest(
                idempotencyKey,
                originalTransactionId,
                request
        );

        User authenticatedUser =
                userRepository.findByEmail(authenticatedEmail)
                        .orElseThrow(() ->
                                PaymentException.notFound(
                                        "Authenticated user not found"
                                )
                        );

        UUID userId = authenticatedUser.getId();

        try {

            PaymentResponse response =
                    transactionTemplate.execute(status ->
                            executeRefund(
                                    userId,
                                    originalTransactionId,
                                    idempotencyKey,
                                    reason
                            )
                    );

            if (response == null) {
                throw new IllegalStateException(
                        "Refund transaction returned no response"
                );
            }

            return response;

        } catch (DataIntegrityViolationException ex) {

            // Recover a refund committed by a concurrent request.
            return recoverDuplicateRefund(
                    userId,
                    originalTransactionId,
                    idempotencyKey,
                    reason
            );
} catch (ConcurrencyFailureException ex) {

    log.warn(
            "Refund concurrency event. Attempting idempotency recovery. User={}, transaction={}, key={}",
            userId,
            originalTransactionId,
            idempotencyKey,
            ex
    );

    return recoverDuplicateRefund(
            userId,
            originalTransactionId,
            idempotencyKey,
            reason
    );
}

    }

    private PaymentResponse executeRefund(
            UUID userId,
            UUID originalTransactionId,
            String idempotencyKey,
            String reason) {

        // 1. Load the original payment and both parties.
        Transaction original =
                transactionRepository.findWithPartiesById(
                        originalTransactionId
                ).orElseThrow(() ->
                        PaymentException.notFound(
                                "Original transaction not found"
                        )
                );

        // 2. Only the original receiver can initiate a refund.
        if (!original.getReceiver().getId().equals(userId)) {
            throw PaymentException.forbidden(
                    "Only the original receiver can initiate a refund"
            );
        }

        // 3. Verify the original transaction.
        if (original.getTransactionType() != TransactionType.PAYMENT
                || original.getStatus() != TransactionStatus.COMPLETED) {

            throw PaymentException.invalidRequest(
                    "Only completed payments can be refunded"
            );
        }

        // The refund sender is the original receiver.
        UUID refundSenderId = original.getReceiver().getId();

        // 4. Generate a request hash containing the original payment,
        // amount and reason.
        String requestHash =
                idempotencyService.generateRequestHash(
                        originalTransactionId,
                        original.getAmount(),
                        reason
                );

        // 5. Check PostgreSQL idempotency before acquiring wallet locks.
        Optional<Transaction> existingByKey =
                transactionRepository.findBySenderAndTypeAndKey(
                        refundSenderId,
                        TransactionType.REFUND,
                        idempotencyKey
                );

        if (existingByKey.isPresent()) {
            return replayExistingRefund(
                    existingByKey.get(),
                    original,
                    refundSenderId,
                    requestHash
            );
        }

        // 6. Reject an already-refunded original payment.
        Optional<Transaction> existingRefund =
        transactionRepository.findByOriginalTransaction_Id(
                originalTransactionId
        );

if (existingRefund.isPresent()) {
    return replayOrRejectExistingRefund(
            existingRefund.get(),
            original,
            refundSenderId,
            idempotencyKey,
            requestHash
    );
}

        // 7. Resolve wallet IDs before acquiring locks.
        UUID refundSenderWalletId =
                findWalletId(refundSenderId, "Receiver");

        UUID refundReceiverId = original.getSender().getId();

        UUID refundReceiverWalletId =
                findWalletId(refundReceiverId, "Original sender");

        if (refundSenderWalletId.equals(refundReceiverWalletId)) {
            throw PaymentException.invalidRequest(
                    "Cannot refund a transaction to the same wallet"
            );
        }

        // 8. Acquire both wallet locks in deterministic UUID order.
        UUID firstId;
        UUID secondId;

        if (refundSenderWalletId.compareTo(refundReceiverWalletId) < 0) {
            firstId = refundSenderWalletId;
            secondId = refundReceiverWalletId;
        } else {
            firstId = refundReceiverWalletId;
            secondId = refundSenderWalletId;
        }

        Wallet firstWallet =
                walletRepository.findByIdForUpdate(firstId)
                        .orElseThrow(() ->
                                PaymentException.notFound(
                                        "Wallet not found"
                                )
                        );

        Wallet secondWallet =
                walletRepository.findByIdForUpdate(secondId)
                        .orElseThrow(() ->
                                PaymentException.notFound(
                                        "Wallet not found"
                                )
                        );

        Wallet refundSenderWallet =
                firstWallet.getId().equals(refundSenderWalletId)
                        ? firstWallet : secondWallet;

        Wallet refundReceiverWallet =
                firstWallet.getId().equals(refundReceiverWalletId)
                        ? firstWallet : secondWallet;

        // 9. Recheck idempotency AFTER acquiring both locks.
        Optional<Transaction> duplicateByKey =
                transactionRepository.findBySenderAndTypeAndKey(
                        refundSenderId,
                        TransactionType.REFUND,
                        idempotencyKey
                );

        if (duplicateByKey.isPresent()) {
            return replayExistingRefund(
                    duplicateByKey.get(),
                    original,
                    refundSenderId,
                    requestHash
            );
        }

        Optional<Transaction> duplicateRefund =
        transactionRepository.findByOriginalTransaction_Id(
                originalTransactionId
        );

if (duplicateRefund.isPresent()) {
    return replayOrRejectExistingRefund(
            duplicateRefund.get(),
            original,
            refundSenderId,
            idempotencyKey,
            requestHash
    );
}

        // 10. Check available funds before performing either operation.
        if (refundSenderWallet.getBalance()
                .compareTo(original.getAmount()) < 0) {

            throw PaymentException.insufficientBalance();
        }

        // 11. Reverse the original payment atomically.
        refundSenderWallet.debit(original.getAmount());

        refundReceiverWallet.credit(original.getAmount());

        // 12. Create a separate completed REFUND transaction.
        Transaction refund = new Transaction(
                original.getReceiver(),
                original.getSender(),
                original.getAmount(),
                original.getCurrency(),
                original,
                reason,
                idempotencyKey,
                requestHash
        );

        Transaction saved =
                transactionRepository.saveAndFlush(refund);

        return new PaymentResponse(
                saved.getId(),
                refundSenderWallet.getId(),
                refundReceiverWallet.getId(),
                saved.getAmount(),
                saved.getCurrency(),
                saved.getStatus(),
                "Refund completed successfully",
                saved.getCreatedAt()
        );
    }

private PaymentResponse replayOrRejectExistingRefund(
        Transaction existing,
        Transaction original,
        UUID refundSenderId,
        String idempotencyKey,
        String requestHash) {

    if (!existing.getIdempotencyKey().equals(idempotencyKey)) {
        throw PaymentException.alreadyRefunded();
    }

    return replayExistingRefund(
            existing,
            original,
            refundSenderId,
            requestHash
    );
}

    private PaymentResponse replayExistingRefund(
            Transaction existing,
            Transaction original,
            UUID refundSenderId,
            String requestHash) {

        // Prevent an idempotency key from being reused for another request.
        if (existing.getTransactionType() != TransactionType.REFUND) {
                throw PaymentException.idempotencyConflict();
        }

        if (!existing.getRequestHash().equals(requestHash)
        || existing.getOriginalTransaction() == null
        || !existing.getOriginalTransaction().getId()
                .equals(original.getId())
        || !existing.getSender().getId()
                .equals(original.getReceiver().getId())
        || !existing.getReceiver().getId()
                .equals(original.getSender().getId())) {

    throw PaymentException.idempotencyConflict();
}

        if (existing.getStatus() != TransactionStatus.COMPLETED) {
                throw PaymentException.concurrentConflict();
        }
        UUID senderWalletId =
                findWalletId(refundSenderId, "Refund sender");

        UUID receiverWalletId =
                findWalletId(original.getSender().getId(), "Refund receiver");

        return new PaymentResponse(
                existing.getId(),
                senderWalletId,
                receiverWalletId,
                existing.getAmount(),
                existing.getCurrency(),
                existing.getStatus(),
                "Refund already processed",
                existing.getCreatedAt()
        );
    }

    private PaymentResponse recoverDuplicateRefund(
            UUID userId,
            UUID originalTransactionId,
            String idempotencyKey,
            String reason) {

        // The failed transaction has rolled back. Read the committed result.
        Transaction original =
                transactionRepository.findWithPartiesById(
                        originalTransactionId
                ).orElseThrow(() ->
                        PaymentException.notFound(
                                "Original transaction not found"
                        )
                );

        if (!original.getReceiver().getId().equals(userId)) {
            throw PaymentException.forbidden(
                    "Only the original receiver can initiate a refund"
            );
        }

        String requestHash =
                idempotencyService.generateRequestHash(
                        originalTransactionId,
                        original.getAmount(),
                        reason
                );

        Optional<Transaction> committedRefund =
                transactionRepository.findByOriginalTransaction_Id(
                        originalTransactionId
                );

        if (committedRefund.isPresent()) {

            Transaction refund = committedRefund.get();

           if (!refund.getIdempotencyKey().equals(idempotencyKey)) {
    throw PaymentException.alreadyRefunded();
}

if (!refund.getRequestHash().equals(requestHash)) {
    throw PaymentException.idempotencyConflict();
}
            return replayExistingRefund(
                    refund,
                    original,
                    userId,
                    requestHash
            );
        }

        Optional<Transaction> committedByKey =
                transactionRepository.findBySenderAndTypeAndKey(
                        userId,
                        TransactionType.REFUND,
                        idempotencyKey
                );

        if (committedByKey.isPresent()) {
            return replayExistingRefund(
                    committedByKey.get(),
                    original,
                    userId,
                    requestHash
            );
        }

        throw PaymentException.concurrentConflict();
    }

    private UUID findWalletId(UUID userId, String description) {

        return walletRepository.findWalletIdByUserId(userId)
                .orElseThrow(() ->
                        PaymentException.notFound(
                                description + " wallet not found"
                        )
                );
    }

    private String validateRequest(
            String idempotencyKey,
            UUID originalTransactionId,
            RefundRequest request) {

        if (idempotencyKey == null
                || idempotencyKey.isBlank()
                || idempotencyKey.length() > 100) {

            throw PaymentException.invalidRequest(
                    "A valid Idempotency-Key header is required"
            );
        }

        if (originalTransactionId == null || request == null) {
            throw PaymentException.invalidRequest(
                    "Original transaction and refund reason are required"
            );
        }

        if (request.reason() == null
                || request.reason().isBlank()) {

            throw PaymentException.invalidRequest(
                    "Refund reason cannot be empty"
            );
        }

        String reason = request.reason().trim();

        if (reason.length() > 255) {
            throw PaymentException.invalidRequest(
                    "Refund reason cannot exceed 255 characters"
            );
        }

        return reason;
    }
}
