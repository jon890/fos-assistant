package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;

/**
 * 로그인 카드가 그릴 상태다. 칸 뜻은 docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」 가 갖는다. 값과 화면 글은 없고, 문구는 웹이
 * 단계와 {@code notice} 로 정한다(설계 DECISION19). {@code tab} 은 원격 화면으로 열 탭이다.
 */
public record LoginCardState(String site, String siteName, LoginStep step, List<String> fields, String notice, String tab) {

    public LoginCardState {
        fields = List.copyOf(fields);
    }
}
