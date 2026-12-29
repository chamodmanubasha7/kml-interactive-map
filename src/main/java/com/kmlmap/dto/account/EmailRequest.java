package com.kmlmap.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EmailRequest(
        @NotBlank(message = "Enter your email address.") @Size(max = 254, message = "The email address is too long.") String email) {
}
