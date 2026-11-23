package com.payroute.api;

import java.util.List;

public record ErrorResponse(String error, String message, List<String> details) {

    static ErrorResponse of(String error, String message) {
        return new ErrorResponse(error, message, List.of());
    }
}
