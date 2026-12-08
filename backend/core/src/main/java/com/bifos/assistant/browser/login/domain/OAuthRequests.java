package com.bifos.assistant.browser.login.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * OAuth 승인 요청 주소를 알아본다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서 도구 거절」 의 탭 열기). 비서가 제공자의 승인 주소를 직접
 * 열어 남은 제공자 세션으로 로그인을 끝내는 길을 막는다. OAuth 표준의 인자로만 정하므로 사이트 규칙이 아니다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class OAuthRequests {

    /**
     * 질의 인자에 {@code response_type} 과 {@code client_id} 가 함께 있는 주소인가. 인자 이름은 퍼센트 인코딩을 풀어 대소문자 그대로 비교한다. 읽지 못하는
     * 주소는 거짓이다. 공개 웹 주소인지는 부르는 쪽이 따로 본다.
     */
    public static boolean authorize(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String query;
        try {
            query = new URI(url.strip()).getRawQuery();
        } catch (URISyntaxException ex) {
            return false;
        }
        if (query == null || query.isEmpty()) {
            return false;
        }
        Set<String> names = new HashSet<>();
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String name = equals < 0 ? pair : pair.substring(0, equals);
            try {
                names.add(URLDecoder.decode(name, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ex) {
                names.add(name);
            }
        }
        return names.contains("response_type") && names.contains("client_id");
    }
}
