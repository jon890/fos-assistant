package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;

/**
 * 로그인 카드가 그릴 상태다. 칸 뜻은 docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」 가 갖는다. 값은 없고, 문구는 웹이
 * 단계와 {@code notice} 로 정한다(설계 DECISION19). {@code tab} 은 원격 화면으로 열 탭이다. {@code approval} 은 휴대폰 앱 승인 화면을 읽은
 * 것이고 승인 화면이 아니면 null 이다(설계 「PR6 승인 화면 읽기」).
 */
public record LoginCardState(String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval) {

    public LoginCardState {
        fields = List.copyOf(fields);
    }


    /** 승인 화면이 아닌 카드다. */
    public LoginCardState(String site, String siteName, LoginStep step, List<String> fields, String notice, String tab) {
        this(site, siteName, step, fields, notice, tab, null);
    }
}
