package com.kmlmap.dto.account;

import com.fasterxml.jackson.annotation.JsonInclude;

/** GET /api/auth/session: always 200, so public pages can ask without causing an error. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SessionResponse(boolean authenticated, UserResponse user) {
}
