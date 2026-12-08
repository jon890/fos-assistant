package com.bifos.assistant.connector;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;

import com.bifos.assistant.shared.contract.ConnectorsArea;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.test.web.servlet.ResultMatcher;

/**
 * 컨트롤러 테스트의 응답을 경로가 속한 영역의 계약과 대조한다. 플러그인 연결 영역과 대화 영역 경로를 함께 부르는 테스트가 쓴다.
 *
 * <p>연결 영역 경로의 판정은 {@link ConnectorsArea} 가 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ConnectorsContract {

    static ResultMatcher matches() {
        return result -> {
            String uri = result.getRequest().getRequestURI();
            if (result.getHandler() == null) {
                return;
            }
            if (ConnectorsArea.contains(uri)) {
                matchesContract("connectors").match(result);
            } else if (uri.startsWith("/api/v1/chat/")) {
                matchesContract("chat").match(result);
            }
        };
    }
}
