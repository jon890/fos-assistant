package com.bifos.assistant.connector.connection.domain;

import java.time.Instant;

/**
 * 한 profile 의 에이전트에 붙은 연결 하나와 그 마지막 사용 시각이다. 연결의 칸 값은 읽지 않는다.
 *
 * @param connectionId 연결 번호
 * @param connectorId 플러그인 ID
 * @param mcpServer 붙일 때 선언한 MCP 서버 이름. 옛 바인딩은 null
 * @param lastUsedAt 마지막으로 성공해 쓴 시각. 쓴 적이 없으면 null
 */
public record BoundUse(Long connectionId, String connectorId, String mcpServer, Instant lastUsedAt) {

    /** 그 등록 이름이 이 연결의 MCP 서버가 낸 도구인가. */
    public boolean owns(String hermesTool) {
        return mcpServer != null && hermesTool.startsWith(HermesToolName.of(mcpServer, ""));
    }
}
