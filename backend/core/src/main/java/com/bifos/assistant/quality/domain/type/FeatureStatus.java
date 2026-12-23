package com.bifos.assistant.quality.domain.type;

/** 기능 하나의 확인 결과다. */
public enum FeatureStatus {
    PASSED,
    FAILED,
    /** 기능 마감을 넘겼거나 Hermes 를 기다리다 시간이 다 됐다. */
    TIMED_OUT,
    /** 보내지 않고 건너뛰었다. 통과도 실패도 아니며 확인 전체의 상태는 나머지 기능으로 정한다. */
    SKIPPED;


    /** 확인을 실패로 만드는 결과인가. */
    public boolean failed() {
        return this == FAILED || this == TIMED_OUT;
    }
}
