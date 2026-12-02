package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import java.time.Instant;
import java.util.UUID;

/**
 * 대화의 화면 넘기기 카드 하나다. 카드는 이 값으로만 그린다. 모델이 쓴 글은 {@code note} 하나뿐이고 화면이 글로만 보인다.
 *
 * @param handoffId 그 호출의 판정 줄의 공개 번호
 * @param connectorTitle 카탈로그의 플러그인 이름. 읽지 못하면 플러그인 번호
 * @param tab 플러그인이 남긴 「내 브라우저」 탭의 CDP target id. 응답을 잃은 탭 확인이면 null
 * @param finalAmountKrw 결제 넘기기({@code PAYMENT})에서 확인한 최종 결제 금액. 다른 단계면 null
 * @param originExecutionId 그 넘기기를 띄운 실행 트리의 루트 번호. 카드가 달릴 답의 실행 번호다. 실행을 찾지 못하면 그 넘기기를 띄운 실행 번호다
 * @param expectedTotalKrw 결제 넘기기에서 승인한 예상 합계. 다른 단계면 null
 * @param note 카드에 보일 한 줄. 비서가 멈춘 단계를 쓴 글이나 Control Plane 이 정한 확인 안내다(purchase-flow 설계 「PR1 구매 탭 허락」). 없으면 null
 */
public record HandoffView(
    UUID handoffId, String connectorId, String connectorTitle, HandoffNeed need, String tab, Instant createdAt,
    Long finalAmountKrw, Long expectedTotalKrw, Long originExecutionId, String note) {
}
