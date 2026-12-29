package com.kmlmap.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** DELETE /api/users/me: the current password, and the word DELETE typed as an extra confirmation. */
public record DeleteAccountRequest(
        @NotBlank(message = "Enter your current password.") @Size(max = 200, message = "The password is too long.") String currentPassword,
        @NotBlank(message = "Type DELETE to confirm.") @Size(max = 20, message = "Type DELETE to confirm.") String confirmation) {
}
