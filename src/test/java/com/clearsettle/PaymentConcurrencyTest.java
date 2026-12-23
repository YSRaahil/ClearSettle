
package com.clearsettle;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.clearsettle.dto.PaymentRequest;
import com.clearsettle.dto.PaymentResponse;
import com.clearsettle.entity.Transaction;
import com.clearsettle.entity.TransactionStatus;
import com.clearsettle.entity.User;
import com.clearsettle.entity.Wallet;
import com.clearsettle.exception.PaymentException;
import com.clearsettle.repository.TransactionRepository;
import com.clearsettle.repository.UserRepository;
import com.clearsettle.repository.WalletRepository;
import com.clearsettle.service.PaymentService;

@SpringBootTest
@ActiveProfiles("test")
class PaymentConcurrencyTest {

    private static final int CONCURRENT_REQUESTS = 10;

    private static final BigDecimal INITIAL_BALANCE =
            new BigDecimal("1000.0000");

    private static final BigDecimal PAYMENT_AMOUNT =
            new BigDecimal("125.5000");

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TestData testData;
    private UUID alternateReceiverId;
    private UUID alternateReceiverWalletId;

@Test
void tenConcurrentPaymentsWithDifferentKeysCannotOverspend()
        throws Exception {

    testData = createTestData();

    ExecutorService executor =
            Executors.newFixedThreadPool(CONCURRENT_REQUESTS);

    CountDownLatch ready =
            new CountDownLatch(CONCURRENT_REQUESTS);

    CountDownLatch start =
            new CountDownLatch(1);

    List<Future<PaymentResponse>> futures =
            new ArrayList<>();

    try {
        for (int i = 0; i < CONCURRENT_REQUESTS; i++) {

            final int index = i;

            futures.add(executor.submit(() -> {
                ready.countDown();

                if (!start.await(15, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Concurrency start timed out"
                    );
                }

                PaymentRequest request = new PaymentRequest(
                        testData.receiverWalletId(),
                        PAYMENT_AMOUNT,
                        "Different-key concurrency test"
                );

                return paymentService.processPayment(
                        testData.senderEmail(),
                        testData.idempotencyKeys().get(index),
                        request
                );
            }));
        }

        assertTrue(ready.await(15, TimeUnit.SECONDS));
        start.countDown();

        int successful = 0;
        int rejected = 0;

        for (Future<PaymentResponse> future : futures) {
            try {
                PaymentResponse response =
                        future.get(45, TimeUnit.SECONDS);

                assertEquals(
                        TransactionStatus.COMPLETED,
                        response.status()
                );

                successful++;

            } catch (java.util.concurrent.ExecutionException ex) {

                PaymentException cause = assertInstanceOf(
                        PaymentException.class,
                        ex.getCause(),
                        "Only business payment rejections are expected"
                );
                assertNotNull(cause);

                rejected++;
            }
        }

        int expectedSuccessful =
                INITIAL_BALANCE.divideToIntegralValue(
                        PAYMENT_AMOUNT
                ).intValue();

        assertEquals(expectedSuccessful, successful);
        assertEquals(
                CONCURRENT_REQUESTS - expectedSuccessful,
                rejected
        );

        Wallet senderWallet =
                walletRepository.findByUserId(
                        testData.senderId()
                ).orElseThrow();

        Wallet receiverWallet =
                walletRepository.findById(
                        testData.receiverWalletId()
                ).orElseThrow();

        BigDecimal totalTransferred =
                PAYMENT_AMOUNT.multiply(
                        BigDecimal.valueOf(successful)
                );

        assertEquals(
                INITIAL_BALANCE.subtract(totalTransferred),
                senderWallet.getBalance()
        );

        assertEquals(
                INITIAL_BALANCE.add(totalTransferred),
                receiverWallet.getBalance()
        );

        for (String key : testData.idempotencyKeys()) {

    transactionRepository
            .findBySenderIdAndIdempotencyKey(
                    testData.senderId(),
                    key
            )
            .ifPresent(transaction -> {

                assertEquals(
                        TransactionStatus.COMPLETED,
                        transaction.getStatus()
                );

                assertEquals(
                        PAYMENT_AMOUNT,
                        transaction.getAmount()
                );

                assertEquals(
                        testData.receiverId(),
                        transaction.getReceiver().getId()
                );
            });
}

    } finally {
        start.countDown();
        executor.shutdown();

        if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(15, TimeUnit.SECONDS)
            );
        }
    }
}

