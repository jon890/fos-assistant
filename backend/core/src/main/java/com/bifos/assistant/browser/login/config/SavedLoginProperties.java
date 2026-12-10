package com.bifos.assistant.browser.login.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 저장한 로그인의 운영 끄기 값이다(docs/features/browser/in-chat-login/design.md 의 설계 DECISION16).
 *
 * <p>값 이름을 {@code assistant.browser.saved-login-enabled} 로 두려고 {@code BrowserProperties} 와 같은 접두사로 따로 받는다. 꺼도 줄은
 * 그대로이고 목록, 지우기, 스위치는 된다. 저장(PR2)과 다시 로그인(PR3)만 멈춘다.
 *
 * @param savedLoginEnabled 저장과 다시 로그인을 하는가. 기본 켜짐이다
 * @param simpleAuthEnabled 비서에게 간편인증 카드 요청 도구를 내보이는가. 화면의 간편인증 카드가 나오기 전이라 기본 꺼짐이다
 * (docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」)
 */
@Validated
@ConfigurationProperties(prefix = "assistant.browser")
public record SavedLoginProperties(@DefaultValue("true") boolean savedLoginEnabled, @DefaultValue("false") boolean simpleAuthEnabled) {
}
