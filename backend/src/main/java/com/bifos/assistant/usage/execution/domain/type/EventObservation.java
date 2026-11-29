package com.bifos.assistant.usage.execution.domain.type;

/** 실행 성공 여부와 별개인 사건 스트림의 관측 범위다. 자식 수나 비용의 확정을 뜻하지 않는다. */
public enum EventObservation {
    UNKNOWN,
    OBSERVING,
    OBSERVED,
    INCOMPLETE;


    /** 스트림을 읽던 중에 실행이 끝났을 때의 값이다. 읽던 중이 아니면 그대로다. */
    public EventObservation interrupted() {
        return this == OBSERVING ? INCOMPLETE : this;
    }


    /** 스트림 읽기가 끝났을 때의 값이다. 끝까지 봤다는 표시는 읽던 중일 때만 남기고, 실패 표시는 뒤늦은 정상 종료로 지우지 않는다. */
    public EventObservation finished(boolean complete) {
        if (!complete) {
            return INCOMPLETE;
        }
        return this == OBSERVING ? OBSERVED : this;
    }
}
