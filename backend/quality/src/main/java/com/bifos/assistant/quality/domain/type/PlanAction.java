package com.bifos.assistant.quality.domain.type;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 평가 차례가 띄운 계획을 시작할지 정한다. */
public enum PlanAction {
    @JsonProperty("start")
    START,
    @JsonProperty("leave")
    LEAVE
}