@Test
void failedPaymentCanBeRetriedWithSameIdempotencyKey()
        throws Exception {

    testData = createTestData();

    String key = testData.idempotencyKeys().get(0);

    PaymentRequest request = new PaymentRequest(
            testData.receiverWalletId(),
            new BigDecimal("1250.0000"),
            "Failed payment retry test"
    );

    // Attempt 1: Insufficient balance.
    PaymentException exception = assertThrows(
            PaymentException.class,
            () -> paymentService.processPayment(
                    testData.senderEmail(),
                    key,
                    request
            )
    );

    assertNotNull(exception);

    // Confirm no transaction was persisted.
    assertTrue(
            transactionRepository
                    .findBySenderIdAndIdempotencyKey(
                            testData.senderId(),
                            key
                    )
                    .isEmpty(),
            "Failed payment must not persist a transaction"
    );

    // Add â‚¹500 to sender wallet and commit it.
    TransactionTemplate template =
            new TransactionTemplate(transactionManager);

    template.executeWithoutResult(status -> {

        Wallet senderWallet =
                walletRepository.findByUserId(
                        testData.senderId()
                ).orElseThrow();

        senderWallet.credit(new BigDecimal("500.0000"));

        walletRepository.saveAndFlush(senderWallet);
    });

    // Attempt 2: Same key, same request.
    PaymentResponse response =
            paymentService.processPayment(
                    testData.senderEmail(),
                    key,
                    request
            );

    assertEquals(
            TransactionStatus.COMPLETED,
            response.status()
    );

    // Verify exactly one transaction now exists.
    assertTrue(
            transactionRepository
                    .findBySenderIdAndIdempotencyKey(
                            testData.senderId(),
                            key
                    )
                    .isPresent()
    );

    Wallet senderWallet =
            walletRepository.findByUserId(
                    testData.senderId()
            ).orElseThrow();

    Wallet receiverWallet =
            walletRepository.findById(
                    testData.receiverWalletId()
            ).orElseThrow();

    assertEquals(
            new BigDecimal("250.0000"),
            senderWallet.getBalance()
    );

    assertEquals(
            new BigDecimal("2250.0000"),
            receiverWallet.getBalance()
    );
}
    @Test
    void tenConcurrentRequestsWithSameKeyCreateOnlyOnePayment()
            throws Exception {

        // 1. Create and commit isolated test users and wallets.
        testData = createTestData();

        PaymentRequest request = new PaymentRequest(
                testData.receiverWalletId(),
                PAYMENT_AMOUNT,
                "Concurrency integration test"
        );

        // 2. Synchronize ten independent worker threads.
        ExecutorService executor =
                Executors.newFixedThreadPool(CONCURRENT_REQUESTS);

        CountDownLatch ready =
                new CountDownLatch(CONCURRENT_REQUESTS);

        CountDownLatch start =
                new CountDownLatch(1);

        List<Future<PaymentResponse>> futures =
                new ArrayList<>();

        try {

            for (int i = 0; i < CONCURRENT_REQUESTS; i++) {

                Future<PaymentResponse> future =
                        executor.submit(() -> {

                            ready.countDown();

                            if (!start.await(15, TimeUnit.SECONDS)) {
                                throw new IllegalStateException(
                                        "Concurrency start timed out"
                                );
                            }

                            return paymentService.processPayment(
                                    testData.senderEmail(),
                                    testData.idempotencyKeys().get(0),
                                    request
                            );
                        });

                futures.add(future);
            }

            // Wait until all ten workers are ready.
            assertTrue(
                    ready.await(15, TimeUnit.SECONDS),
                    "Workers did not become ready in time"
            );

            // Release all workers together.
            start.countDown();

            // 3. Collect all responses.
            List<PaymentResponse> responses = new ArrayList<>();

            for (Future<PaymentResponse> future : futures) {

                responses.add(
                        future.get(45, TimeUnit.SECONDS)
                );
            }

            // 4. Every request must succeed.
            assertEquals(
                    CONCURRENT_REQUESTS,
                    responses.size()
            );

            assertTrue(
                    responses.stream().allMatch(
                            response ->
                                    response.status()
                                            == TransactionStatus.COMPLETED
                    ),
                    "Every request must return a completed payment"
            );
            // Verify exactly one original payment and nine replays.
long originalResponses = responses.stream()
        .filter(response ->
                "Payment completed successfully"
                        .equals(response.message()))
        .count();

long replayResponses = responses.stream()
        .filter(response ->
                "Payment already processed"
                        .equals(response.message()))
        .count();

assertEquals(1, originalResponses,
        "Exactly one request must execute the payment");

assertEquals(9, replayResponses,
        "Exactly nine requests must receive replay responses");
            // 5. All responses must refer to the same transaction.
            long distinctTransactionIds =
                    responses.stream()
                            .map(PaymentResponse::transactionId)
                            .distinct()
                            .count();

            assertEquals(
                    1,
                    distinctTransactionIds,
                    "Only one transaction should be created"
            );

            // 6. Verify the transaction exists in PostgreSQL.
            Transaction savedTransaction =
                    transactionRepository
                            .findBySenderIdAndIdempotencyKey(
                                    testData.senderId(),
                                    testData.idempotencyKeys().get(0)
                            )
                            .orElseThrow(() ->
                                    new AssertionError(
                                            "Payment transaction not found"
                                    )
                            );

            assertEquals(
                    TransactionStatus.COMPLETED,
                    savedTransaction.getStatus()
            );
            assertTrue(
        responses.stream().allMatch(
                response -> response.transactionId()
                        .equals(savedTransaction.getId())
        ),
        "Every response must reference the persisted transaction"
);

            // 7. Verify that money moved exactly once.
            Wallet senderWallet =
                    walletRepository.findByUserId(
                            testData.senderId()
                    ).orElseThrow();

            Wallet receiverWallet =
                    walletRepository.findById(
                            testData.receiverWalletId()
                    ).orElseThrow();

            assertEquals(
                    new BigDecimal("874.5000"),
                    senderWallet.getBalance(),
                    "Sender must be debited exactly once"
            );

            assertEquals(
                    new BigDecimal("1125.5000"),
                    receiverWallet.getBalance(),
                    "Receiver must be credited exactly once"
            );

            // 8. Reusing the same key with a different amount must fail.
            PaymentRequest changedRequest = new PaymentRequest(
                    testData.receiverWalletId(),
                    new BigDecimal("126.0000"),
                    "Concurrency integration test"
            );

            PaymentException exception = assertThrows(
                    PaymentException.class,
                    () -> paymentService.processPayment(
                            testData.senderEmail(),
                            testData.idempotencyKeys().get(0),
                            changedRequest
                    )
            );

            assertEquals(
                    409,
                    exception.getStatus().value(),
                    "Different request with same key must return conflict"
            );

        } finally {
            start.countDown();
            executor.shutdown();

            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();

                assertTrue(
                        executor.awaitTermination(15, TimeUnit.SECONDS),
                        "Worker threads did not terminate"
                );
            }
        }
    }

