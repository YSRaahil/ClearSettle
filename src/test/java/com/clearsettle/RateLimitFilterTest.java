
package com.clearsettle;

import com.clearsettle.security.RateLimitFilter;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class RateLimitFilterTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private RateLimitFilter filter;

    private static final String KEY =
            "clearsettle:rate-limit:user@example.com";

    @BeforeEach
    @SuppressWarnings("unchecked")
    public void setUp() {

        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);

        when(redisTemplate.opsForValue())
                .thenReturn(valueOperations);

        filter = new RateLimitFilter(redisTemplate);

        ReflectionTestUtils.setField(filter, "maxRequests", 15);
        ReflectionTestUtils.setField(filter, "windowSeconds", 60L);
        ReflectionTestUtils.setField(
                filter, "keyPrefix", "clearsettle:rate-limit:");

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "user@example.com",
                        null,
                        List.of(() ->
                                "ROLE_USER")
                )
        );
    }

    @AfterEach
    public void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldAllowFirst15Requests() throws Exception {

        when(valueOperations.increment(KEY))
                .thenReturn(
                        1L, 2L, 3L, 4L, 5L,
                        6L, 7L, 8L, 9L, 10L,
                        11L, 12L, 13L, 14L, 15L
                );

        for (int i = 0; i < 15; i++) {

            MockHttpServletRequest request =
                    new MockHttpServletRequest();

            MockHttpServletResponse response =
                    new MockHttpServletResponse();

            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request, response, chain);

            assertNotEquals(
                    429,
                    response.getStatus(),
                    "Request " + (i + 1) + " should be allowed"
            );
        }

        verify(valueOperations, times(15)).increment(KEY);

        verify(redisTemplate, times(1))
                .expire(KEY, Duration.ofSeconds(60));
    }

    @Test
    void shouldRejectRequest16() throws Exception {

        when(valueOperations.increment(KEY))
                .thenReturn(16L);

        MockHttpServletRequest request =
                new MockHttpServletRequest();

        MockHttpServletResponse response =
                new MockHttpServletResponse();

        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(429, response.getStatus());

        assertTrue(
                response.getContentAsString()
                        .contains("Rate limit exceeded")
        );

        verify(valueOperations).increment(KEY);
    }

    @Test
    void shouldReturn503WhenRedisUnavailable() throws Exception {

        when(valueOperations.increment(KEY))
                .thenThrow(
                        new RedisConnectionFailureException(
                                "Redis unavailable"
                        )
                );

        MockHttpServletRequest request =
                new MockHttpServletRequest();

        MockHttpServletResponse response =
                new MockHttpServletResponse();

        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(503, response.getStatus());
    }

    @Test
    void shouldNotRateLimitUnauthenticatedRequests()
            throws Exception {

        SecurityContextHolder.clearContext();

        MockHttpServletRequest request =
                new MockHttpServletRequest();

        MockHttpServletResponse response =
                new MockHttpServletResponse();

        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        verifyNoInteractions(redisTemplate);

        assertNotEquals(429, response.getStatus());
    }
}
