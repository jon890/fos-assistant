package com.bifos.assistant.acp.infra;

import java.util.Arrays;
import lombok.RequiredArgsConstructor;

/** prompt 가 끝난 까닭({@code stopReason})이다. 모르는 까닭의 원문은 부르는 쪽이 오류 글에 남긴다. */
@RequiredArgsConstructor
enum AcpStopReason {
    END_TURN("end_turn"),
    CANCELLED("cancelled"),
    /** 한도 초과나 거절처럼 실패로 끝내는 까닭이다. */
    OTHER("");


    private final String wire;


    static AcpStopReason of(String wire) {
        return Arrays.stream(values()).filter(value -> value.wire.equals(wire)).findFirst().orElse(OTHER);
    }
}
