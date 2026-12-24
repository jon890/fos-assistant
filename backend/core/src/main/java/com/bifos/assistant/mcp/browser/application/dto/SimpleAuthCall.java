package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;

/**
 * 읽은 도구 인자다.
 *
 * @param message 넘겨받은 화면의 한 줄에 보일 비서 글. 없으면 null 이다
 * @param phoneChecked 앞 요청이 휴대폰에 왔는지 사람이 확인했다고 비서가 적었는가
 */
public record SimpleAuthCall(SimpleAuthRequest request, String message, boolean phoneChecked) {
}
