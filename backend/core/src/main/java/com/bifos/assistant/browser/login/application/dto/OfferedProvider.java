package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginMethod;

/**
 * 판단이 고른 간편 로그인 단추 하나와 판단이 그 단추에 정한 제공자 등록 도메인이다(docs/features/browser/in-chat-login/design.md 의 「PR8 다시 로그인과
 * 기억한 방식」).
 *
 * @param choice 카드에 보일 선택지
 * @param site 제공자 등록 도메인
 */
public record OfferedProvider(LoginCardState.Choice choice, String site) {

    /** 방식 기록에 쓸 단추다. */
    public LoginMethod.Option option() {
        return new LoginMethod.Option(choice.name(), choice.label(), site);
    }
}
