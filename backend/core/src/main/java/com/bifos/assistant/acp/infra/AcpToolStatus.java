package com.bifos.assistant.acp.infra;

import java.util.Arrays;
import lombok.RequiredArgsConstructor;

/** 도구 호출의 상태({@code status})다. */
@RequiredArgsConstructor
enum AcpToolStatus {
    COMPLETED("completed"),
    FAILED("failed"),
    /** 아직 끝나지 않은 상태다. */
    OTHER("");


    private final String wire;


    static AcpToolStatus of(String wire) {
        return Arrays.stream(values()).filter(value -> value.wire.equals(wire)).findFirst().orElse(OTHER);
    }
}