@Test
void concurrentSameKeyWithDifferentReceiversAllowsOnlyOnePayment()
        throws Exception {

    testData = createTestData();

    // Create a second receiver and wallet.
    TransactionTemplate template =
            new TransactionTemplate(transactionManager);

    ReceiverData alternateReceiver = template.execute(status -> {

        User receiver = userRepository.saveAndFlush(
                User.create(
                        "alternate-" + UUID.randomUUID()
                                + "@clearsettle.test",
                        "test-password-hash"
                )
        );

        Wallet wallet = walletRepository.saveAndFlush(
                Wallet.create(receiver, INITIAL_BALANCE)
        );

        return new ReceiverData(receiver.getId(), wallet.getId());
    });

    assertNotNull(alternateReceiver);

    alternateReceiverId = alternateReceiver.userId();
    alternateReceiverWalletId = alternateReceiver.walletId();

    String sharedKey = testData.idempotencyKeys().get(0);

    PaymentRequest firstRequest = new PaymentRequest(
            testData.receiverWalletId(),
            PAYMENT_AMOUNT,
            "Same key different receiver test"
    );

    PaymentRequest secondRequest = new PaymentRequest(
            alternateReceiverWalletId,
            PAYMENT_AMOUNT,
            "Same key different receiver test"
    );

    ExecutorService executor = Executors.newFixedThreadPool(2);

    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);

    try {
        Future<PaymentResponse> firstFuture = executor.submit(() -> {
            ready.countDown();

            if (!start.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Start timed out");
            }

            return paymentService.processPayment(
                    testData.senderEmail(),
                    sharedKey,
                    firstRequest
            );
        });

        Future<PaymentResponse> secondFuture = executor.submit(() -> {
            ready.countDown();

            if (!start.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Start timed out");
            }

            return paymentService.processPayment(
                    testData.senderEmail(),
                    sharedKey,
                    secondRequest
            );
        });

        assertTrue(ready.await(15, TimeUnit.SECONDS));
        start.countDown();

        int successful = 0;
        int rejected = 0;

        for (Future<PaymentResponse> future :
                List.of(firstFuture, secondFuture)) {

            try {
                PaymentResponse response =
                        future.get(45, TimeUnit.SECONDS);

                assertEquals(
                        TransactionStatus.COMPLETED,
                        response.status()
                );

                successful++;

            } catch (java.util.concurrent.ExecutionException ex) {

                PaymentException paymentException = assertInstanceOf(
                        PaymentException.class,
                        ex.getCause()
                );

                assertEquals(
                        409,
                        paymentException.getStatus().value()
                );

                rejected++;
            }
        }

        assertEquals(1, successful);
        assertEquals(1, rejected);

        Transaction savedTransaction =
                transactionRepository
                        .findBySenderIdAndIdempotencyKey(
                                testData.senderId(),
                                sharedKey
                        )
                        .orElseThrow();

        assertEquals(
                TransactionStatus.COMPLETED,
                savedTransaction.getStatus()
        );

        // Exactly one receiver must have received the payment.
        Wallet senderWallet =
                walletRepository.findByUserId(
                        testData.senderId()
                ).orElseThrow();

        Wallet firstReceiverWallet =
                walletRepository.findById(
                        testData.receiverWalletId()
                ).orElseThrow();

        Wallet secondReceiverWallet =
                walletRepository.findById(
                        alternateReceiverWalletId
                ).orElseThrow();

        assertEquals(
                new BigDecimal("874.5000"),
                senderWallet.getBalance()
        );

        boolean firstReceiverWon =
                savedTransaction.getReceiver().getId()
                        .equals(testData.receiverId());

        boolean secondReceiverWon =
                savedTransaction.getReceiver().getId()
                        .equals(alternateReceiverId);

        assertTrue(
                firstReceiverWon ^ secondReceiverWon,
                "Exactly one receiver must be recorded"
        );

        assertEquals(
                firstReceiverWon
                        ? new BigDecimal("1125.5000")
                        : INITIAL_BALANCE,
                firstReceiverWallet.getBalance()
        );

        assertEquals(
                secondReceiverWon
                        ? new BigDecimal("1125.5000")
                        : INITIAL_BALANCE,
                secondReceiverWallet.getBalance()
        );

    } finally {
        start.countDown();
        executor.shutdown();

        if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(15, TimeUnit.SECONDS)
            );
        }
    }
}

