package com.bifos.assistant.browser.login.domain;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * OAuth 승인 요청 주소를 알아본다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서 도구 거절」 의 탭 열기). 비서가 제공자의 승인 주소를 직접
 * 열어 남은 제공자 세션으로 로그인을 끝내는 길을 막는다. OAuth 표준의 인자로만 정하므로 사이트 규칙이 아니다.
 *
 * <p>주소는 URI 문법으로 읽지 않고 첫 {@code ?} 뒤부터 {@code #} 앞까지를 {@code &} 로 나눠 본다. 브라우저는 {@code |}, {@code {}}, 깨진 퍼센트
 * 인코딩이 든 주소도 열기 때문이다. 인자 값 안에 한 번 인코딩해 넣은 다른 주소(로그인 뒤 돌아갈 주소 같은)도 한 겹 풀어 같은 규칙으로 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class OAuthRequests {

    /**
     * 승인 요청 주소인가. 질의 인자에 {@code client_id} 와 함께 {@code response_type}(RFC 6749 승인 요청)이나 {@code request_uri}(RFC 9126 PAR 승인
     * 요청)가 있거나, 인자 값을 한 겹 풀어 본 주소가 그런 주소면 참이다. 인자 이름과 값의 퍼센트 인코딩은 풀 수 있는 것만 푼다.
     */
    public static boolean authorize(String url) {
        return authorize(url, 1);
    }


    private static boolean authorize(String url, int depth) {
        if (url == null || url.isBlank()) {
            return false;
        }
        int hash = url.indexOf('#');
        String beforeHash = hash < 0 ? url : url.substring(0, hash);
        int question = beforeHash.indexOf('?');
        if (question < 0) {
            return false;
        }
        String query = beforeHash.substring(question + 1);
        Set<String> names = new HashSet<>();
        boolean nested = false;
        for (String pair : query.split("[&;]")) {
            int equals = pair.indexOf('=');
            names.add(decode(equals < 0 ? pair : pair.substring(0, equals)).strip());
            if (depth > 0 && equals >= 0 && !nested) {
                nested = authorize(decode(pair.substring(equals + 1)), depth - 1);
            }
        }
        return nested || names.contains("client_id") && (names.contains("response_type") || names.contains("request_uri"));
    }


    /** {@code +} 를 빈칸으로, 올바른 {@code %XX} 를 그 바이트로 바꾼다. 깨진 {@code %} 는 그대로 둔다. */
    private static String decode(String text) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] raw = text.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < raw.length; i++) {
            if (raw[i] == '+') {
                out.write(' ');
            } else if (raw[i] == '%' && i + 2 < raw.length && hex(raw[i + 1]) >= 0 && hex(raw[i + 2]) >= 0) {
                out.write(hex(raw[i + 1]) * 16 + hex(raw[i + 2]));
                i += 2;
            } else {
                out.write(raw[i]);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }


    private static int hex(byte value) {
        return Character.digit(value, 16);
    }
}
