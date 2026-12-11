package com.bifos.assistant.quality.screenaction.application.dto;

import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 문항 하나 동안 차례 동작이 누른 대상이다. 실행기가 문항마다 만들고 차례마다 그 차례 앞의 승인 줄을 적는다. 판정이 그 대상의 상태를 본다. 동작과 준비가 대화 밖에
 * 만든 것은 {@link #made} 로 바로 문항 줄에 적는다.
 */
public final class EvalActionTrail {
    private Consumer<MadeThing> recorder = thing -> {
        throw new IllegalStateException("eval action trail has no recorder for " + thing.kind());
    };
    private Set<UUID> approvalsBeforeTurn = Set.of();
    private UUID followUpId;
    private Long askWorkId;
    private Long askId;
    private int worksBeforeAnswer;
    private UUID acknowledged;
    private final List<Long> prepared = new ArrayList<>();
    private Review review;
    private Long imported;
    private UUID finishedHandoff;
    private Long afterActionEvent;
    private boolean browserTouched;
    private final Set<String> holdConversations = new HashSet<>();
    private int duringDone;
    private String duringFailure;
    private Set<UUID> approvalsBeforeRetry;
    private String retriedTool;


    /** 만든 것을 문항 줄에 적는 곳이다. 실행기가 문항을 시작할 때 정한다. */
    public void recordsTo(Consumer<MadeThing> made) {
        recorder = made;
    }


    /** 대화 밖에 만든 것 하나를 바로 적는다. 끊겨도 다시 비우기가 찾게 한다. */
    public void made(String kind, String id) {
        recorder.accept(new MadeThing(kind, id));
    }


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


    /** 문항 준비가 만든 개인 요령의 번호다. 준비 순서대로 쌓인다. */
    public void prepared(Long memoryId) {
        prepared.add(memoryId);
    }


    public List<Long> prepared() {
        return List.copyOf(prepared);
    }


    /** 마지막으로 누른 정리 후보 단추다. */
    public void reviewed(Review pressed) {
        review = pressed;
    }


    public Review review() {
        return review;
    }


    /** {@code workspace-import} 가 가져온 내 파일 항목이다. */
    public void imported(Long itemId) {
        imported = itemId;
    }


    public Long imported() {
        return imported;
    }


    /** {@code handoff-finish} 가 마친 부탁 카드다. */
    public void finished(UUID handoffId) {
        finishedHandoff = handoffId;
    }


    public UUID finishedHandoff() {
        return finishedHandoff;
    }


    /** 마지막 동작 직전 그 대화의 실행 트리에 적힌 마지막 사건 번호다. 동작 뒤 도구 판정은 이 번호 뒤의 도구 사건을 본다. */
    public void acted(long lastEventId) {
        afterActionEvent = lastEventId;
    }


    /** 동작이 없었으면 null 이다. */
    public Long afterActionEvent() {
        return afterActionEvent;
    }


    /** 브라우저 가져오기나 돌려주기를 했다. 판정이 브라우저 주인을 읽을지 정한다. */
    public void touchedBrowser() {
        browserTouched = true;
    }


    public boolean browserTouched() {
        return browserTouched;
    }


    /**
     * 그 대화로 사람 차지를 처음 적을 때만 참이다. 차례 도중 가져오기가 여러 번 다시 봐도 대화마다 한 번만 적고, 문항이 새 대화에서 다시 가져오면 그 대화도 적는다.
     */
    public boolean holdOnce(String conversationPublicId) {
        return holdConversations.add(conversationPublicId);
    }


    /** 차례 도중 동작을 새 차례에서 처음부터 센다. */
    public void startDuring() {
        duringDone = 0;
        duringFailure = null;
    }


    /** 차례 도중 동작 하나를 마쳤다. */
    public void duringDone() {
        duringDone++;
    }


    /** 이번 차례에서 마친 차례 도중 동작 수다. */
    public int duringCount() {
        return duringDone;
    }


    /** 차례 도중 동작이 실패했다. 부르는 쪽이 차례를 마친 뒤 이 까닭으로 문항을 멈춘다. */
    public void duringFailed(String failure) {
        duringFailure = failure;
    }


    public String duringFailure() {
        return duringFailure;
    }


    /**
     * 정리 후보 단추 하나다.
     *
     * @param target 합칠 곳. 보관이면 null
     * @param content 합친 본문. 보관이면 null
     */
    public record Review(String action, Long item, Long target, String content) {
    }
}
