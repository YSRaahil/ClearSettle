
package com.clearsettle.service;

import java.math.BigDecimal;

import com.clearsettle.dto.PaymentRequest;
import com.clearsettle.dto.PaymentResponse;
import com.clearsettle.entity.Transaction;
import com.clearsettle.entity.TransactionStatus;
import com.clearsettle.entity.User;
import com.clearsettle.entity.TransactionType;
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

import java.util.Optional;
import java.util.UUID;

@Service
public class PaymentService {

    private final UserRepository userRepository;
    private final WalletRepository walletRepository;
    private final TransactionRepository transactionRepository;
    private final IdempotencyService idempotencyService;
    private final TransactionTemplate transactionTemplate;
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    public PaymentService(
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

    public PaymentResponse processPayment(
            String authenticatedEmail,
            String idempotencyKey,
            PaymentRequest request) {

        validateRequest(idempotencyKey, request);

        User sender = userRepository.findByEmail(authenticatedEmail)
                .orElseThrow(() ->
                        PaymentException.notFound(
                                "Authenticated sender not found"
                        )
                );

        UUID senderId = sender.getId();

        String requestHash =
                idempotencyService.generateRequestHash(
                        request.receiverWalletId(),
                        request.amount(),
                        request.description()
                );

        // 1. Fast Redis lookup.
        Optional<PaymentResponse> cached =
                idempotencyService.findCachedResponse(
                        senderId,
                        idempotencyKey,
                        requestHash
                );

        if (cached.isPresent()) {
            return cached.get();
        }

        // 2. PostgreSQL is the authoritative idempotency store.
        Optional<Transaction> existing =
                transactionRepository.findBySenderIdAndIdempotencyKey(
                        senderId,
                        idempotencyKey
                );

        if (existing.isPresent()) {
            return replayExisting(
                    existing.get(),
                    senderId,
                    request,
                    requestHash
            );
        }

        PaymentResponse response;

        try {
            // 3. Execute and commit the complete payment.
            response = transactionTemplate.execute(status ->
                    executePayment(
                            senderId,
                            idempotencyKey,
                            request,
                            requestHash
                    )
            );

        } catch (DataIntegrityViolationException ex) {

            // A concurrent request may have inserted the same key.
            Optional<Transaction> duplicate =
                    transactionRepository
                            .findBySenderIdAndIdempotencyKey(
                                    senderId,
                                    idempotencyKey
                            );

            if (duplicate.isPresent()) {
                return replayExisting(
                        duplicate.get(),
                        senderId,
                        request,
                        requestHash
                );
            }

            throw ex;

        } catch (ConcurrencyFailureException ex) {
                log.error("Payment concurrency failure. Sender={}, key={}",
                                senderId, idempotencyKey, ex);
                throw PaymentException.concurrentConflict();
        }

        if (response == null) {
            throw new IllegalStateException(
                    "Payment transaction returned no response"
            );
        }

        // 4. PostgreSQL has committed before Redis is updated.
        idempotencyService.cacheResponse(
                senderId,
                idempotencyKey,
                requestHash,
                response
        );

        return response;
    }

    private PaymentResponse executePayment(
            UUID senderId,
            String idempotencyKey,
            PaymentRequest request,
            String requestHash) {

        User sender = userRepository.getReferenceById(senderId);

        UUID senderWalletId = walletRepository.findWalletIdByUserId(senderId)
        .orElseThrow(() ->
                PaymentException.notFound("Sender wallet not found")
        );

UUID receiverWalletId = request.receiverWalletId();

if (senderWalletId.equals(receiverWalletId)) {
    throw PaymentException.invalidRequest(
            "Cannot transfer funds to your own wallet"
    );
}

// Always acquire locks in deterministic UUID order.
UUID firstId;
UUID secondId;

if (senderWalletId.compareTo(receiverWalletId) < 0) {
    firstId = senderWalletId;
    secondId = receiverWalletId;
} else {
    firstId = receiverWalletId;
    secondId = senderWalletId;
}

Wallet firstWallet = walletRepository.findByIdForUpdate(firstId)
        .orElseThrow(() ->
                PaymentException.notFound("Wallet not found")
        );

Wallet secondWallet = walletRepository.findByIdForUpdate(secondId)
        .orElseThrow(() ->
                PaymentException.notFound("Wallet not found")
        );

Wallet lockedSender =
        firstWallet.getId().equals(senderWalletId)
                ? firstWallet : secondWallet;

Wallet lockedReceiver =
        firstWallet.getId().equals(receiverWalletId)
                ? firstWallet : secondWallet;

// Critical: check PostgreSQL again AFTER acquiring both locks.
Optional<Transaction> existing =
        transactionRepository.findBySenderIdAndIdempotencyKey(
                senderId,
                idempotencyKey
        );

if (existing.isPresent()) {
    return replayExisting(
            existing.get(),
            senderId,
            request,
            requestHash
    );
}
        if (lockedSender.getBalance().compareTo(request.amount()) < 0) {
            throw PaymentException.insufficientBalance();
        }

        User receiver = lockedReceiver.getUser();

        // 6. Perform both balance changes inside one transaction.
        lockedSender.debit(request.amount());
        lockedReceiver.credit(request.amount());

        // 7. Persist the completed transaction.
       Transaction transaction = new Transaction(
            sender,
            receiver,
            request.amount(),
            "INR",
            TransactionStatus.COMPLETED,
            idempotencyKey,
            requestHash
        );
        Transaction saved =
                transactionRepository.saveAndFlush(transaction);

        return new PaymentResponse(
                saved.getId(),
                lockedSender.getId(),
                lockedReceiver.getId(),
                saved.getAmount(),
                saved.getCurrency(),
                saved.getStatus(),
                "Payment completed successfully",
                saved.getCreatedAt()
        );
    }

    private PaymentResponse replayExisting(
            Transaction existing,
            UUID senderId,
            PaymentRequest request,
            String requestHash) {

        if (existing.getTransactionType() != TransactionType.PAYMENT) {
            throw PaymentException.idempotencyConflict();
        }

        if (!existing.getRequestHash().equals(requestHash)) {
            throw PaymentException.idempotencyConflict();
        }

        if (existing.getStatus() != TransactionStatus.COMPLETED) {
            throw PaymentException.concurrentConflict();
        }

        Wallet senderWallet =
                walletRepository.findByUserId(senderId)
                        .orElseThrow(() ->
                                PaymentException.notFound(
                                        "Sender wallet not found"
                                )
                        );

        return new PaymentResponse(
                existing.getId(),
                senderWallet.getId(),
                request.receiverWalletId(),
                existing.getAmount(),
                existing.getCurrency(),
                existing.getStatus(),
                "Payment already processed",
                existing.getCreatedAt()
        );
    }

    private void validateRequest(
        String idempotencyKey,
        PaymentRequest request) {

    if (idempotencyKey == null
            || idempotencyKey.isBlank()
            || idempotencyKey.length() > 100) {

        throw PaymentException.invalidRequest(
                "A valid Idempotency-Key header is required"
        );
    }

    if (request == null
            || request.receiverWalletId() == null
            || request.amount() == null) {

        throw PaymentException.invalidRequest(
                "Receiver wallet and payment amount are required"
        );
    }

    BigDecimal amount = request.amount();

    if (amount.signum() <= 0
            || amount.stripTrailingZeros().scale() > 4
            || amount.precision() - amount.scale() > 15) {

        throw PaymentException.invalidRequest(
                "Amount must have at most 15 integer digits and 4 decimal places"
        );
    }

    if (request.description() != null
            && request.description().length() > 255) {

        throw PaymentException.invalidRequest(
                "Description cannot exceed 255 characters"
        );

}   }
}
