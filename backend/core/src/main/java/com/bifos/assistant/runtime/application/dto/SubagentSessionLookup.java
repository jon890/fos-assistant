package com.bifos.assistant.runtime.application.dto;

import com.bifos.assistant.runtime.domain.SubagentSessionUsage;

/** 하위 session 조회 결과다. 없는 session 과 조회하지 못한 session 을 구분한다. */
public record SubagentSessionLookup(State state, SubagentSessionUsage usage) {

    public enum State {
        FOUND,
        NOT_FOUND,
        UNAVAILABLE
    }


    public static SubagentSessionLookup found(SubagentSessionUsage usage) {
        return new SubagentSessionLookup(State.FOUND, usage);
    }


    public static SubagentSessionLookup notFound() {
        return new SubagentSessionLookup(State.NOT_FOUND, null);
    }


    public static SubagentSessionLookup unavailable() {
        return new SubagentSessionLookup(State.UNAVAILABLE, null);
    }
}
