package com.bifos.assistant.connector.action.domain.type;

import java.util.Arrays;
import java.util.Optional;

/**
 * 사람에게 「내 브라우저」 화면을 넘긴 단계다. 플러그인 결과와 fos-ctx 의 알림에서는 소문자 {@link #wire} 로 온다.
 *
 * <p>어휘는 {@code docs/adr/ADR-20261111-connector-handoff.md} 의 「결정」 이 갖는다. 웹의 {@code handoff.ts} 가 같은 목록과 제목을
 * 쓰고, fos-ctx 의 {@code handoff.py} 는 플러그인이 낼 수 있는 단계만 쓴다. 결제와 탭 확인은 금융 승인의 결과 판정이 직접 적는다
 * ({@code docs/adr/ADR-20261113-purchase-checkout.md}). 플러그인 알림으로는 받지 않는다.
 */
public enum HandoffNeed {
    LOGIN("login", "「내 브라우저」에서 로그인해 주세요", true),
    CAPTCHA("captcha", "「내 브라우저」에서 보안 확인을 풀어 주세요", true),
    DEVICE_CHECK("device_check", "「내 브라우저」에서 기기 인증을 해 주세요", true),
    /** 사이트가 사람인지 의심해 막은 화면이다. 보안문자 그림을 푸는 {@link #CAPTCHA} 와 나눈다. */
    BOT_CHECK("bot_check", "「내 브라우저」에서 자동 접속 확인을 풀어 주세요", true),
    /** 플러그인이 기대한 자리나 칸을 찾지 못했거나 기대한 사이트가 아닌 화면이다. */
    UNEXPECTED_PAGE("unexpected_page", "「내 브라우저」에서 화면을 확인해 주세요", true),
    /**
     * 사람이 「직접 할게요」 로 브라우저를 쥐어 중계가 플러그인을 거절했다(ADR-20261116 / browser-lock). 탭을 만들기 전에 거절됐으면 탭이
     * 없다.
     */
    HUMAN_BROWSER("human_browser", "「내 브라우저」를 직접 쓰는 동안 멈췄어요", true),
    /**
     * 플러그인 연결 칸(token 같은 비밀값)이 비었거나 서비스가 그 값을 거절해 멈췄다. 탭이 없다. 대화의 연결 카드가 지금 연결 저장 경로로 받는다
     * (docs/features/browser/in-chat-login/design.md 의 「PR5 연결 칸을 대화에서 받기」).
     */
    CONNECTION("connection", "서비스 연결이 필요해요", true),
    /**
     * 본인 정보를 넣고 인증 앱에서 승인하는 간편인증 화면에서 멈췄다. 비서의 카드 요청을 Control Plane 이 판정해 직접 적는다. 대화의 간편인증 카드가 값을 받아
     * 새로 연 인증 탭에 넣는다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」).
     */
    SIMPLE_AUTH("simple_auth", "간편인증이 필요해요", false),
    /** 주문서까지 채웠고 최종 금액이 승인한 예상 합계 안이다. 결제는 사람이 한다(ADR-20261113 / purchase-checkout). */
    PAYMENT("payment", "「내 브라우저」에서 결제해 주세요", false),
    /** 결제를 제출한 뒤 인증만 사람이 한다. */
    PAYMENT_AUTH("payment_auth", "「내 브라우저」에서 결제 인증을 마쳐 주세요", false),
    /** 주문서를 채운 결과를 모른다. 다시 보내지 않고 사람이 열린 탭을 본다(spec DECISION33). 탭이 없을 수 있다. */
    TAB_CHECK("tab_check", "「내 브라우저」에 열린 탭을 확인해 주세요", false),
    /**
     * 에이전트의 화면 조작이 결제·게시·전송·삭제처럼 사람만 할 단추 앞에서 멈췄다. Control Plane 의 화면 조작 승인 줄에 직접 적는다
     * (docs/features/browser/agent-browser/design.md 의 「PR3 사람 몫 자동 멈춤」).
     */
    HUMAN_STEP("human_step", "「내 브라우저」에서 마지막 단계를 직접 해 주세요", false);


    private final String wire;
    private final String title;
    private final boolean fromPlugin;


    HandoffNeed(String wire, String title, boolean fromPlugin) {
        this.wire = wire;
        this.title = title;
        this.fromPlugin = fromPlugin;
    }


    public String wire() {
        return wire;
    }


    /** 카드가 값을 받아 Control Plane 이 새로 연 탭에 넣는 단계인가. 로그인과 간편인증이다. */
    public boolean signIn() {
        return this == LOGIN || this == SIMPLE_AUTH;
    }


    /** 알림과 카드의 제목이다. 웹의 {@code handoff.ts} 와 같은 글이다. */
    public String title() {
        return title;
    }


    /** 플러그인 결과나 fos-ctx 알림이 낸 낱말이다. 모르는 낱말이거나 결과 판정만 적는 단계면 비어 있다. */
    public static Optional<HandoffNeed> fromWire(String value) {
        return Arrays.stream(values()).filter(need -> need.fromPlugin && need.wire.equals(value)).findFirst();
    }
}
