package com.kmlmap.dto.account;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** PATCH /api/admin/users/{id}/status. */
public record StatusRequest(
        @NotNull(message = "Give the new status.")
        @Pattern(regexp = "ACTIVE|DISABLED", message = "The status must be ACTIVE or DISABLED.") String status) {
}
