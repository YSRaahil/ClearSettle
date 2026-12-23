
package com.clearsettle;

import com.clearsettle.entity.User;
import com.clearsettle.entity.Wallet;
import com.clearsettle.repository.UserRepository;
import com.clearsettle.repository.WalletRepository;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    private String testEmail;

    private final String validPassword = "SecurePass123";

    @BeforeEach
    void setUp() {
        testEmail = "auth-" + UUID.randomUUID() + "@example.com";
    }

    @AfterEach
    void cleanUp() {

        walletRepository.findByUser_Email(testEmail)
                .ifPresent(walletRepository::delete);

        userRepository.findByEmail(testEmail)
                .ifPresent(userRepository::delete);
    }

    // ------------------------------------------------
    // REGISTRATION TESTS
    // ------------------------------------------------

    @Test
    void register_ShouldReturn201_WhenValidRequest()
            throws Exception {

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of(
                                "email", testEmail,
                                "password", validPassword
                        )
                )))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(86400));
    }

    @Test
    void register_ShouldStoreBCryptPasswordHash()
            throws Exception {

        registerAccount(testEmail, validPassword);

        User user = userRepository.findByEmail(testEmail)
                .orElseThrow();

        assertNotEquals(validPassword, user.getPasswordHash());

        assertTrue(
                passwordEncoder.matches(
                        validPassword,
                        user.getPasswordHash()
                )
        );
    }

    @Test
    void register_ShouldCreateWalletWithInitialBalance()
            throws Exception {

        registerAccount(testEmail, validPassword);

        Wallet wallet = walletRepository
                .findByUser_Email(testEmail)
                .orElseThrow();

        assertEquals(
                0,
                new BigDecimal("50000.0000")
                        .compareTo(wallet.getBalance())
        );
    }

    @Test
    void register_ShouldReturn409_WhenEmailAlreadyExists()
            throws Exception {

        registerAccount(testEmail, validPassword);

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of(
                                "email", testEmail,
                                "password", validPassword
                        )
                )))
                .andExpect(status().isConflict());
    }

    @Test
    void register_ShouldReturn400_WhenRequestDataIsInvalid()
            throws Exception {

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of(
                                "email", "invalid-email",
                                "password", "short"
                        )
                )))
                .andExpect(status().isBadRequest());
    }

    @Test
    void register_ShouldNormalizeEmailToLowercase()
            throws Exception {

        String mixedCaseEmail =
                testEmail.toUpperCase(Locale.ROOT);

        registerAccount(mixedCaseEmail, validPassword);

        User user = userRepository.findByEmail(testEmail)
                .orElseThrow();

        assertEquals(testEmail, user.getEmail());
    }

    // ------------------------------------------------
    // LOGIN TESTS
    // ------------------------------------------------

    @Test
    void login_ShouldReturn200_WhenCredentialsAreCorrect()
            throws Exception {

        registerAccount(testEmail, validPassword);

        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of(
                                "email", testEmail,
                                "password", validPassword
                        )
                )))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(86400));
    }

    @Test
    void login_ShouldReturn401_WhenPasswordIsIncorrect()
            throws Exception {

        registerAccount(testEmail, validPassword);

        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of(
                                "email", testEmail,
                                "password", "WrongPassword123"
                        )
                )))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void login_ShouldReturn401_WhenEmailDoesNotExist()
            throws Exception {

        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of(
                                "email", testEmail,
                                "password", validPassword
                        )
                )))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void login_ShouldReturn400_WhenRequestDataIsInvalid()
            throws Exception {

        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of(
                                "email", "invalid-email",
                                "password", ""
                        )
                )))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------
    // HELPER
    // ------------------------------------------------

    private void registerAccount(
            String email,
            String password
    ) throws Exception {

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of(
                                "email", email,
                                "password", password
                        )
                )))
                .andExpect(status().isCreated());
    }
}
