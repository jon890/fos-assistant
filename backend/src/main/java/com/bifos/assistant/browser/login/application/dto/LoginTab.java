package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.login.domain.LoginForm;

/**
 * Control Plane 이 연 로그인 탭이다. {@code release} 를 닫을 때까지 로그인 잠금과 탭 지키기를 쥔다.
 *
 * @param tab 로그인 탭의 CDP target id
 * @param loginHost 처음 판정한 최상위 호스트
 * @param form 연 뒤 판정한 칸 모양
 * @param release 잠금과 탭 지키기를 놓는 핸들
 */
public record LoginTab(String tab, String loginHost, LoginForm form, BrowserUsageHandle release) {
}
