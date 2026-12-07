package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import java.time.Instant;
import java.util.UUID;

/**
 * 카드에 묶인 판정 줄 하나다. 작업 보드가 카드의 단계 목록과 카드 안의 실행하지 못한 승인을 읽는다(docs/features/agent/work-tree/design.md 의 「단계 목록」,
 * 「맡긴 일 카드 안의 실행하지 못한 승인」). 카드 응답의 {@code approvalIds} 는 거절된 줄을 그만둔 카드에만 담아, 묶임은 이 줄로 본다.
 *
 * @param subtaskId 그 줄을 낸 하위 작업. 맡긴 일 카드거나 찾지 못했으면 null
 * @param status 승인 줄의 상태. 넘기기만 있는 줄이면 null
 * @param need 넘기기의 단계. 넘기지 않은 줄이면 null
 * @param handoffClosedAt 넘기기를 닫은 시각. 열려 있으면 null
 * @param errorCode 시스템이 거절한 줄의 까닭
 * @param acknowledgedAt 주인이 결과 모름이나 실행하지 못한 줄을 확인한 시각
 * @param at 줄이 마지막으로 바뀐 시각. 넘기기 시각, 결정 시각, 실행 시각 가운데 가장 늦은 것이고 모두 없으면 null
 */
public record TaskCardRow(
    UUID publicId,
    Long subtaskId,
    ActionStatus status,
    HandoffNeed need,
    Instant handoffClosedAt,
    String errorCode,
    Instant acknowledgedAt,
    Instant at) {

    /** 사람이 아직 확인하지 않은 실행하지 못한 승인인가. */
    public boolean pendingRefusal() {
        return ConnectorAction.unexecuted(status, errorCode) && acknowledgedAt == null;
    }
}