private record ReceiverData(
        UUID userId,
        UUID walletId
) {}

private record TestData(
        UUID senderId,
        String senderEmail,
        UUID receiverId,
        UUID receiverWalletId,
        UUID senderWalletId,
        List<String> idempotencyKeys
) {}

    private TestData createTestData() {

        String suffix = UUID.randomUUID().toString();

        String senderEmail =
                "sender-" + suffix + "@clearsettle.test";

        String receiverEmail =
                "receiver-" + suffix + "@clearsettle.test";

        List<String> idempotencyKeys = new ArrayList<>();

for (int i = 0; i < CONCURRENT_REQUESTS; i++) {
    idempotencyKeys.add("concurrency-" + suffix + "-" + i);
}
        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        return transactionTemplate.execute(status -> {

            User sender = userRepository.saveAndFlush(
                    User.create(senderEmail, "test-password-hash")
            );

            User receiver = userRepository.saveAndFlush(
                    User.create(receiverEmail, "test-password-hash")
            );

            Wallet senderWallet = walletRepository.saveAndFlush(
                    Wallet.create(sender, INITIAL_BALANCE)
            );

            Wallet receiverWallet = walletRepository.saveAndFlush(
                    Wallet.create(receiver, INITIAL_BALANCE)
            );

            return new TestData(
        sender.getId(),
        senderEmail,
        receiver.getId(),
        receiverWallet.getId(),
        senderWallet.getId(),
        idempotencyKeys
);
        });
    }


@SuppressWarnings("unused")
@AfterEach
public void cleanUpTestData() {

    if (testData == null) {
        return;
    }

    TransactionTemplate transactionTemplate =
            new TransactionTemplate(transactionManager);

    transactionTemplate.executeWithoutResult(status -> {

        // 1. Delete transactions belonging to the sender.
        for (String key : testData.idempotencyKeys()) {

            transactionRepository
                    .findBySenderIdAndIdempotencyKey(
                            testData.senderId(),
                            key
                    )
                    .ifPresent(transactionRepository::delete);
        }

        transactionRepository.flush();

        // 2. Delete alternate receiver wallet and user.
        if (alternateReceiverWalletId != null) {
            walletRepository.deleteById(
                    alternateReceiverWalletId
            );
        }

        if (alternateReceiverId != null) {
            userRepository.deleteById(
                    alternateReceiverId
            );
        }

        // 3. Delete original wallets.
        walletRepository.deleteById(
                testData.senderWalletId()
        );

        walletRepository.deleteById(
                testData.receiverWalletId()
        );

        walletRepository.flush();

        // 4. Delete original users.
        userRepository.deleteById(
                testData.senderId()
        );

        userRepository.deleteById(
                testData.receiverId()
        );

        userRepository.flush();
    });

    // 5. Reset test state.
    alternateReceiverWalletId = null;
    alternateReceiverId = null;
    testData = null;
}
}
