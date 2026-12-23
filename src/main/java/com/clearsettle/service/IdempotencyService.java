package com.clearsettle.service;

import com.clearsettle.dto.PaymentResponse;
import com.clearsettle.exception.PaymentException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class IdempotencyService {

    private static final Logger log =
            LoggerFactory.getLogger(IdempotencyService.class);

    private static final Duration CACHE_TTL =
            Duration.ofHours(24);
    @Value("${clearsettle.redis.key-prefix:clearsettle:payment:}")
    private String redisKeyPrefix;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public IdempotencyService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper) {

        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public String generateRequestHash(
            UUID receiverWalletId,
            BigDecimal amount,
            String description) {

        String normalizedAmount =
                amount.stripTrailingZeros().toPlainString();

        String normalizedDescription =
                description == null ? "" : description.trim();

        String payload =
                receiverWalletId + "|"
                + normalizedAmount + "|"
                + normalizedDescription;

        try {
            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    payload.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(
                    "SHA-256 algorithm unavailable", ex
            );
        }
    }

    public Optional<PaymentResponse> findCachedResponse(
            UUID senderId,
            String idempotencyKey,
            String requestHash) {

        String key = buildKey(senderId, idempotencyKey);

        try {
            String cached =
                    redisTemplate.opsForValue().get(key);

            if (cached == null) {
                return Optional.empty();
            }

            CachedPayment payment =
                    objectMapper.readValue(cached, CachedPayment.class);

            if (payment == null
                    || payment.requestHash() == null
                    || payment.response() == null) {

                log.warn("Incomplete Redis cache entry. Falling back to PostgreSQL.");
                return Optional.empty();
            }

            if (!MessageDigest.isEqual(
                    payment.requestHash().getBytes(StandardCharsets.UTF_8),
                    requestHash.getBytes(StandardCharsets.UTF_8))) {

                throw PaymentException.idempotencyConflict();
            }

            return Optional.of(payment.response());

        } catch (DataAccessException ex) {
            log.warn("Redis lookup failed. Falling back to PostgreSQL.", ex);
            return Optional.empty();
        } catch (JsonProcessingException ex) {
            log.warn("Invalid Redis cache entry. Falling back to PostgreSQL.", ex);
            return Optional.empty();
        }
    }

    public void cacheResponse(
            UUID senderId,
            String idempotencyKey,
            String requestHash,
            PaymentResponse response) {

        String key = buildKey(senderId, idempotencyKey);

        try {
            CachedPayment payment =
                    new CachedPayment(requestHash, response);

            String json =
                    objectMapper.writeValueAsString(payment);

            redisTemplate.opsForValue().setIfAbsent(
                    key,
                    json,
                    CACHE_TTL
            );

        } catch (DataAccessException | JsonProcessingException ex) {
                log.warn(
                        "Redis cache update failed. PostgreSQL remains authoritative.",
                        ex
                );
        }
    }

    private String buildKey(
            UUID senderId,
            String idempotencyKey) {
        try {
            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            String hashedKey = HexFormat.of().formatHex(
                    digest.digest(
                            idempotencyKey.getBytes(StandardCharsets.UTF_8)
                    )
            );

            return redisKeyPrefix
                    + senderId + ":"
                    + hashedKey;

        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(
                    "SHA-256 algorithm unavailable", ex
            );
        }
    }

    private record CachedPayment(
            String requestHash,
            PaymentResponse response) {
    }
}
