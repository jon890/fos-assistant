package com.bifos.assistant.testsupport;

import java.net.http.HttpResponse;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 실제 HTTP 로 호출하는 기존 관리자 통합 테스트도 MockMvc 와 같은 응답 검사를 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AdminHttpResponseContract {

    public static HttpResponse<String> check(HttpResponse<String> response) throws Exception {
        return HttpResponseContract.check(response, "admin", uri -> uri.startsWith("/api/v1/admin/"));
    }
}
