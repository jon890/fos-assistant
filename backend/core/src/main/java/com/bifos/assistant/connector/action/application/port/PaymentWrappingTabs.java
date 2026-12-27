package com.bifos.assistant.connector.action.application.port;

import java.util.Set;

/**
 * 결제 뒤 정리 중인 결제 묶음이 넘겼던 탭을 묻는 포트다. 구현은 {@code connector.payment} 가 갖는다.
 *
 * <p>정리 중에도 승인 줄은 인증 기다림으로 남아 그 탭을 사람 탭으로 지킨다. 그 범위의 서버 확정 판단과 비서의 팝업 정리만은 그 탭을 읽고 조작해야 하므로, 탭 보호
 * 판정이 이 포트로 그 탭을 구매 넘김 범위의 탭으로 낮춘다(docs/features/connectors/payment-handoff/design.md 의 「확정 단추(REQ5)와 팝업(REQ6)」).
 */
public interface PaymentWrappingTabs {

    /** 그 사용자의 그 범위(대화와 하위 작업)에서 결제 뒤 정리 중인 묶음의 넘긴 탭이다. 범위가 비었으면 빈 집합이다. */
    Set<String> wrappingTabs(long userId, Long conversationId, Long subtaskId);


    /**
     * 카드가 열려 있어도 비서에게 탭을 지키지 않을 넘기기 줄의 번호다. 만료를 확인한 뒤 비서가 그 범위의 결제를 확인하는 차례이고, 비서가 넘긴 화면을 떠나 다른 주소를 열었고, 사람이 그 카드의
     * 화면을 보고 있지 않은 줄만 담는다. 같은 탭을 지키는 다른 줄은 담지 않는다.
     */
    Set<Long> leftHandoffs(long userId, Long conversationId, Long subtaskId);
}
