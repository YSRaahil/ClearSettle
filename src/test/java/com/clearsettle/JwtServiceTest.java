
package com.clearsettle;

import com.clearsettle.security.JwtService;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private JwtService jwtService;

    private static final String SECRET =
        "Y2xlYXJzZXR0bGUtand0LXVuaXQtdGVzdC1zZWNyZXQtMTIzNDU2Nzg5MDEyMzQ1Njc4OTA=";

    private static final long EXPIRATION_MS =
            86400000L;

    private static final String EMAIL =
            "jwt-test@clearsettle.com";

    @BeforeEach
    void setUp() {

        jwtService = new JwtService();

        ReflectionTestUtils.setField(
                jwtService,
                "secret",
                SECRET
        );

        ReflectionTestUtils.setField(
                jwtService,
                "expirationMs",
                EXPIRATION_MS
        );
    }

    // -----------------------------------------
    // TOKEN GENERATION
    // -----------------------------------------

    @Test
    void generateToken_ShouldReturnNonEmptyToken() {

        String token = jwtService.generateToken(EMAIL);

        assertNotNull(token);
        assertFalse(token.isBlank());
    }

    // -----------------------------------------
    // SUBJECT EXTRACTION
    // -----------------------------------------

    @Test
    void extractEmail_ShouldReturnCorrectEmail() {

        String token = jwtService.generateToken(EMAIL);

        String extractedEmail =
                jwtService.extractEmail(token);

        assertEquals(EMAIL, extractedEmail);
    }

    // -----------------------------------------
    // TOKEN VALIDATION
    // -----------------------------------------

    @Test
    void isTokenValid_ShouldReturnTrue_WhenTokenIsValid() {

        String token = jwtService.generateToken(EMAIL);

        assertTrue(
                jwtService.isTokenValid(token, EMAIL)
        );
    }

    @Test
    void isTokenValid_ShouldReturnFalse_WhenEmailDoesNotMatch() {

        String token = jwtService.generateToken(EMAIL);

        assertFalse(
                jwtService.isTokenValid(
                        token,
                        "another-user@clearsettle.com"
                )
        );
    }

    @Test
    void isTokenValid_ShouldReturnFalse_WhenTokenIsExpired() {

        SecretKey signingKey =
                Keys.hmacShaKeyFor(
                        Decoders.BASE64.decode(SECRET)
                );

        Instant now = Instant.now();

        String expiredToken = Jwts.builder()
                .subject(EMAIL)
                .issuedAt(Date.from(now.minusSeconds(120)))
                .expiration(Date.from(now.minusSeconds(60)))
                .signWith(signingKey)
                .compact();

        assertFalse(
                jwtService.isTokenValid(
                        expiredToken,
                        EMAIL
                )
        );
    }

    // -----------------------------------------
    // TAMPERING AND INVALID TOKENS
    // -----------------------------------------

    @Test
    void isTokenValid_ShouldReturnFalse_WhenSignatureIsTampered()
            {

        String token = jwtService.generateToken(EMAIL);

        int lastIndex = token.length() - 1;

        char replacement =
                token.charAt(lastIndex) == 'A' ? 'B' : 'A';

        String tamperedToken =
                token.substring(0, lastIndex) + replacement;

        assertFalse(
                jwtService.isTokenValid(
                        tamperedToken,
                        EMAIL
                )
        );
    }

    @Test
    void isTokenValid_ShouldReturnFalse_WhenTokenIsMalformed() {

        String malformedToken = "not.a.valid.jwt";

        assertFalse(
                jwtService.isTokenValid(
                        malformedToken,
                        EMAIL
                )
        );
    }

    @Test
    void extractEmail_ShouldThrowException_WhenTokenIsMalformed() {

        assertThrows(
                JwtException.class,
                () -> jwtService.extractEmail("not.a.valid.jwt")
        );
    }

    // -----------------------------------------
    // CONFIGURATION
    // -----------------------------------------

    @Test
    void getExpirationMs_ShouldReturnConfiguredExpiration() {

        assertEquals(
                EXPIRATION_MS,
                jwtService.getExpirationMs()
        );
    }
}
