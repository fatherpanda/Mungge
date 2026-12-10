package com.fnthero.manhwacloud.security;

public record AuthenticatedUser(
        long userId,
        String username,
        String role,
        String maxAgeRating
) {
    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(role);
    }
}
