package com.kmlmap.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The token from an email link. */
public record TokenRequest(@NotBlank(message = "The link has no token.") @Size(max = 200, message = "The link is not valid.") String token) {
}
