package com.bifos.assistant.quality.question.domain;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;

/** 저장하려는 글이 검사에 걸렸다. 응답의 {@code reference} 가 칸의 자리, {@code reason} 이 까닭이다. */
public class DefinitionRejectedException extends ApiException {

    private final String field;
    private final String reason;


    public DefinitionRejectedException(InvalidDefinitionException cause) {
        super(ErrorCode.EVAL_DEFINITION_INVALID, "the evaluation definition is invalid", cause);
        this.field = cause.field();
        this.reason = cause.reason();
    }


    @Override
    public String responseReason() {
        return reason;
    }


    @Override
    public String responseReference() {
        return field;
    }
}
