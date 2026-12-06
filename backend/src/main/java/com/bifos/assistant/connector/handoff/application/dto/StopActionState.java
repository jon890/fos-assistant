package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import java.time.Instant;
import java.util.UUID;

/**
 * 어제 멈춘 일의 승인이나 넘기기 줄 하나의 지금 상태다. [이어 하기] 판정이 읽는다(docs/features/proactive/resume-yesterday/design.md 의
 * 「이어 하기 API(PR2)」). 본문 칸은 담지 않는다.
 *
 * @param status 승인 줄의 상태. 승인 줄이 아니면 null
 * @param need 넘기기 단계. 넘기기가 없으면 null
 * @param handoffClosedAt 넘기기를 닫은 때. 열려 있거나 넘기기가 없으면 null
 * @param handoffOutcome 넘기기를 닫은 까닭. 열려 있거나 넘기기가 없으면 null
 */
public record StopActionState(UUID publicId, Long conversationId, Long originExecutionId, ActionStatus status,
    Instant acknowledgedAt, Instant expiresAt, Instant decidedAt, HandoffNeed need, Instant handoffClosedAt,
    HandoffOutcome handoffOutcome) {

    public static StopActionState of(ConnectorAction action) {
        boolean handoff = action.handoff() != null && action.handoff().need() != null;
        return new StopActionState(action.publicId(), action.conversationId(), action.originExecutionId(), action.status(),
            action.acknowledgedAt(), action.expiresAt(), action.decidedAt(), handoff ? action.handoff().need() : null,
            handoff ? action.handoff().closedAt() : null, handoff ? action.handoff().outcome() : null);
    }
}
