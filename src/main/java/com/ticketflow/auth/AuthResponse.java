package com.ticketflow.auth;

public record AuthResponse(String accessToken, String tokenType, long expiresIn) {
}
