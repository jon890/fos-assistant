package com.bifos.assistant.mcp.browser.application.dto;

import java.util.Map;
import java.util.Optional;

/**
 * 사람에게 넘기려는 화면에 뜬 코드다.
 *
 * @param code 사이트가 앱에 넣으라고 띄운 코드. 없으면 빈 값
 * @param login 넘기는 대신 로그인 알림이 맡은 결과. 있으면 화면을 넘기지 않고 그대로 비서에게 준다
 */
public record ShownCode(Optional<String> code, Optional<Map<String, Object>> login) {
}
