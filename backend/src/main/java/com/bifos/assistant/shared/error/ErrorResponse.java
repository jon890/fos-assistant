package com.bifos.assistant.shared.error;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

public record ErrorResponse(String code, String message,
    @JsonInclude(JsonInclude.Include.NON_NULL) List<String> missingToolsets,
    @JsonInclude(JsonInclude.Include.NON_NULL) String reason,
    @JsonInclude(JsonInclude.Include.NON_NULL) String reference) {
    public ErrorResponse(String code, String message, List<String> missingToolsets) {
        this(code, message, missingToolsets, null, null);
    }


    public ErrorResponse(String code, String message) {
        this(code, message, null);
    }
}
