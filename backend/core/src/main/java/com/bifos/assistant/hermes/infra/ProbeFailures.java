package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * 대시보드 MCP probe 의 오류 글을 정해 둔 까닭 낱말로 바꾼다. 글은 서버 출력과 예외 본문이 섞일 수 있어 옮기지 않는다.
 *
 * <p>실행기가 옛 정의를 띄우지 않고 곧바로 끝나면 연결이 닫힌 것으로 보인다(docs/features/platform/user-secret-store/design.md 의 「실행기」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ProbeFailures {

    static String of(JsonNode error) {
        if (error == null || !error.isString() || error.stringValue().isBlank()) {
            return ProbeResult.FAILURE_UNKNOWN;
        }
        String text = error.stringValue().toLowerCase(Locale.ROOT);
        if (text.contains("oauth")) {
            return "oauth_required";
        }
        if (text.contains("timed out") || text.contains("timeout")) {
            return "timeout";
        }
        if (text.contains("connection closed") || text.contains("closedresourceerror") || text.contains("brokenresourceerror")) {
            return "connection_closed";
        }
        if (text.contains("no such file") || text.contains("not found") || text.contains("filenotfounderror")) {
            return "command_not_found";
        }
        return "error";
    }
}
