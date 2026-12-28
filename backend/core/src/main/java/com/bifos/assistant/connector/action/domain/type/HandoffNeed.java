package com.bifos.assistant.connector.action.domain.type;

import java.util.Arrays;
import java.util.Optional;

/**
 * 사람에게 「내 브라우저」 화면을 넘긴 단계다. 플러그인 결과와 fos-ctx 의 알림에서는 소문자 {@link #wire} 로 온다.
 *
 * <p>종류마다 다른 서버 규칙(제목, 이름, 마침 글, 비서가 넘길 수 있는지, 그만둔 글)의 표이기도 하다. 한 줄이 한 종류이고 칸은
 * 생성자가 모두 받으므로 종류를 더하면서 칸을 빠뜨리면 컴파일되지 않는다. 다른 클래스는 종류별 글이나 이름을 따로 갖지 않고 여기서 읽는다. 결제 승인의 안전
 * 규칙은 이 표가 아니라 결제 쪽({@code connector.approval} 의 {@code PaymentBundleHandoffs})이 갖는다.
 *
 * <p>어휘는 {@code browser/docs/adr/ADR-20261111-connector-handoff.md} 의 「정한 것」 이 갖는다. 웹의 {@code handoff.ts} 가 같은 목록과 제목을
 * 쓰고, fos-ctx 의 {@code handoff.py} 는 플러그인이 낼 수 있는 단계만 쓴다. 결제와 탭 확인은 금융 승인의 결과 판정이 직접 적는다
 * ({@code docs/adr/ADR-20261113-purchase-checkout.md}). 플러그인 알림으로는 받지 않는다.
 */
public enum HandoffNeed {
    LOGIN("login", true, "로그인 화면이 떴어요",
        "로그인", Place.WITH_SITE,
        "로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.", Tab.NEEDED, Agent.NEVER, Stop.WORK, Left.UNSAID),
    CAPTCHA("captcha", true, "그림 글자 확인이 떴어요",
        "보안 확인", Place.NAME_ONLY,
        "그림 글자 확인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.", Tab.NEEDED, Agent.MAY_HAND, Stop.WORK, Left.NEW_CARD),
    DEVICE_CHECK("device_check", true, "본인 인증이 떴어요",
        "본인 인증", Place.NAME_ONLY,
        "본인 인증을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.", Tab.NEEDED, Agent.MAY_HAND, Stop.WORK, Left.NEW_CARD),
    /** 사이트가 사람인지 의심해 막은 화면이다. 보안문자 그림을 푸는 {@link #CAPTCHA} 와 나눈다. */
    BOT_CHECK("bot_check", true, "사람 확인이 떴어요",
        "사람 확인", Place.NAME_ONLY,
        "사람 확인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.", Tab.NEEDED, Agent.MAY_HAND, Stop.WORK, Left.NEW_CARD),
    /** 플러그인이 기대한 자리나 칸을 찾지 못했거나 기대한 사이트가 아닌 화면이거나, 비서가 진행할 수 없어 넘긴 화면이다. 사람이 할 일을 남기고 카드를 닫을 수 있어 마침 글이 화면을 다시 읽게 한다. */
    UNEXPECTED_PAGE("unexpected_page", true, "화면을 넘겼어요",
        "화면 확인", Place.NAME_ONLY,
        "화면 카드를 마쳤어요. 지금 화면을 다시 읽어 주세요. 사람이 할 일이 그대로 남아 있으면 말로만 알리지 말고 다시 넘기고, 없으면 멈춘 단계부터 이어서 해 주세요.",
        Tab.NEEDED, Agent.MAY_HAND, Stop.WORK, Left.UNSAID),
    /**
     * 사람이 다른 카드로 브라우저를 넘겨받은 동안 중계가 플러그인을 거절했다(ADR-20261111 / connector-handoff). 탭을 만들기 전에 거절됐으면 탭이
     * 없다.
     */
    HUMAN_BROWSER("human_browser", true, "직접 쓰시는 동안 비서가 멈췄어요",
        "직접 쓰는 중", Place.NAME_ONLY,
        "먼저 뜬 카드의 일을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.", Tab.NEEDED, Agent.NEVER, Stop.WORK, Left.UNSAID),
    /**
     * 플러그인 연결 칸(token 같은 비밀값)이 비었거나 서비스가 그 값을 거절해 멈췄다. 탭이 없다. 대화의 연결 카드가 지금 연결 저장 경로로 받는다
     * (docs/features/browser/in-chat-login/design.md 의 「PR5 연결 칸을 대화에서 받기」).
     */
    CONNECTION("connection", true, "서비스 연결이 필요해요",
        "연결", Place.WITH_SITE,
        "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.", Tab.NOT_NEEDED, Agent.NEVER, Stop.WORK, Left.UNSAID),
    /**
     * 본인 정보를 넣고 인증 앱에서 승인하는 간편인증 화면에서 멈췄다. 비서의 카드 요청을 Control Plane 이 판정해 직접 적는다. 대화의 간편인증 카드가 값을 받아
     * 비서가 준비한 창에 넣는다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」). 그 창은 그대로 남고 마침 글은 비서가 지금 화면을 다시 읽게 한다.
     */
    SIMPLE_AUTH("simple_auth", false, "간편인증이 필요해요",
        "간편인증", Place.WITH_SITE,
        "간편인증 화면이 바뀌었거나 사용자가 승인을 마쳤다고 했어요. 끝난 것은 아닐 수 있어요. 지금 화면을 다시 읽고, 아직 승인을 기다리는 화면이면 인증을 새로 요청하지 말고 browser_handoff 에 type identity 로 다시 부탁해 주세요. 인증 완료나 확인 단추가 있으면 직접 눌러 마친 뒤 멈춘 단계부터 이어서 해 주세요.",
        Tab.NOT_NEEDED, Agent.NEVER, Stop.WORK, Left.UNSAID),
    /**
     * 주문서까지 채웠고 최종 금액이 승인한 예상 합계 안이다. 결제는 사람이 한다(ADR-20261113 / purchase-checkout). 결제한 뒤 탭을 닫아도 주문 확인을
     * 이어 간다.
     */
    PAYMENT("payment", false, "결제 차례예요",
        "결제", Place.NAME_ONLY,
        "결제를 마쳤어요. 주문을 확인해 주세요.", Tab.NOT_NEEDED, Agent.NEVER, Stop.PAYMENT, Left.UNSAID),
    /** 결제를 제출한 뒤 인증만 사람이 한다. */
    PAYMENT_AUTH("payment_auth", false, "결제 인증 화면이 떴어요",
        "결제 인증", Place.NAME_ONLY,
        "결제 인증을 마쳤어요. 주문을 확인해 주세요.", Tab.NEEDED, Agent.NEVER, Stop.WORK, Left.UNSAID),
    /** 주문서를 채운 결과를 모른다. 다시 보내지 않고 사람이 열린 탭을 본다(spec DECISION33). 탭이 없을 수 있다. */
    TAB_CHECK("tab_check", false, "주문서 결과를 확인하지 못했어요",
        "탭 확인", Place.NAME_ONLY,
        "탭을 확인했어요.", Tab.NOT_NEEDED, Agent.NEVER, Stop.WORK, Left.UNSAID),
    /**
     * 에이전트의 화면 조작이 결제·게시·전송·삭제처럼 사람만 할 단추 앞에서 멈췄다. Control Plane 의 화면 조작 승인 줄에 직접 적는다
     * (docs/features/browser/agent-browser/design.md 의 「PR3 사람 몫 자동 멈춤」). 단추를 누른 뒤 탭을 닫아도 이어 간다.
     */
    HUMAN_STEP("human_step", false, "마지막 단추 앞에서 멈췄어요",
        "마지막 단추", Place.NAME_ONLY,
        "마지막 단추를 직접 눌렀어요. 그다음부터 이어서 해 주세요.", Tab.NOT_NEEDED, Agent.NEVER, Stop.WORK, Left.NEW_CARD);


