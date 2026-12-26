package com.bifos.assistant.quality.domain.type;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 차례 동작을 그 차례를 보내기 전에 할지, 차례가 도는 동안 할 때가 되면 할지, 차례가 끝나거나 사람의 답을 기다리며 멈춘 뒤에 할지다. */
public enum ActionTiming {
    @JsonProperty("before")
    BEFORE,
    @JsonProperty("during")
    DURING,
    @JsonProperty("after")
    AFTER
}
