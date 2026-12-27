package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

/**
 * 대화의 화면 넘기기 카드 하나다. 카드는 이 값으로만 그린다. 모델이 쓴 글은 {@code note} 와 {@code guide} 뿐이고 화면이 글로만 보인다.
 *
 * @param handoffId 그 호출의 판정 줄의 공개 번호
 * @param connectorTitle 카탈로그의 플러그인 이름. 읽지 못하면 플러그인 번호
 * @param tab 플러그인이 남긴 「내 브라우저」 탭의 CDP target id. 응답을 잃은 탭 확인이거나 Control Plane 이 낸 넘기기면 응답에서 null
 * @param finalAmountKrw 결제 넘기기({@code PAYMENT})에서 확인한 최종 결제 금액. 다른 단계면 null
 * @param originExecutionId 그 넘기기를 띄운 실행 트리의 루트 번호. 카드가 달릴 답의 실행 번호다. 실행을 찾지 못하면 그 넘기기를 띄운 실행 번호다
 * @param expectedTotalKrw 결제 넘기기에서 승인한 예상 합계. 다른 단계면 null
 * @param note 카드에 보일 한 줄. 비서가 멈춘 단계를 쓴 글이나 Control Plane 이 정한 확인 안내다(purchase-flow 설계 「PR1 구매 탭 허락」). 없으면 null
 * @param guide 넘겨받은 화면의 한 줄에 보일 비서 글. 비서가 로그인 알림에 쓴 글을 40자로 자른 것이다. 카드 제목에는 쓰지 않는다(handoff-screen 설계 「서버의
 * 비서 글(3번)」). 없거나 풀지 못하면 null
 * @param siteName Control Plane 이 낸 넘기기의 사이트 이름. 이름표가 있으면 그 이름이고, 없으면 등록 도메인이다. 플러그인의 넘기기와 정하지 못한 넘기기는 null
 * 이고 웹이 {@code connectorTitle} 을 쓴다(handoff-screen 설계 DECISION6). {@link #SITE_NAME_MAX} 자를 넘으면 앞쪽만 남긴다
 * @param reopened 만료된 결제 화면 대신 새로 띄운 화면인가. {@code note} 는 확인 안내나 닫은 결제의 글이 쓰므로 따로 알린다(payment-handoff 스펙 DECISION25)
 * @param reopen 시간이 지나 닫힌 로그인 카드의 다시 열기 상태. 다시 열 수 없는 카드와 열린 카드는 null 이다
 * @param publicSiteName 확인한 공개 이름이다. {@code siteName} 과 같거나 없으면 null 이라 응답에서 빠지고, 지금 웹은 그리지 않는다
 * @param authUnconfirmed 넘긴 화면의 사이트에 앞서 보낸 간편인증 요청이 갔는지 모르는가. 웹이 휴대폰을 먼저 확인하라는 안내를 {@code note} 와 따로 보인다. 자기 카드가 따로 있는
 * 로그인, 연결, 간편인증 넘기기에는 붙이지 않는다
 * @param showtime 비서가 보낸 예매 결제에서 사람이 승인한 회차의 상품 이름, 극장, 날짜, 시각, 상영관이다. 이름은 승인 카드에 보인 글이고, 회차 글에 이미 있으면 한 번만 쓴다. 결제를 보내기 전에 넘긴 주문서와 예매가 아닌 넘기기면 null 이라 응답에서 빠진다
 * @param paymentSent 비서가 결제를 이미 보낸 뒤 넘긴 결제 넘기기({@code PAYMENT})인가. 웹이 결제 전 안내 대신 다시 결제하지 말라고 안내한다
 */
public record HandoffView(
    UUID handoffId, String connectorId, String connectorTitle, HandoffNeed need, String tab, Instant createdAt,
    Long finalAmountKrw, Long expectedTotalKrw, Long originExecutionId, String note, String guide, String siteName,
    String closedReason, UUID replacementId, boolean reopened, LoginReopen reopen,
    @JsonInclude(JsonInclude.Include.NON_NULL) String publicSiteName, boolean authUnconfirmed,
    @JsonInclude(JsonInclude.Include.NON_NULL) String showtime, boolean paymentSent) {

    public HandoffView(UUID handoffId, String connectorId, String connectorTitle, HandoffNeed need, String tab, Instant createdAt,
        Long finalAmountKrw, Long expectedTotalKrw, Long originExecutionId, String note, String guide, String siteName) {
        this(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            siteName, null, null, false, null, null, false, null, false);
    }


    /** 사이트 이름의 최대 글자 수다. 계약 {@code HandoffView.siteName} 의 {@code maxLength} 와 웹 {@code safeHandoff} 가 같은 값을 쓴다. */
    public static final int SITE_NAME_MAX = 100;


    public HandoffView {
        if (siteName != null && siteName.codePointCount(0, siteName.length()) > SITE_NAME_MAX) {
            siteName = siteName.substring(0, siteName.offsetByCodePoints(0, SITE_NAME_MAX));
        }
        // 이름표나 등록 도메인과 같은 공개 이름은 응답에서 뺀다
        publicSiteName = LoginCardState.publishedName(publicSiteName, siteName);
    }


    /** 탭 번호를 비운 값이다. 웹은 탭 번호 없이 지금 화면을 연다. */
    public HandoffView withoutTab() {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, null, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            siteName, closedReason, replacementId, reopened, reopen, publicSiteName, authUnconfirmed, showtime, paymentSent);
    }


    /** 만료된 결제 화면 대신 새로 띄운 화면이라고 표시한 값이다. */
    public HandoffView asReopened() {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            siteName, closedReason, replacementId, true, reopen, publicSiteName, authUnconfirmed, showtime, paymentSent);
    }


    /** 사이트 이름을 채운 값이다. 이미 있는 공개 이름은 그대로 둔다. */
    public HandoffView withSiteName(String name) {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            name, closedReason, replacementId, reopened, reopen, publicSiteName, authUnconfirmed, showtime, paymentSent);
    }


    /**
     * 이름표나 등록 도메인과 확인한 공개 이름을 채운 값이다. 공개 이름이 이름표나 등록 도메인과 같으면 칸을 비운다.
     */
    public HandoffView withPublishedName(String label, String shown) {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            label, closedReason, replacementId, reopened, reopen, shown, authUnconfirmed, showtime, paymentSent);
    }


    /** 앞서 보낸 인증 요청이 갔는지 모르는 사이트의 화면이라고 표시한 값이다. */
    public HandoffView asAuthUnconfirmed() {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            siteName, closedReason, replacementId, reopened, reopen, publicSiteName, true, showtime, paymentSent);
    }


    /** 사람이 승인한 회차를 채운 값이다. */
    public HandoffView withShowtime(String approved) {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            siteName, closedReason, replacementId, reopened, reopen, publicSiteName, authUnconfirmed, approved, paymentSent);
    }


    /** 비서가 결제를 이미 보낸 뒤 넘긴 화면이라고 표시한 값이다. */
    public HandoffView asPaymentSent() {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            siteName, closedReason, replacementId, reopened, reopen, publicSiteName, authUnconfirmed, showtime, true);
    }
}
