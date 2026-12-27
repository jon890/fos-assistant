package com.bifos.assistant.task.infra.projection;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import java.time.Instant;
import java.util.UUID;

/**
 * 브리핑이 멈춘 일을 모으려고 읽는 판정 줄 하나다. 본문 칸은 읽지 않는다.
 *
 * @param status 승인 줄의 상태. 승인 줄이 아니면 null
 * @param need 넘기기의 단계. 넘기기가 없으면 null
 * @param acknowledgedAt 결과를 모르는 승인 줄을 주인이 확인한 시각
 * @param decidedAt 사람이 답했거나 만료한 시각
 * @param handoffOutcome 넘기기를 닫은 까닭. 열렸거나 넘기기가 없으면 null 이다. 만료된 로그인을 가리고, 브리핑이 뺀 까닭을 로그에 남길 때 쓴다
 */
public record StopActionRow(UUID publicId, Long conversationId, Long originExecutionId, String connectorId, ActionStatus status,
    HandoffNeed need, Instant handoffAt, Instant handoffClosedAt, Instant acknowledgedAt, Instant createdAt, Instant decidedAt,
    HandoffOutcome handoffOutcome) {

    public boolean openHandoff() {
        return need != null && handoffClosedAt == null;
    }


    /** 사람이 로그인하지 않아 시간이 지나 닫힌 로그인 카드다. */
    public boolean expiredLogin() {
        return need == HandoffNeed.LOGIN && handoffOutcome == HandoffOutcome.LOGIN_EXPIRED;
    }


    /** 사람을 기다리는 줄이다. 닫히지 않은 넘기기, 시간이 지나 닫힌 로그인 카드, 답을 기다리거나 주인이 확인하지 않은 결과를 모르는 승인, 만료 승인이다. */
    public boolean stop() {
        return openHandoff() || expiredLogin() || status == ActionStatus.EXPIRED || (ActionStatus.AWAITING_ANSWER.contains(status) && acknowledgedAt == null);
    }


    public boolean expired() {
        return !openHandoff() && status == ActionStatus.EXPIRED;
    }


    /** 넘기기는 넘기기를 적은 시각, 승인은 줄을 만든 시각이다. */
    public Instant stoppedAt() {
        return (openHandoff() || expiredLogin()) && handoffAt != null ? handoffAt : createdAt;
    }
}
