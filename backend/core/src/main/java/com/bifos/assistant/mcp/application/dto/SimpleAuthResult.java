package com.bifos.assistant.mcp.application.dto;

import java.time.Instant;

/**
 * 간편인증 도구의 답이다.
 *
 * @param reason 원격 화면으로 넘겼을 때만 남기는 판정 사유
 * @param previousAt 앞 요청이 갔는지 몰라 보내지 않았거나 원격 화면으로 넘겼을 때만 주는, 앞 요청을 보낸 때
 */
public record SimpleAuthResult(String status, String reason, Instant previousAt) {
    public SimpleAuthResult(String status) {
        this(status, null, null);
    }


    public SimpleAuthResult(String status, String reason) {
        this(status, reason, null);
    }
}
