package com.bifos.assistant.acp.infra;

import java.util.Arrays;
import lombok.RequiredArgsConstructor;

/** 런타임이 묻는 권한 선택지의 종류({@code kind})다. */
@RequiredArgsConstructor
enum AcpPermissionKind {
    REJECT_ONCE("reject_once"),
    REJECT_ALWAYS("reject_always"),
    /** 허락하는 선택지다. 고르지 않는다. */
    OTHER("");


    private final String wire;


    static AcpPermissionKind of(String wire) {
        return Arrays.stream(values()).filter(value -> value.wire.equals(wire)).findFirst().orElse(OTHER);
    }
}
