package com.bifos.assistant.acp.infra;

import java.util.Arrays;
import lombok.RequiredArgsConstructor;

/** {@code session/update} 가 전하는 사건의 종류({@code sessionUpdate})다. */
@RequiredArgsConstructor
enum AcpUpdateKind {
    MESSAGE_CHUNK("agent_message_chunk"),
    TOOL_CALL("tool_call"),
    TOOL_CALL_UPDATE("tool_call_update"),
    /** 옮기지 않는 종류다. */
    OTHER("");


    private final String wire;


    static AcpUpdateKind of(String wire) {
        return Arrays.stream(values()).filter(value -> value.wire.equals(wire)).findFirst().orElse(OTHER);
    }
}
