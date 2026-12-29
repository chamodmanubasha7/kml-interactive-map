package com.kmlmap.dto.account;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A result message. When an email belongs to the action, {@code emailSent} says whether it was really sent,
 * and {@code emailProblem} says why not.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MessageResponse(String message, Boolean emailSent, String emailProblem) {

    public static MessageResponse of(String message) {
        return new MessageResponse(message, null, null);
    }
}
