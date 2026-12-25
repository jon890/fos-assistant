package com.bifos.assistant.browser.login.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 휴대폰 앱 승인을 기다리는 카드에 보일 승인 화면이다(docs/features/browser/in-chat-login/design.md 의 「PR6 승인 화면 읽기」, 「PR8 단계와 카드」). 안내 글과 단추
 * 글은 카드 응답에만 나가고 모델, 실행 기록, 알림, 로그에는 넣지 않는다(스펙 DECISION53).
 *
 * @param guide 화면의 승인 안내 문장
 * @param remaining 화면의 남은 초. 못 찾았으면 null 이다
 * @param expired 승인 시간이 지났는가
 * @param actions 카드 단추. 사람이 누르면 같은 문서의 같은 단추를 서버가 누른다
 * @param code 앱에 넣을 코드. 주인의 카드 응답에만 나가고 로그에 남지 않게 {@link #toString} 에서 뺀다. 없으면 null 이다
 * @param qr 앱으로 찍을 QR 의 PNG data URL. {@code code} 와 같이 다룬다
 * @param refresh "새 코드 받기" 의 번호. 코드나 QR 카드가 아니면 null 이다
 * @param confirm "앱에서 승인했어요" 의 번호. 사이트 화면의 단추를 눌러야 끝나는 곳이 아니면 null 이다
 */
public record LoginApproval(List<String> guide, Integer remaining, boolean expired, List<Action> actions,
    @JsonInclude(JsonInclude.Include.NON_NULL) String code, @JsonInclude(JsonInclude.Include.NON_NULL) String qr,
    @JsonInclude(JsonInclude.Include.NON_NULL) String refresh, @JsonInclude(JsonInclude.Include.NON_NULL) String confirm) {

    public LoginApproval {
        guide = List.copyOf(guide);
        actions = List.copyOf(actions);
    }


    /** 앱에 옮길 코드와 QR 이 없는 승인 화면이다. */
    public LoginApproval(List<String> guide, Integer remaining, boolean expired, List<Action> actions) {
        this(guide, remaining, expired, actions, null, null, null, null);
    }


    /** 앱에 넣을 코드를 더한 승인 화면이다. */
    public LoginApproval withCode(String shown) {
        return new LoginApproval(guide, remaining, expired, actions, shown, qr, refresh, confirm);
    }


    /** 앱에 옮길 것이 있는가. */
    public boolean onPhone() {
        return code != null || qr != null || refresh != null;
    }


    @Override
    public String toString() {
        return "LoginApproval[remaining=" + remaining + ", expired=" + expired + ", 글과 코드 숨김]";
    }


    /**
     * 카드 단추 하나다. {@code id} 는 그 문서와 단추에 묶인 번호다. {@code label} 은 쥔 값을 가린 화면 글이고 웹이 그대로
     * 보인다. {@code use} 는 판단이 고른 쓰임({@code ButtonUse} 의 이름)이고 없으면 null 이다.
     */
    public record Action(String id, String label, boolean resend, String use) {
    }
}