    /** 멈춘 자리를 한 줄로 적을 때 이름 앞에 사이트나 서비스 이름을 붙이는가. 사이트 이름을 읽는 일이 탭 주소를 볼 수 있어 필요한 종류만 붙인다. */
    public enum Place {
        WITH_SITE,
        NAME_ONLY
    }

    /** 남긴 탭이 닫혔으면 이어 갈 수 없는가. */
    public enum Tab {
        NEEDED,
        NOT_NEEDED
    }

    /** 비서가 사람 몫으로 막힌 화면을 보고 스스로 넘길 수 있는 종류인가. 그 밖은 서버나 플러그인의 판정만 연다. */
    public enum Agent {
        MAY_HAND,
        NEVER
    }

    /**
     * 마친 뒤에도 사람이 할 일이 남았을 때 화면을 넘기는 카드를 새로 띄우라고 적는 종류인가. 결제는 이미 했을 수 있어 새 카드가 두 번 결제하게 할 수 있고, 로그인과 간편인증은 따로 정한
     * 글이 있어 적지 않는다. 화면 확인은 화면을 다시 읽고 남은 일이 있을 때만 다시 넘기라는 글을 따로 두어 적지 않는다.
     */
    private enum Left {
        NEW_CARD,
        UNSAID
    }

    /** 그만뒀을 때 사람과 비서에게 주는 글이다. 결제 카드만 결제하지 않았다는 것을 적는다. */
    private enum Stop {
        PAYMENT("결제는 하지 않고 그만뒀어요.", "사용자가 카드에서 결제하지 않고 이 일을 그만뒀어요."),
        WORK("일은 그만뒀어요.", "사용자가 카드에서 이 일을 그만뒀어요.");


