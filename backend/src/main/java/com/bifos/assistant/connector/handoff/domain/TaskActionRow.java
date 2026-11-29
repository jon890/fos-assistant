package com.bifos.assistant.connector.handoff.domain;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import java.time.Instant;
import java.util.UUID;

/**
 * 맡긴 일 카드가 읽는 판정 줄 한 줄이다. 넘기기나 승인이 있었던 줄만 읽고, 본문 칸은 읽지 않는다.
 *
 * @param status 승인 줄의 상태. 승인 줄이 아니면 null
 * @param need 넘기기 단계. 넘기지 않은 줄이면 null
 * @param closedAt 넘기기를 닫은 시각. 열려 있으면 null
 * @param outcome 넘기기를 닫은 까닭. 열려 있거나 까닭을 적기 전에 닫았으면 null
 */
public record TaskActionRow(
    UUID publicId, Long originExecutionId, ActionStatus status, HandoffNeed need, Instant closedAt, HandoffOutcome outcome) {

    public boolean handoff() {
        return need != null;
    }


    public boolean openHandoff() {
        return need != null && closedAt == null;
    }


    public boolean approval() {
        return status != null;
    }
}
