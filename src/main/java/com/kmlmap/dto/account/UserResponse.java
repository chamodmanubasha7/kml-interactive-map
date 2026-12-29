package com.kmlmap.dto.account;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kmlmap.entity.User;

import java.time.Instant;

/**
 * The signed-in account as the API shows it to its owner. Never contains the password hash.
 *
 * @param pendingEmail      a new address waiting for confirmation, or null
 * @param profilePictureUrl address of the picture (changes when the picture changes), or null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UserResponse(long id, String fullName, String email, String pendingEmail, String profilePictureUrl,
                           String role, String status, boolean emailVerified, Instant createdAt, Instant updatedAt,
                           Instant lastLogin) {

    public static UserResponse from(User user, String pendingEmail) {
        String picture = user.getProfileImage() == null ? null
                : "api/users/me/profile-picture?v=" + user.getUpdatedAt().toEpochMilli();
        return new UserResponse(user.getId(), user.getFullName(), user.getEmail(), pendingEmail, picture,
                user.getRole().name(), user.getStatus().name(), user.isEmailVerified(), user.getCreatedAt(),
                user.getUpdatedAt(), user.getLastLogin());
    }
}
