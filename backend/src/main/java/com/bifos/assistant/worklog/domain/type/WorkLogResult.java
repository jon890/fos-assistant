package com.bifos.assistant.worklog.domain.type;

/** 작업 기록 줄의 결과다. 한 번만 채운다. 비어 있으면 확인 중이다. */
public enum WorkLogResult {
    DONE,
    FAILED,
    /** 실행됐는지 알 수 없다. 결과가 오지 않은 채 실행이 끝났거나 연결이 끊겼다 */
    UNKNOWN
}
