package com.bifos.assistant.quality.question.application.dto;

import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.fasterxml.jackson.annotation.JsonCreator;

/** 관리자가 저장하려고 보낸 묶음이나 문항의 글이다. 요청에는 글이 그대로 온다. */
public record GivenDefinition(DefinitionBody body) {

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public GivenDefinition {
    }
}
