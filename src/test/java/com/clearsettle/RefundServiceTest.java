
package com.clearsettle;

import com.clearsettle.dto.PaymentRequest;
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
import com.clearsettle.service.PaymentService;
import com.clearsettle.service.RefundService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class RefundServiceTest {

    private static final int CONCURRENT_REQUESTS = 10;

    private static final BigDecimal INITIAL_BALANCE =
            new BigDecimal("1000.0000");

    private static final BigDecimal PAYMENT_AMOUNT =
            new BigDecimal("125.5000");

    private static final String REFUND_REASON =
            "Customer requested refund";

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private RefundService refundService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TestData testData;

    @SuppressWarnings("unused")
    @BeforeEach
    void setUp() {

        testData = createTestData();

        // Create a genuine completed payment.
        PaymentRequest paymentRequest = new PaymentRequest(
                testData.receiverWalletId(),
                PAYMENT_AMOUNT,
                "Refund integration test"
        );

        PaymentResponse paymentResponse =
                paymentService.processPayment(
                        testData.senderEmail(),
                        testData.paymentIdempotencyKey(),
                        paymentRequest
                );

        assertEquals(
                TransactionStatus.COMPLETED,
                paymentResponse.status()
        );

        testData = new TestData(
                testData.senderId(),
                testData.senderEmail(),
                testData.receiverId(),
                testData.receiverEmail(),
                testData.senderWalletId(),
                testData.receiverWalletId(),
                testData.paymentIdempotencyKey(),
                paymentResponse.transactionId(),
                testData.refundIdempotencyKey()
        );
    }

    @Test
    void successfulRefundReversesWalletBalances() {

        // Original sender: 874.5000
        // Original receiver: 1125.5000

        PaymentResponse response = processRefund(
                testData.receiverEmail(),
                testData.refundIdempotencyKey(),
                REFUND_REASON
        );

        assertEquals(
                TransactionStatus.COMPLETED,
                response.status()
        );

        assertEquals(
                PAYMENT_AMOUNT,
                response.amount()
        );

        // Verify persisted refund transaction.
        Transaction refund =
                transactionRepository
                        .findByOriginalTransaction_Id(
                                testData.originalTransactionId()
                        )
                        .orElseThrow();

        assertEquals(
                TransactionType.REFUND,
                refund.getTransactionType()
        );

        assertEquals(
                TransactionStatus.COMPLETED,
                refund.getStatus()
        );

        assertEquals(
                REFUND_REASON,
                refund.getRefundReason()
        );

        // Verify wallet balances.
        assertWalletBalance(
                testData.senderId(),
                "1000.0000"
        );

        assertWalletBalance(
                testData.receiverId(),
                "1000.0000"
        );
    }

    @Test
    void duplicateRequestReturnsExistingRefundWithoutDoubleCredit() {

        PaymentResponse firstResponse = processRefund(
                testData.receiverEmail(),
                testData.refundIdempotencyKey(),
                REFUND_REASON
        );

        PaymentResponse secondResponse = processRefund(
                testData.receiverEmail(),
                testData.refundIdempotencyKey(),
                REFUND_REASON
        );

        assertEquals(
                firstResponse.transactionId(),
                secondResponse.transactionId()
        );

        assertEquals(
                firstResponse.transactionId(),
                secondResponse.transactionId()
        );

        assertWalletBalance(
                testData.senderId(),
                "1000.0000"
        );

        assertWalletBalance(
                testData.receiverId(),
                "1000.0000"
        );
    }

    @Test
    void differentIdempotencyKeyCannotRefundSamePaymentTwice() {

        processRefund(
                testData.receiverEmail(),
                testData.refundIdempotencyKey(),
                REFUND_REASON
        );

        PaymentException exception = assertThrows(
                PaymentException.class,
                () -> processRefund(
                        testData.receiverEmail(),
                        "another-" + UUID.randomUUID(),
                        REFUND_REASON
                )
        );

        assertEquals(
                409,
                exception.getStatus().value()
        );

        assertWalletBalance(
                testData.senderId(),
                "1000.0000"
        );

        assertWalletBalance(
                testData.receiverId(),
                "1000.0000"
        );
    }

    @Test
    void unauthorizedUserCannotRefundPayment() {

        PaymentException exception = assertThrows(
                PaymentException.class,
                () -> processRefund(
                        testData.senderEmail(),
                        testData.refundIdempotencyKey(),
                        REFUND_REASON
                )
        );

        assertEquals(
                403,
                exception.getStatus().value()
        );

        assertFalse(
                transactionRepository
                        .findByOriginalTransaction_Id(
                                testData.originalTransactionId()
                        )
                        .isPresent()
        );
    }

    @Test
    void insufficientBalanceDoesNotCreateRefund() {

        // The original receiver is the refund sender.
        // Simulate the receiver spending their available funds.

        TransactionTemplate template =
                new TransactionTemplate(transactionManager);

        template.executeWithoutResult(status -> {

            Wallet receiverWallet =
                    walletRepository.findById(
                            testData.receiverWalletId()
                    ).orElseThrow();

            receiverWallet.setBalance(BigDecimal.ZERO);

            walletRepository.saveAndFlush(receiverWallet);
        });

        PaymentException exception = assertThrows(
                PaymentException.class,
                () -> processRefund(
                        testData.receiverEmail(),
                        testData.refundIdempotencyKey(),
                        REFUND_REASON
                )
        );

        assertEquals(
                422,
                exception.getStatus().value()
        );

        assertFalse(
                transactionRepository
                        .findByOriginalTransaction_Id(
                                testData.originalTransactionId()
                        )
                        .isPresent()
        );

        // Original sender must not receive any refund credit.
        assertWalletBalance(
                testData.senderId(),
                "874.5000"
        );

        assertWalletBalance(
                testData.receiverId(),
                "0.0000"
        );
    }
    @Test
void sameIdempotencyKeyWithDifferentReasonReturnsConflict() {

    processRefund(
            testData.receiverEmail(),
            testData.refundIdempotencyKey(),
            REFUND_REASON
    );

    PaymentException exception = assertThrows(
            PaymentException.class,
            () -> processRefund(
                    testData.receiverEmail(),
                    testData.refundIdempotencyKey(),
                    "Incorrect transaction"
            )
    );

    assertEquals(
            409,
            exception.getStatus().value()
    );

    assertWalletBalance(
            testData.senderId(),
            "1000.0000"
    );

    assertWalletBalance(
            testData.receiverId(),
            "1000.0000"
    );
}
@Test
void paymentIdempotencyKeyCannotBeReusedForRefund() {

    // The original receiver makes another normal payment,
    // using the same key intended for the refund.
    PaymentRequest paymentRequest = new PaymentRequest(
            testData.senderWalletId(),
            new BigDecimal("10.0000"),
            "Cross-type idempotency test"
    );

    PaymentResponse paymentResponse =
            paymentService.processPayment(
                    testData.receiverEmail(),
                    testData.refundIdempotencyKey(),
                    paymentRequest
            );

    assertEquals(
            TransactionStatus.COMPLETED,
            paymentResponse.status()
    );

    // Attempt to reuse that payment key for a refund.
    PaymentException exception = assertThrows(
            PaymentException.class,
            () -> processRefund(
                    testData.receiverEmail(),
                    testData.refundIdempotencyKey(),
                    REFUND_REASON
            )
    );

    assertEquals(
            409,
            exception.getStatus().value()
    );

    // No refund should have been created.
    assertTrue(
            transactionRepository
                    .findByOriginalTransaction_Id(
                            testData.originalTransactionId()
                    )
                    .isEmpty()
    );

    // Original payment: 874.5 / 1125.5
    // Additional payment: 10
    assertWalletBalance(testData.senderId(), "884.5000");
    assertWalletBalance(testData.receiverId(), "1115.5000");
}
@Test
void refundOfNonExistentTransactionReturnsNotFound() {

    UUID nonExistentTransactionId = UUID.randomUUID();

    PaymentException exception = assertThrows(
            PaymentException.class,
            () -> refundService.processRefund(
                    testData.receiverEmail(),
                    nonExistentTransactionId,
                    testData.refundIdempotencyKey(),
                    new RefundRequest("Non-existent transaction")
            )
    );

    assertEquals(404, exception.getStatus().value());

    assertTrue(
            transactionRepository
                    .findByOriginalTransaction_Id(nonExistentTransactionId)
                    .isEmpty()
    );

    // Original payment was completed in @BeforeEach.
    // A failed refund must not modify either wallet.
    assertWalletBalance(testData.senderId(), "874.5000");
    assertWalletBalance(testData.receiverId(), "1125.5000");
}

    @Test
    void tenConcurrentRefundRequestsCreateOnlyOneRefund()
            throws Exception {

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

                            return processRefund(
                                    testData.receiverEmail(),
                                    testData.refundIdempotencyKey(),
                                    REFUND_REASON
                            );
                        });

                futures.add(future);
            }

            assertTrue(
                    ready.await(15, TimeUnit.SECONDS),
                    "Workers did not become ready"
            );

            start.countDown();

            List<PaymentResponse> responses =
                    new ArrayList<>();

            for (Future<PaymentResponse> future : futures) {

                responses.add(
                        future.get(45, TimeUnit.SECONDS)
                );
            }

            assertEquals(
                    CONCURRENT_REQUESTS,
                    responses.size()
            );

            assertTrue(
                    responses.stream().allMatch(
                            response ->
                                    response.status()
                                            == TransactionStatus.COMPLETED
                    )
            );

            long distinctRefundIds =
                    responses.stream()
                            .map(PaymentResponse::transactionId)
                            .distinct()
                            .count();

            assertEquals(
                    1,
                    distinctRefundIds,
                    "Only one refund transaction must exist"
            );

            long refundCount =
                    transactionRepository
                            .findByOriginalTransaction_Id(
                                    testData.originalTransactionId()
                            )
                            .stream()
                            .filter(transaction ->
                                    transaction.getTransactionType()
                                            == TransactionType.REFUND
                            )
                            .count();

            assertEquals(1, refundCount);

            assertWalletBalance(
                    testData.senderId(),
                    "1000.0000"
            );

            assertWalletBalance(
                    testData.receiverId(),
                    "1000.0000"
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
void concurrentRefundsWithDifferentKeysAllowOnlyOneRefund()
        throws Exception {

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

            final String uniqueRefundKey =
                    "concurrent-refund-" + UUID.randomUUID();

            Future<PaymentResponse> future =
                    executor.submit(() -> {

                        ready.countDown();

                        if (!start.await(15, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Concurrency start timed out"
                            );
                        }

                        return processRefund(
                                testData.receiverEmail(),
                                uniqueRefundKey,
                                REFUND_REASON
                        );
                    });

            futures.add(future);
        }

        assertTrue(
                ready.await(15, TimeUnit.SECONDS),
                "Workers did not become ready"
        );

        start.countDown();

        int successfulRefunds = 0;
        int rejectedRefunds = 0;

        for (Future<PaymentResponse> future : futures) {

            try {

                PaymentResponse response =
                        future.get(45, TimeUnit.SECONDS);

                assertEquals(
                        TransactionStatus.COMPLETED,
                        response.status()
                );

                successfulRefunds++;

            } catch (java.util.concurrent.ExecutionException ex) {

                Throwable cause = ex.getCause();

                PaymentException paymentException = assertInstanceOf(
                        PaymentException.class,
                        cause,
                        "Unexpected exception during concurrent refund"
                );

                assertEquals(
                        409,
                        paymentException.getStatus().value(),
                        "Losing refund request must receive HTTP 409"
                );

                rejectedRefunds++;
            }
        }

        assertEquals(
                1,
                successfulRefunds,
                "Exactly one concurrent refund must succeed"
        );

        assertEquals(
                CONCURRENT_REQUESTS - 1,
                rejectedRefunds,
                "All other refund requests must be rejected"
        );

        Transaction refund =
                transactionRepository
                        .findByOriginalTransaction_Id(
                                testData.originalTransactionId()
                        )
                        .orElseThrow();

        assertEquals(
                TransactionType.REFUND,
                refund.getTransactionType()
        );

        assertEquals(
                TransactionStatus.COMPLETED,
                refund.getStatus()
        );

        assertWalletBalance(
                testData.senderId(),
                "1000.0000"
        );

        assertWalletBalance(
                testData.receiverId(),
                "1000.0000"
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


    private PaymentResponse processRefund(
            String email,
            String idempotencyKey,
            String reason) {

        return refundService.processRefund(
                email,
                testData.originalTransactionId(),
                idempotencyKey,
                new RefundRequest(reason)
        );
    }

    private void assertWalletBalance(
            UUID userId,
            String expectedBalance) {

        Wallet wallet =
                walletRepository.findByUserId(userId)
                        .orElseThrow();

        assertEquals(
                0,
                new BigDecimal(expectedBalance)
                        .compareTo(wallet.getBalance()),
                "Unexpected wallet balance for user " + userId
        );
    }

    private TestData createTestData() {

        String suffix = UUID.randomUUID().toString();

        String senderEmail =
                "refund-sender-" + suffix + "@clearsettle.test";

        String receiverEmail =
                "refund-receiver-" + suffix + "@clearsettle.test";

        String paymentKey = "refund-payment-" + suffix;

        String refundKey = "refund-request-" + suffix;

        TransactionTemplate template =
                new TransactionTemplate(transactionManager);

        return template.execute(status -> {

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
                    receiverEmail,
                    senderWallet.getId(),
                    receiverWallet.getId(),
                    paymentKey,
                    null,
                    refundKey
            );
        });
    }


@AfterEach
public void cleanUpTestData() {

    if (testData == null) {
        return;
    }

    TransactionTemplate template =
            new TransactionTemplate(transactionManager);

    template.executeWithoutResult(status -> {

        // Delete additional payment created by the receiver
        // during cross-type idempotency testing.
        transactionRepository
                .findBySenderIdAndIdempotencyKey(
                        testData.receiverId(),
                        testData.refundIdempotencyKey()
                )
                .ifPresent(transactionRepository::delete);

        transactionRepository.flush();

        // Delete refund before original payment.
        transactionRepository
                .findByOriginalTransaction_Id(
                        testData.originalTransactionId()
                )
                .ifPresent(transactionRepository::delete);

        transactionRepository.flush();

        // Delete original payment.
        transactionRepository
                .findBySenderIdAndIdempotencyKey(
                        testData.senderId(),
                        testData.paymentIdempotencyKey()
                )
                .ifPresent(transactionRepository::delete);

        transactionRepository.flush();

        // Delete wallets.
        walletRepository.deleteById(
                testData.senderWalletId()
        );

        walletRepository.deleteById(
                testData.receiverWalletId()
        );

        walletRepository.flush();

        // Delete users.
        userRepository.deleteById(testData.senderId());
        userRepository.deleteById(testData.receiverId());

        userRepository.flush();
    });
}

private record TestData(
        UUID senderId,
        String senderEmail,
        UUID receiverId,
        String receiverEmail,
        UUID senderWalletId,
        UUID receiverWalletId,
        String paymentIdempotencyKey,
        UUID originalTransactionId,
        String refundIdempotencyKey
) {
}
}
