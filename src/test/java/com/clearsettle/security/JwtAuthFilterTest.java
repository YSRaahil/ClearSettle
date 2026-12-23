
package com.clearsettle.security;

import com.clearsettle.service.CustomUserDetailsService;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtAuthFilterTest {

    private JwtService jwtService;
    private CustomUserDetailsService userDetailsService;
    private JwtAuthFilter jwtAuthFilter;
    private FilterChain filterChain;

    private UserDetails userDetails;

    @BeforeEach
    @SuppressWarnings("unused")
    void setUp() {
        jwtService = mock(JwtService.class);
        userDetailsService = mock(CustomUserDetailsService.class);
        jwtAuthFilter = new JwtAuthFilter(jwtService, userDetailsService);
        filterChain = mock(FilterChain.class);

        userDetails = User.withUsername("test@clearsettle.com")
                .password("password")
                .authorities("ROLE_USER")
                .build();

        SecurityContextHolder.clearContext();
    }

    @AfterEach
    @SuppressWarnings("unused")
    void tearDown() {
        SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
        reset(jwtService, userDetailsService, filterChain);
    }

    private void executeFilter(String authorizationHeader) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        if (authorizationHeader != null) {
            request.addHeader("Authorization", authorizationHeader);
        }

        jwtAuthFilter.doFilter(request, response, filterChain);
    }

    @Test
    void shouldContinueWhenAuthorizationHeaderIsMissing() throws Exception {
        executeFilter(null);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(jwtService, userDetailsService);
        verify(filterChain).doFilter(any(), any());
    }

    @Test
    void shouldContinueWhenAuthorizationHeaderIsNotBearer() throws Exception {
        executeFilter("Basic abc123");

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(jwtService, userDetailsService);
        verify(filterChain).doFilter(any(), any());
    }

    @Test
    void shouldAuthenticateWhenTokenIsValid() throws Exception {
        String token = "valid-token";

        when(jwtService.extractEmail(token))
                .thenReturn("test@clearsettle.com");

        when(userDetailsService.loadUserByUsername("test@clearsettle.com"))
                .thenReturn(userDetails);

        when(jwtService.isTokenValid(token, "test@clearsettle.com"))
                .thenReturn(true);

        executeFilter("Bearer " + token);

        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(
                "test@clearsettle.com",
                SecurityContextHolder.getContext()
                        .getAuthentication().getName());

        assertTrue(SecurityContextHolder.getContext()
                .getAuthentication().getAuthorities()
                .stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_USER")));

        verify(userDetailsService).loadUserByUsername("test@clearsettle.com");
        verify(filterChain).doFilter(any(), any());
    }

    @Test
    void shouldNotAuthenticateWhenTokenIsInvalid() throws Exception {
        String token = "invalid-token";

        when(jwtService.extractEmail(token))
                .thenReturn("test@clearsettle.com");

        when(userDetailsService.loadUserByUsername("test@clearsettle.com"))
                .thenReturn(userDetails);

        when(jwtService.isTokenValid(token, "test@clearsettle.com"))
                .thenReturn(false);

        executeFilter("Bearer " + token);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(any(), any());
    }

    @Test
    void shouldClearContextWhenTokenExtractionThrowsJwtException()
            throws Exception {

        when(jwtService.extractEmail("bad-token"))
                .thenThrow(new JwtException("Invalid token"));

        executeFilter("Bearer bad-token");

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(userDetailsService);
        verify(filterChain).doFilter(any(), any());
    }

    @Test
    void shouldContinueWhenUserDoesNotExist() throws Exception {
        when(jwtService.extractEmail("unknown-token"))
                .thenReturn("unknown@clearsettle.com");

        when(userDetailsService.loadUserByUsername("unknown@clearsettle.com"))
                .thenThrow(new org.springframework.security.core.userdetails
                        .UsernameNotFoundException("User not found"));

        executeFilter("Bearer unknown-token");

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(any(), any());
    }

    @Test
    void shouldNotAuthenticateDisabledUser() throws Exception {
        UserDetails disabledUser = User.withUsername("test@clearsettle.com")
                .password("password")
                .authorities("ROLE_USER")
                .disabled(true)
                .build();

        when(jwtService.extractEmail("disabled-token"))
                .thenReturn("test@clearsettle.com");

        when(userDetailsService.loadUserByUsername("test@clearsettle.com"))
                .thenReturn(disabledUser);

        executeFilter("Bearer disabled-token");

        assertNull(SecurityContextHolder.getContext().getAuthentication());

        verify(jwtService, never())
                .isTokenValid(anyString(), anyString());

        verify(filterChain).doFilter(any(), any());
    }

    @Test
    void shouldNotReplaceExistingAuthentication() throws Exception {
        var existingAuthentication =
                new org.springframework.security.authentication
                        .UsernamePasswordAuthenticationToken(
                        "existing-user", null, List.of());

        SecurityContextHolder.getContext()
                .setAuthentication(existingAuthentication);

        executeFilter("Bearer valid-token");

        assertSame(
                existingAuthentication,
                SecurityContextHolder.getContext().getAuthentication());

        verify(jwtService).extractEmail("valid-token");
        verifyNoMoreInteractions(jwtService);
        verifyNoInteractions(userDetailsService);
        verify(filterChain).doFilter(any(), any());
    }

    @Test
    void shouldClearContextWhenTokenIsMalformed() throws Exception {
        when(jwtService.extractEmail("malformed"))
                .thenThrow(new IllegalArgumentException("Malformed token"));

        executeFilter("Bearer malformed");

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(any(), any());
    }
}
