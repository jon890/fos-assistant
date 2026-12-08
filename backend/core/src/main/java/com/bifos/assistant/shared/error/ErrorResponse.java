package com.bifos.assistant.shared.error;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

/** @param goneAttachmentIds 하루 정리로 지워 보내지 못한 요청자의 첨부 번호. {@code ATTACHMENT_GONE} 의 보내기 거절에만 있다 */
public record ErrorResponse(String code, String message,
    @JsonInclude(JsonInclude.Include.NON_NULL) List<String> missingToolsets,
    @JsonInclude(JsonInclude.Include.NON_NULL) String reason,
    @JsonInclude(JsonInclude.Include.NON_NULL) String reference,
    @JsonInclude(JsonInclude.Include.NON_NULL) List<Long> goneAttachmentIds) {
    public ErrorResponse(String code, String message, List<String> missingToolsets, String reason, String reference) {
        this(code, message, missingToolsets, reason, reference, null);
    }


    public ErrorResponse(String code, String message, List<String> missingToolsets) {
        this(code, message, missingToolsets, null, null);
    }


    public ErrorResponse(String code, String message) {
        this(code, message, null);
    }
}