        private final String notice;
        private final String reply;


        Stop(String notice, String reply) {
            this.notice = notice;
            this.reply = reply;
        }
    }


    /** 대화에 멈춘 일이 여럿이어도 그 사이트의 일만 이어 가게 하는 끝 말이다. 웹의 {@code HANDOFF_OTHERS_KEPT} 와 같다. */
    private static final String OTHERS_KEPT = "다른 일은 그대로 두세요.";

    /** 닫힌 카드를 다시 누르라고 안내하지 않게 하는 말이다. 이미 게시했거나 보냈을 수 있어, 모르면 묻게 한다. 구매에서 「새 카드」 는 상품을 다시 고르는 카드라 화면을 넘기는 카드라고 적는다. */
    private static final String CLOSED = "이 카드는 닫혔어요. 이 화면에서 사람이 할 일이 남았으면 지금 화면을 다시 읽고 화면을 넘기는 카드를 새로 띄워 주세요. 이미 했는지 알 수 없으면 먼저 물어봐 주세요.";

    private final String wire;
    private final boolean fromPlugin;
    private final String title;
    private final String label;
    private final Place place;
    private final String done;
    private final Tab tab;
    private final Agent agent;
    private final Stop stop;
    private final Left left;


    HandoffNeed(String wire, boolean fromPlugin, String title, String label, Place place, String done, Tab tab,
        Agent agent, Stop stop, Left left) {
        this.wire = wire;
        this.fromPlugin = fromPlugin;
        this.title = title;
        this.label = label;
        this.place = place;
        this.done = done;
        this.tab = tab;
        this.agent = agent;
        this.stop = stop;
        this.left = left;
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


    /** 띠의 일 이름과 멈춘 자리에 쓰는 짧은 이름이다. */
    public String label() {
        return label;
    }


    /** 멈춘 자리에 사이트나 서비스 이름을 함께 적는 종류인가. */
    public boolean placeNamesSite() {
        return place == Place.WITH_SITE;
    }


    /** 사람이 마쳤다는 글이다. 비서에게 줄 때는 {@link #doneText} 나 {@link #doneFor} 를 쓴다. */
    public String done() {
        return done;
    }


    /**
     * 사람이 마친 뒤 비서에게 주는 글이다. 하위 작업은 자기 일 하나만 하므로 이 글만 받는다.
     *
     * @param outsidePayment 결제 화면이 아닌 것을 서버가 확인하고 띄운 카드인가({@code ConnectorAction.handedOutsidePayment}). 거짓이면 카드를 새로 띄우라고 적지 않는다
     */
    public String doneText(boolean outsidePayment) {
        return left == Left.NEW_CARD && outsidePayment ? done + " " + CLOSED : done;
    }


    /**
     * 대화의 비서에게 주는 마침 글이다. 대화에는 멈춘 일이 여럿일 수 있어 사이트 이름을 앞에 두고 다른 일은 두라는 말로 끝낸다. 사이트 이름을 모르면 이름 없이 준다.
     *
     * @param outsidePayment {@link #doneText} 와 같다
     */
    public String doneFor(String site, boolean outsidePayment) {
        String text = doneText(outsidePayment) + " " + OTHERS_KEPT;
        return site == null || site.isBlank() ? text : "[" + site + "] " + text;
    }


    /** 이어 가려면 남긴 탭이 열려 있어야 하는 종류인가. */
    public boolean needsTab() {
        return tab == Tab.NEEDED;
    }


    /** 비서가 막힌 화면을 넘길 때 고를 수 있는 종류인가. */
    public boolean agentMayHand() {
        return agent == Agent.MAY_HAND;
    }


    /** 플러그인 알림이 탭 없이 와도 되는 종류인가. 사람이 브라우저를 쥐어 탭을 만들기 전에 거절됐거나, 탭이 없는 서비스 연결이다. */
    public boolean noticeMayOmitTab() {
        return this == HUMAN_BROWSER || this == CONNECTION;
    }


    /** 플러그인 알림이 탭을 담아도 되는 종류인가. 서비스 연결은 남길 탭이 없다. */
    public boolean noticeMayCarryTab() {
        return this != CONNECTION;
    }


    /** 그만둔 뒤 대화에 남는 알림 줄의 글이다. 부르는 쪽이 앞에 사이트 이름을 붙인다. */
    public String stoppedNotice() {
        return stop.notice;
    }


    /** 그만둔 뒤 마무리 답을 쓰는 비서에게 주는 글이다. */
    public String stoppedReply() {
        return stop.reply;
    }


    /** 플러그인 결과나 fos-ctx 알림이 낸 낱말이다. 모르는 낱말이거나 결과 판정만 적는 단계면 비어 있다. */
    public static Optional<HandoffNeed> fromWire(String value) {
        return Arrays.stream(values()).filter(need -> need.fromPlugin && need.wire.equals(value)).findFirst();
    }
}
