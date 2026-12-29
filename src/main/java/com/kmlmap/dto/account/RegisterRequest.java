package com.kmlmap.dto.account;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank(message = "Enter your full name.") @Size(max = 100, message = "Use at most 100 characters.") String fullName,
        @NotBlank(message = "Enter your email address.") @Size(max = 254, message = "The email address is too long.") String email,
        @NotNull(message = "Enter a password.") @Size(max = 200, message = "The password is too long.") String password,
        @NotNull(message = "Repeat the password.") @Size(max = 200, message = "The password is too long.") String confirmPassword,
        @NotNull(message = "Accept the terms of use to create an account.")
        @AssertTrue(message = "Accept the terms of use to create an account.") Boolean acceptTerms) {
}
