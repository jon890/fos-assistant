package com.bifos.assistant.connector;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;

import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.test.web.servlet.ResultMatcher;

/**
 * 컨트롤러 테스트의 응답을 경로가 속한 영역의 계약과 대조한다. 플러그인 연결 영역과 대화 영역 경로를 함께 부르는 테스트가 쓴다.
 *
 * <p>영역은 {@code contracts/README.md} 의 경로 표를 따른다. 접두는 경로 조각 단위로 비교한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ConnectorsContract {

    private static final List<String> PREFIXES = List.of("/api/v1/connections", "/api/v1/connector-actions",
        "/api/v1/connector-grants", "/api/v1/connectors", "/api/v1/product-offers");


    static ResultMatcher matches() {
        return result -> {
            String uri = result.getRequest().getRequestURI();
            if (result.getHandler() == null) {
                return;
            }
            if (PREFIXES.stream().anyMatch(prefix -> uri.equals(prefix) || uri.startsWith(prefix + "/"))) {
                matchesContract("connectors").match(result);
            } else if (uri.startsWith("/api/v1/chat/")) {
                matchesContract("chat").match(result);
            }
        };
    }
}
