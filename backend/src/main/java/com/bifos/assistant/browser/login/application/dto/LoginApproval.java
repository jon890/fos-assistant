package com.bifos.assistant.browser.login.application.dto;

import java.util.List;

/**
 * 휴대폰 앱 승인을 기다리는 카드에 보일 승인 화면이다(docs/features/browser/in-chat-login/design.md 의 「PR6 승인 화면 읽기」, 「PR8 단계와 카드」). 안내 글과 단추
 * 글은 카드 응답에만 나가고 모델, 실행 기록, 알림, 로그에는 넣지 않는다(스펙 DECISION53).
 *
 * @param guide 화면의 승인 안내 문장
 * @param remaining 화면의 남은 초. 못 찾았으면 null 이다
 * @param expired 승인 시간이 지났는가
 * @param actions 카드 단추. 사람이 누르면 같은 문서의 같은 단추를 서버가 누른다
 */
public record LoginApproval(List<String> guide, Integer remaining, boolean expired, List<Action> actions) {

    public LoginApproval {
        guide = List.copyOf(guide);
        actions = List.copyOf(actions);
    }


    /**
     * 카드 단추 하나다. {@code id} 는 그 문서와 단추에 묶인 번호다. {@code use} 는 판단이 고른 쓰임({@code ButtonUse} 의 이름)이고, 웹이 그 쓰임의
     * 한국어 이름을 보인다. 쓰임이 없으면 null 이고 웹은 화면 글 {@code label} 을 자르지 않고 보인다(설계 「PR8 단계와 카드」 의 2026-12-05 줄).
     */
    public record Action(String id, String label, boolean resend, String use) {
    }


    /** 시간이 지나 로그인 화면으로 돌아온 때의 카드다. 안내와 단추 없이 시간 지남만 보인다. */
    public static LoginApproval expiredOnly() {
        return new LoginApproval(List.of(), null, true, List.of());
    }
}
