package com.kmlmap.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(
        @NotBlank(message = "Enter your current password.") @Size(max = 200, message = "The password is too long.") String currentPassword,
        @NotNull(message = "Enter a new password.") @Size(max = 200, message = "The password is too long.") String newPassword,
        @NotNull(message = "Repeat the new password.") @Size(max = 200, message = "The password is too long.") String confirmPassword) {
}
