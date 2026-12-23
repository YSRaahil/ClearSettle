
package com.clearsettle.config;

import com.clearsettle.security.JwtAuthFilter;
import com.clearsettle.security.JwtService;
import com.clearsettle.security.RateLimitFilter;
import com.clearsettle.service.CustomUserDetailsService;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(
        controllers = SecurityTestController.class
)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthFilter.class,
        RateLimitFilter.class
})
@TestPropertySource(properties = {
        "clearsettle.jwt.secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "clearsettle.jwt.expiration-ms=3600000",
        "clearsettle.rate-limit.requests=15",
        "clearsettle.rate-limit.window-seconds=60",
        "clearsettle.rate-limit.key-prefix=test:rate-limit:"
})
class SecurityFilterChainIntegrationTest {

    private static final String USER_EMAIL = "user@test.com";
    private static final String OFFICER_EMAIL = "officer@test.com";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private CustomUserDetailsService userDetailsService;

    @MockitoBean
    private StringRedisTemplate redisTemplate;

    private ValueOperations<String, String> valueOperations;

    @BeforeEach
    @SuppressWarnings("unused")
    void setUp() {
        valueOperations = mock(ValueOperations.class);

        when(redisTemplate.opsForValue())
                .thenReturn(valueOperations);

        when(valueOperations.increment(anyString()))
                .thenReturn(1L);

        when(redisTemplate.expire(anyString(), any(Duration.class)))
                .thenReturn(true);

        UserDetails user = User.withUsername(USER_EMAIL)
                .password("password")
                .roles("USER")
                .build();

        UserDetails officer = User.withUsername(OFFICER_EMAIL)
                .password("password")
                .roles("COMPLIANCE_OFFICER")
                .build();

        when(userDetailsService.loadUserByUsername(USER_EMAIL))
                .thenReturn(user);

        when(userDetailsService.loadUserByUsername(OFFICER_EMAIL))
                .thenReturn(officer);
    }

    private String generateToken(String email) {
        return jwtService.generateToken(email);
    }

    @Test
    void shouldAllowPublicAuthenticationEndpoint() throws Exception {
        mockMvc.perform(get("/api/auth/test"))
                .andExpect(status().isOk())
                .andExpect(content().string("public"));
    }

    @Test
    void shouldAllowPublicHealthEndpoint() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(content().string("health"));
    }

    @Test
    void shouldRejectUnauthenticatedProtectedEndpoint() throws Exception {
        mockMvc.perform(get("/test/protected"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectOrdinaryUserFromComplianceEndpoint() throws Exception {
        String token = generateToken(USER_EMAIL);

        mockMvc.perform(get("/api/v1/compliance/test")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldAllowComplianceOfficerAccess() throws Exception {
        String token = generateToken(OFFICER_EMAIL);

        mockMvc.perform(get("/api/v1/compliance/test")
                        .header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk())
                        .andExpect(content().string("compliance"));
    }

    @Test
    void shouldAllowAuthenticatedUserAccessToProtectedEndpoint()
            throws Exception {

        String token = generateToken(USER_EMAIL);

        mockMvc.perform(get("/test/protected")
                        .header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk())
                        .andExpect(content().string("protected"));
    }

}
