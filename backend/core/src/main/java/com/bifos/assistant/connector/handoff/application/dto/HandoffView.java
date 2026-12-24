package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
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
 * @param siteName Control Plane 이 낸 넘기기의 사이트 이름. 사이트 연결 인자나 남긴 탭의 지금 주소로 정한다. 플러그인의 넘기기와 정하지 못한 넘기기는 null
 * 이고 웹이 {@code connectorTitle} 을 쓴다(handoff-screen 설계 DECISION6). {@link #SITE_NAME_MAX} 자를 넘으면 앞쪽만 남긴다
 * @param reopened 만료된 결제 인증 화면 대신 새로 띄운 화면인가. {@code note} 는 확인 안내가 쓰므로 따로 알린다(payment-handoff 스펙 DECISION25)
 * @param reopen 시간이 지나 닫힌 로그인 카드의 다시 열기 상태. 다시 열 수 없는 카드와 열린 카드는 null 이다
 */
public record HandoffView(
    UUID handoffId, String connectorId, String connectorTitle, HandoffNeed need, String tab, Instant createdAt,
    Long finalAmountKrw, Long expectedTotalKrw, Long originExecutionId, String note, String guide, String siteName,
    String closedReason, UUID replacementId, boolean reopened, LoginReopen reopen) {

    public HandoffView(UUID handoffId, String connectorId, String connectorTitle, HandoffNeed need, String tab, Instant createdAt,
        Long finalAmountKrw, Long expectedTotalKrw, Long originExecutionId, String note, String guide, String siteName) {
        this(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            siteName, null, null, false, null);
    }


    /** 사이트 이름의 최대 글자 수다. 계약 {@code HandoffView.siteName} 의 {@code maxLength} 와 웹 {@code safeHandoff} 가 같은 값을 쓴다. */
    public static final int SITE_NAME_MAX = 100;


    public HandoffView {
        if (siteName != null && siteName.codePointCount(0, siteName.length()) > SITE_NAME_MAX) {
            siteName = siteName.substring(0, siteName.offsetByCodePoints(0, SITE_NAME_MAX));
        }
    }


    /** 탭 번호를 비운 값이다. 웹은 탭 번호 없이 지금 화면을 연다. */
    public HandoffView withoutTab() {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, null, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            siteName, closedReason, replacementId, reopened, reopen);
    }


    /** 만료된 결제 인증 화면 대신 새로 띄운 화면이라고 표시한 값이다. */
    public HandoffView asReopened() {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            siteName, closedReason, replacementId, true, reopen);
    }


    /** 사이트 이름을 채운 값이다. */
    public HandoffView withSiteName(String name) {
        return new HandoffView(handoffId, connectorId, connectorTitle, need, tab, createdAt, finalAmountKrw, expectedTotalKrw, originExecutionId, note, guide,
            name, closedReason, replacementId, reopened, reopen);
    }
}
