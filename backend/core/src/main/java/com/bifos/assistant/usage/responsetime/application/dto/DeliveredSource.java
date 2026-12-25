package com.bifos.assistant.usage.responsetime.application.dto;

/** 결과 전달 묶음의 항목이 온 곳 가운데 응답 시간이 찾는 것이다. 상수 이름이 {@code items_json} 의 {@code source} 글자다. */
public enum DeliveredSource {
    /** 다른 에이전트에게 맡긴 결과다. */
    DELEGATION,
    /** native 하위 에이전트의 결과다. */
    NATIVE_DELEGATION,
    /** 큰 작업의 결과다. */
    WORK;


    /** 항목을 찾는 열쇠다. */
    public String key(Long resultId) {
        return name() + ":" + resultId;
    }
}
