package com.kmlmap.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The current password, required for "sign out other devices". */
public record PasswordConfirmation(
        @NotBlank(message = "Enter your current password.") @Size(max = 200, message = "The password is too long.") String currentPassword) {
}
