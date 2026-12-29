package com.kmlmap.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * PUT /api/users/me. Only the name and the email address can be changed here; there is no field for the
 * role or the account status, and unknown fields are ignored. A new email address needs the current
 * password and only takes effect once confirmed through the link sent to it.
 */
public record UpdateProfileRequest(
        @NotBlank(message = "Enter your full name.") @Size(max = 100, message = "Use at most 100 characters.") String fullName,
        @Size(max = 254, message = "The email address is too long.") String email,
        @Size(max = 200, message = "The password is too long.") String currentPassword) {
}
