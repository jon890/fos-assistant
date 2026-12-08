package com.bifos.assistant.usage.responsetime.domain;

/** turn 하나의 응답 시간을 어떻게 재는가(응답 시간 추이 스펙 REQ1). 어느 turn 이 어느 값인지는 대화 쪽이 정한다. */
public enum ResponseTimeMode {
    /** 재지 않는다. */
    NONE,
    /** 사람이든 평가 전용 사용자든 잰다. */
    ANY_USER,
    /** 평가 전용 사용자의 실행만 잰다. */
    EVALUATION_ONLY
}
