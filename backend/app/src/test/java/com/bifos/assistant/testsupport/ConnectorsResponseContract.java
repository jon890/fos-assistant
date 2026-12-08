package com.bifos.assistant.testsupport;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;

import com.bifos.assistant.shared.contract.ConnectorsArea;
import java.net.http.HttpResponse;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.test.web.servlet.ResultMatcher;

/**
 * 플러그인 연결 영역의 응답을 계약과 대조한다. 같은 테스트가 관리자, 대화 영역 경로도 부르므로 이 영역 경로만 고른다.
 *
 * <p>연결 영역 경로의 판정은 {@link ConnectorsArea} 가 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectorsResponseContract {

    public static ResultMatcher matches() {
        return result -> {
            // 비동기로 시작한 요청은 본문이 아직 없다. 처리기가 없는 요청은 지운 경로가 없는지 보는 테스트다.
            if (result.getHandler() != null && !result.getRequest().isAsyncStarted()
                && ConnectorsArea.contains(result.getRequest().getRequestURI())) {
                matchesContract("connectors").match(result);
            }
        };
    }


    public static HttpResponse<String> check(HttpResponse<String> response) throws Exception {
        return HttpResponseContract.check(response, "connectors", ConnectorsArea::contains);
    }
}
