package com.bifos.assistant.usage.execution.domain;

import lombok.Getter;
import lombok.experimental.Accessors;

/** 모델에게 보내기 전에 부르는 쪽이 그만뒀다. 실행을 보내지 않고 실행 줄을 {@link #code} 로 실패시킨다. */
@Getter
@Accessors(fluent = true)
public class ModelAskCancelled extends RuntimeException {

    private final String code;


    public ModelAskCancelled(String code) {
        super(code);
        this.code = code;
    }
}
