package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;

/** 읽은 도구 인자다. {@code message} 는 넘겨받은 화면의 한 줄에 보일 비서 글이고 없으면 null 이다. */
public record SimpleAuthCall(SimpleAuthRequest request, String message) {
}
