package com.clearsettle.dto;

public record AuthResponse(
        String accessToken,
        String tokenType,
        long expiresIn
) {}