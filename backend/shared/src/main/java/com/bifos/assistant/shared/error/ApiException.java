package com.bifos.assistant.shared.error;

import com.bifos.assistant.shared.contract.common.InstructionConfirmView;
import java.util.List;

public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final List<String> missingToolsets;


    public ApiException(ErrorCode code, String message) {
        super(message);
        this.code = code;
        this.missingToolsets = null;
    }


    public ApiException(ErrorCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.missingToolsets = null;
    }


    public ApiException(ErrorCode code, String message, List<String> missingToolsets) {
        super(message);
        this.code = code;
        this.missingToolsets = List.copyOf(missingToolsets);
    }


    public ErrorCode code() {
        return code;
    }


    public String responseReason() {
        return null;
    }


    public String responseReference() {
        return null;
    }


    public List<String> missingToolsets() {
        return missingToolsets;
    }


    /** 요청자가 올렸지만 보내지 않아 하루 정리로 지운 첨부의 번호다. 그 거절에만 있고 다른 오류는 null 이다. */
    public List<Long> goneAttachmentIds() {
        return null;
    }


    /** 지시문을 저장하기 전에 관리자가 확인할 보호 문장이다. 그 거절에만 있고 다른 오류는 null 이다. */
    public InstructionConfirmView instructionConfirm() {
        return null;
    }
}
