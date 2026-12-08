package com.bifos.assistant.testsupport;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;

import java.net.http.HttpResponse;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.test.web.servlet.ResultMatcher;

/**
 * Control Plane 밖(Hermes 플러그인, 커넥터 실행기, 운영 배포)이 부르는 {@code /internal} 경로의 응답을 계약과 대조한다.
 *
 * <p>받은 본문을 그대로 넘기는 중계 경로(브라우저 중계, 플러그인 중계)는 계약이 본문을 {@code {}} 로 적으므로 보지 않는다.
 * 같은 테스트가 다른 영역 경로도 부르므로 내부 경로만 고른다. 인증 필터가 본문 없이 거절한 응답도 플러그인이 받는 응답이라 함께 본다.
 *
 * <p>{@code Origin} 헤더가 붙은 요청이 본문 없는 403 으로 끝났으면 보지 않는다. profile 토큰 필터가 화면에서 온 요청을 그렇게 끊는데, 같은
 * 경로의 403 은 처리기가 낸 오류 본문이라 계약에 함께 적을 수 없다. 화면에서 온 요청의 다른 응답은 그대로 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class InternalResponseContract {

    private static final List<String> RELAYS = List.of("/internal/browser-gateway/", "/internal/connector-relay/");


    /** 정형 응답을 내는 내부 경로인지 판정한다. */
    public static boolean contains(String uri) {
        return uri.startsWith("/internal/") && RELAYS.stream().noneMatch(uri::startsWith);
    }


    public static ResultMatcher matches() {
        return result -> {
            var request = result.getRequest();
            var response = result.getResponse();
            boolean screenCut = request.getHeader("Origin") != null && response.getStatus() == 403
                && response.getContentAsByteArray().length == 0;
            if (!request.isAsyncStarted() && !screenCut && contains(request.getRequestURI())) {
                matchesContract("internal").match(result);
            }
        };
    }


    public static HttpResponse<String> check(HttpResponse<String> response) throws Exception {
        if (cutFromScreen(response, response.body().isEmpty())) {
            return response;
        }
        return HttpResponseContract.check(response, "internal", InternalResponseContract::contains);
    }


    /** 그림처럼 본문을 바이트로 받는 테스트의 응답이다. */
    public static HttpResponse<byte[]> checkBytes(HttpResponse<byte[]> response) throws Exception {
        if (cutFromScreen(response, response.body().length == 0)) {
            return response;
        }
        return HttpResponseContract.checkBytes(response, "internal", InternalResponseContract::contains, uri -> null);
    }


    /** profile 토큰 필터가 화면에서 온 요청을 본문 없는 403 으로 끊은 응답인지 본다. */
    private static boolean cutFromScreen(HttpResponse<?> response, boolean emptyBody) {
        return response.request().headers().firstValue("Origin").isPresent() && response.statusCode() == 403 && emptyBody;
    }
}
