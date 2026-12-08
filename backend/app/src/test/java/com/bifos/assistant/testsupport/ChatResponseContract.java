package com.bifos.assistant.testsupport;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;

import java.net.http.HttpResponse;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.test.web.servlet.ResultMatcher;

/**
 * 대화 영역의 응답을 계약과 대조한다. 같은 테스트가 다른 영역 경로도 부르므로 대화 영역 경로만 고른다.
 *
 * <p>영역은 {@code contracts/README.md} 의 경로 표를 따른다. {@code /api/v1/chat} 아래에서 {@code memory-uses} 는 기억 영역이다. 보관함, 끝난 일,
 * 사용 사례, 맡길 일 목록은 {@code /api/v1/chat} 밖이지만 대화 영역이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ChatResponseContract {

    private static final Pattern FILES = Pattern.compile("^/api/v1/chat/conversations/[^/]+/files/.+");
    private static final Pattern VAULT_FILES = Pattern.compile("^/api/v1/artifact-vault/[^/]+/files/.+");
    private static final List<String> OUTSIDE_CHAT = List.of("/api/v1/artifact-vault", "/api/v1/finished-work", "/api/v1/use-cases",
        "/api/v1/task-catalog");


    public static ResultMatcher matches() {
        return result -> {
            // 비동기로 시작한 요청은 본문이 아직 없어 다시 보낸 비동기 결과에서 본다. 처리기가 없는 요청은 지운 경로가 없는지 보는 테스트다.
            if (result.getHandler() != null && !result.getRequest().isAsyncStarted()
                && inChat(result.getRequest().getRequestURI())) {
                matchesContract("chat").match(result);
            }
        };
    }


    public static HttpResponse<String> check(HttpResponse<String> response) throws Exception {
        return HttpResponseContract.check(response, "chat", ChatResponseContract::inChatOperation, ChatResponseContract::pattern);
    }


    public static HttpResponse<byte[]> checkBytes(HttpResponse<byte[]> response) throws Exception {
        return HttpResponseContract.checkBytes(response, "chat", ChatResponseContract::inChatOperation, ChatResponseContract::pattern);
    }


    static boolean inChat(String uri) {
        return uri.startsWith("/api/v1/chat/") && !uri.contains("/memory-uses")
            || OUTSIDE_CHAT.stream().anyMatch(prefix -> uri.equals(prefix) || uri.startsWith(prefix + "/"));
    }


    private static String pattern(String uri) {
        if (FILES.matcher(uri).matches()) {
            return "/api/v1/chat/conversations/{conversationId}/files/{*path}";
        }
        return VAULT_FILES.matcher(uri).matches() ? "/api/v1/artifact-vault/{id}/files/{*path}" : null;
    }


    /** 상위 폴더 조각({@code ..}, 인코딩한 것 포함)이 든 주소는 보안 필터가 처리기 전에 본문 없이 거절한다. 계약의 연산에 닿지 않은 응답이다. */
    private static boolean inChatOperation(String uri) {
        return inChat(uri) && !URLDecoder.decode(uri, StandardCharsets.UTF_8).contains("/../");
    }
}
