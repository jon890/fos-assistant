package com.bifos.assistant.browser.login.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * 로그인 화면 식(`login-screen.js`) 끝의 {@code })(<명령 JSON>)} 에서 명령을 읽는 테스트 도우미다. 명령은 {@code Map.of} 로 만들어 키 순서가 JVM
 * 마다 달라지므로, 테스트는 직렬화된 문자열 대신 이 도우미로 읽은 값을 비교한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LoginScriptCommand {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CALL = "})(";


    /** 식의 명령 JSON 이다. 식 모양이 다르면 {@link MissingNode} 를 돌려준다. */
    static JsonNode of(Object expression) {
        String text = String.valueOf(expression).strip();
        int start = text.lastIndexOf(CALL);
        if (start < 0 || !text.endsWith(")")) {
            return MissingNode.getInstance();
        }
        return JSON.readTree(text.substring(start + CALL.length(), text.length() - 1));
    }
}
