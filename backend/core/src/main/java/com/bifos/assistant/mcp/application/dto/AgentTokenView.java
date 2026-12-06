package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.mcp.domain.AgentToken;
import java.time.Instant;

/** 발급한 토큰 가운데 다시 보여 줄 수 있는 값이다. 해시와 원문은 넣지 않는다. */
public record AgentTokenView(
    Long id,
    String profileName,
    String label,
    Instant createdAt,
    Instant lastUsedAt,
    Instant revokedAt) {

    /** 저장한 토큰에서 보여 줄 값만 고른다. */
    public static AgentTokenView of(AgentToken token) {
        return new AgentTokenView(
            token.id(),
            token.profileName(),
            token.label(),
            token.createdAt(),
            token.lastUsedAt(),
            token.revokedAt());
    }
}
