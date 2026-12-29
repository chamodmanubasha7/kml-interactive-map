package com.kmlmap.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
        @NotBlank(message = "The link has no token.") @Size(max = 200, message = "The link is not valid.") String token,
        @NotNull(message = "Enter a new password.") @Size(max = 200, message = "The password is too long.") String password,
        @NotNull(message = "Repeat the new password.") @Size(max = 200, message = "The password is too long.") String confirmPassword) {
}
