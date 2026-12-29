package com.kmlmap.dto.account;

import com.kmlmap.entity.User;

import java.time.Instant;

/** An account as administrators see it: no password hash, no files. */
public record AdminUserResponse(long id, String fullName, String email, String role, String status,
                                boolean emailVerified, Instant createdAt, Instant lastLogin, long fileCount) {

    public static AdminUserResponse from(User user, long fileCount) {
        return new AdminUserResponse(user.getId(), user.getFullName(), user.getEmail(), user.getRole().name(),
                user.getStatus().name(), user.isEmailVerified(), user.getCreatedAt(), user.getLastLogin(), fileCount);
    }
}
