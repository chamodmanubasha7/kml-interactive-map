package com.kmlmap.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank(message = "Enter your email address.") @Size(max = 254, message = "The email address is too long.") String email,
        @NotBlank(message = "Enter your password.") @Size(max = 200, message = "The password is too long.") String password,
        Boolean rememberMe) {

    /** "Remember me" is off unless it is sent as true. */
    public boolean remember() {
        return Boolean.TRUE.equals(rememberMe);
    }
}
