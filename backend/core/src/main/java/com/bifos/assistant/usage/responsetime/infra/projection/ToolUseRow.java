package com.bifos.assistant.usage.responsetime.infra.projection;

/** 실행 하나의 도구 사건 줄이다. 종류를 정할 때 읽는다. */
public interface ToolUseRow {

    String getEventType();


    String getToolName();


    /** 중계 도구 줄이 실제로 부른 도구의 등록 이름이다. 다른 줄은 비어 있다. */
    String getCalledToolName();


    /** Control Plane 이 막은 호출이면 {@code policy_blocked} 다. */
    String getErrorType();


    String getToolCallId();
}
