package com.bifos.assistant.connector.handoff.domain;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import java.time.Instant;

/**
 * 다른 대화에서 사람을 기다리는 판정 줄 하나의 셈에 쓰는 칸이다. 본문 칸은 읽지 않는다.
 *
 * @param status 승인 줄의 상태. 승인 줄이 아니면 null
 * @param need 넘기기의 단계. 넘기기가 없으면 null
 * @param handoffClosedAt 넘기기를 닫은 시각. 열린 넘기기면 null
 * @param acknowledgedAt 결과를 모르는 승인 줄을 주인이 확인한 시각. 확인하지 않았으면 null
 */
public record WaitingRow(Long conversationId, ActionStatus status, HandoffNeed need, Instant handoffClosedAt, Instant acknowledgedAt) {

    public boolean openHandoff() {
        return need != null && handoffClosedAt == null;
    }
}
