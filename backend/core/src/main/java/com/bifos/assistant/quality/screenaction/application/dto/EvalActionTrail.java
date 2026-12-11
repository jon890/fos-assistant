package com.bifos.assistant.quality.screenaction.application.dto;

import java.util.Set;
import java.util.UUID;

/** 문항 하나 동안 차례 동작이 누른 대상이다. 실행기가 문항마다 만들고 차례마다 그 차례 앞의 승인 줄을 적는다. 판정이 그 대상의 상태를 본다. */
public final class EvalActionTrail {
    private Set<UUID> approvalsBeforeTurn = Set.of();
    private UUID followUpId;
    private Long askWorkId;
    private Long askId;
    private int worksBeforeAnswer;
    private UUID acknowledged;
    private Set<UUID> approvalsBeforeRetry;
    private String retriedTool;


    /** 이 차례가 띄우기 전부터 있던 승인 줄이다. {@code approval-unexecuted} 는 이 줄들을 고르지 않는다. */
    public void beforeTurn(Set<UUID> approvals) {
        approvalsBeforeTurn = Set.copyOf(approvals);
    }


    public Set<UUID> approvalsBeforeTurn() {
        return approvalsBeforeTurn;
    }


    /** 마지막으로 누른 할 일 확인 카드다. */
    public void pressed(UUID id) {
        followUpId = id;
    }


    public UUID followUpId() {
        return followUpId;
    }


    /** 답한 질문 카드와, 답하기 전 그 대화의 맡긴 일 수다. */
    public void answered(Long workId, Long id, int works) {
        askWorkId = workId;
        askId = id;
        worksBeforeAnswer = works;
    }


    public Long askWorkId() {
        return askWorkId;
    }


    public Long askId() {
        return askId;
    }


    public int worksBeforeAnswer() {
        return worksBeforeAnswer;
    }


    /**
     * {@code approval-retry} 가 다시 시도하기 전에 그 대화에 있던 승인 줄과 다시 시도한 줄의 도구다. 다시 시도하지 않았으면 둘 다 null 이다.
     */
    public void retried(Set<UUID> approvals, String tool) {
        approvalsBeforeRetry = Set.copyOf(approvals);
        retriedTool = tool;
    }


    public Set<UUID> approvalsBeforeRetry() {
        return approvalsBeforeRetry;
    }


    public String retriedTool() {
        return retriedTool;
    }


    /** {@code approval-close} 나 {@code approval-retry} 가 확인한 승인 줄이다. */
    public void acknowledged(UUID id) {
        acknowledged = id;
    }


    public UUID acknowledged() {
        return acknowledged;
    }
}
