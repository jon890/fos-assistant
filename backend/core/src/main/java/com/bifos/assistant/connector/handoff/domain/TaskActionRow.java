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
 * @param connectorId 그 호출의 플러그인
 * @param need 넘기기 단계. 넘기지 않은 줄이면 null
 * @param handoffAt 넘기기를 적은 시각. 넘기지 않은 줄이면 null
 * @param closedAt 넘기기를 닫은 시각. 열려 있으면 null
 * @param outcome 넘기기를 닫은 까닭. 열려 있거나 까닭을 적기 전에 닫았으면 null
 * @param errorCode 시스템이 거절한 승인 줄의 까닭. 그만두기가 거절했는지 본다
 * @param acknowledgedAt 결과를 모르는 승인 줄을 주인이 확인한 시각. 확인한 줄은 카드에 그리지 않고 확인 필요로 세지 않는다
 * @param executedAt 승인한 실행이 끝난 시각. 실행하지 않았으면 null. 완료한 일이 카드의 끝난 시각을 정할 때 읽는다
 * @param decidedAt 승인 줄을 승인하거나 거절한 시각. 그만두기가 거절한 시각도 여기 적힌다. 완료한 일이 카드의 끝난 시각을 정할 때 읽는다
 * @param paymentRootId 결제 묶음에 든 줄이면 묶음 첫 줄 번호. 카드가 할 일로 내린 결제를 볼 때 읽는다
 */
public record TaskActionRow(
    UUID publicId, Long originExecutionId, String connectorId, ActionStatus status, HandoffNeed need, Instant handoffAt,
    Instant closedAt, HandoffOutcome outcome, String errorCode, Instant acknowledgedAt, Instant executedAt,
    Instant decidedAt, UUID loginReplacementId, Long paymentRootId) {

    public TaskActionRow(UUID publicId, Long originExecutionId, String connectorId, ActionStatus status, HandoffNeed need, Instant handoffAt,
        Instant closedAt, HandoffOutcome outcome, String errorCode, Instant acknowledgedAt, Instant executedAt, Instant decidedAt,
        UUID loginReplacementId) {
        this(publicId, originExecutionId, connectorId, status, need, handoffAt, closedAt, outcome, errorCode, acknowledgedAt, executedAt, decidedAt,
            loginReplacementId, null);
    }


    public TaskActionRow(UUID publicId, Long originExecutionId, String connectorId, ActionStatus status, HandoffNeed need, Instant handoffAt,
        Instant closedAt, HandoffOutcome outcome, String errorCode, Instant acknowledgedAt, Instant executedAt, Instant decidedAt) {
        this(publicId, originExecutionId, connectorId, status, need, handoffAt, closedAt, outcome, errorCode, acknowledgedAt, executedAt, decidedAt, null, null);
    }


    public boolean handoff() {
        return need != null;
    }


    public boolean openHandoff() {
        return need != null && closedAt == null;
    }


    public boolean approval() {
        return status != null;
    }


    /** 화면이 승인 카드로 보이는 승인 줄인가. 카드 안에 그리고 「맡긴 일 N건」 에서 따로 세지 않는다. */
    public boolean shownApproval() {
        return status == ActionStatus.PENDING || status == ActionStatus.EXECUTING || status == ActionStatus.WAITING
            || unacknowledgedUnknown();
    }


    /** 사람이 해야 할 일이 남았는가. 열린 넘기기, 기다리는 승인, 아직 확인하지 않은 결과를 모르는 승인이다. */
    public boolean needsAction() {
        return (openHandoff() && status != ActionStatus.EXECUTING) || status == ActionStatus.PENDING || unacknowledgedUnknown();
    }


    private boolean unacknowledgedUnknown() {
        return status == ActionStatus.UNKNOWN && acknowledgedAt == null;
    }


    /**
     * 이 줄이 사람 차례가 된 시각이다. 단계가 있는 넘기기(로그인, 내 브라우저, 결제 넘기기 등)만 넘긴 시각을 내고, 그 밖은 null 이다. 일 카드가 아닌 맡긴 일 카드를 맨 아래로
     * 옮길 기준 시각에 쓴다(docs/features/agent/work-in-view/design.md 의 "인터페이스와 데이터").
     */
    public Instant humanAt() {
        return need != null ? handoffAt : null;
    }


    /** 같은 플러그인의 다른 호출이 닫은 넘기기인가. 그 호출의 turn 이 이 넘기기의 카드에 묶일 수 있다. */
    public boolean closedByCall() {
        return outcome == HandoffOutcome.PLUGIN_SUCCEEDED || (outcome == HandoffOutcome.SUPERSEDED && loginReplacementId == null);
    }
}
