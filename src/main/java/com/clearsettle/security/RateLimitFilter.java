
package com.clearsettle.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final StringRedisTemplate redisTemplate;

    @Value("${clearsettle.rate-limit.requests:15}")
    private int maxRequests;

    @Value("${clearsettle.rate-limit.window-seconds:60}")
    private long windowSeconds;

    @Value("${clearsettle.rate-limit.key-prefix:clearsettle:rate-limit:}")
    private String keyPrefix;

    public RateLimitFilter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {

        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        // Only rate-limit authenticated users; anonymous tokens are not users.
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            filterChain.doFilter(request, response);
            return;
        }

        // Username is the authenticated account's unique identifier.
        String userId = authentication.getName();

        String redisKey = keyPrefix + userId;

        try {
            Long requestCount =
                    redisTemplate.opsForValue().increment(redisKey);

            if (requestCount == null) {
                response.sendError(
                        HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                        "Rate limiter unavailable");
                return;
            }

            // Start the expiry window on the first request.
            if (requestCount == 1) {
                redisTemplate.expire(
                        redisKey,
                        Duration.ofSeconds(windowSeconds));
            }

            if (requestCount > maxRequests) {
                response.setStatus(429);

                response.setHeader(
                        "Retry-After",
                        String.valueOf(windowSeconds));

                response.setContentType("application/json");
                response.setCharacterEncoding("UTF-8");

                response.getWriter().write(
                        "{\"error\":\"Rate limit exceeded\","
                        + "\"message\":\"Maximum "
                        + maxRequests
                        + " requests per "
                        + windowSeconds
                        + " seconds allowed\"}");

                return;
            }

            filterChain.doFilter(request, response);

        } catch (org.springframework.data.redis.RedisConnectionFailureException ex) {
            response.sendError(
                    HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "Rate limiting service unavailable");
        }
    }
}
