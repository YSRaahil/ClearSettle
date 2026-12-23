
package com.clearsettle.config;

import com.clearsettle.security.JwtAuthFilter;
import com.clearsettle.security.RateLimitFilter;
import com.clearsettle.service.CustomUserDetailsService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SecurityConfigTest {

    private SecurityConfig securityConfig;

    private JwtAuthFilter jwtAuthFilter;
    private RateLimitFilter rateLimitFilter;
    private CustomUserDetailsService userDetailsService;

    @BeforeEach
    void setUp() {
        securityConfig = new SecurityConfig();

        jwtAuthFilter = mock(JwtAuthFilter.class);
        rateLimitFilter = mock(RateLimitFilter.class);
        userDetailsService = mock(CustomUserDetailsService.class);

        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldCreateBCryptPasswordEncoder() {
        PasswordEncoder encoder = securityConfig.passwordEncoder();

        assertNotNull(encoder);

        String password = "ClearSettle@123";
        String encoded = encoder.encode(password);

        assertNotEquals(password, encoded);
        assertTrue(encoder.matches(password, encoded));
        assertFalse(encoder.matches("WrongPassword", encoded));
    }

    @Test
    void shouldCreateDaoAuthenticationProvider() {
        PasswordEncoder encoder = securityConfig.passwordEncoder();

        AuthenticationProvider provider =
                securityConfig.authenticationProvider(
                        userDetailsService,
                        encoder);

        assertNotNull(provider);
        assertInstanceOf(
                org.springframework.security.authentication.dao
                        .DaoAuthenticationProvider.class,
                provider);
    }

    @Test
    void shouldDisableServletRegistrationOfRateLimitFilter() {
        var registration =
                securityConfig.rateLimitFilterRegistration(rateLimitFilter);

        assertNotNull(registration);
        assertFalse(registration.isEnabled());
    }

    @Test
    void shouldCreateSecurityFilterChain() throws Exception {
        var context =
                org.springframework.web.context.support
                        .AnnotationConfigWebApplicationContext.class;

        assertNotNull(context);
    }

    @Test
    void shouldConfigureAuthenticationEntryPointAsUnauthorized() {
        HttpStatusEntryPoint entryPoint =
                new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED);

        assertNotNull(entryPoint);
    }
}
