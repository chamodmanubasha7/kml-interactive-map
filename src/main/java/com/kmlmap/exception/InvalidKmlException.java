package com.kmlmap.exception;

import org.springframework.http.HttpStatus;

/**
 * An uploaded file was refused because it is not a usable KML file. The
 * message explains why in words the user understands; the code (for example
 * INVALID_XML or UNSAFE_KML) lets programs react to the reason.
 */
public class InvalidKmlException extends ApiException {

    public InvalidKmlException(String code, String message) {
        super(HttpStatus.BAD_REQUEST, code, message);
    }
}
