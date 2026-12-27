package com.bifos.assistant.chat.conversation.domain;

import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import java.time.Instant;
import java.util.Objects;

/**
 * turn 이 도는 동안 사용자가 보낸 메시지 하나다(ADR-048). {@link PendingMessages} 가 대화마다 모아 둔다.
 *
 * @param id 대화 안에서 겹치지 않는 번호. 화면이 취소할 때 이 번호로 가리킨다
 * @param messageId 이미 대화에 보인 steer 말풍선의 메시지 번호. 끼워 넣었다가 돌아오거나 되돌린 글이다. 다음 turn 에서 새 사용자
 * 메시지가 되지 않는다. 보통 글은 null 이다(ADR-20261116 / run-steer)
 * @param steering 도는 실행에 끼워 넣기를 기다리는 중이다. 그동안 보내지도 취소하지도 않는다
 * @param replyMessageId 이 글이 가리킨 메시지 번호. 지난 선택 카드에 한 답이면 그 카드가 든 답이다. 아니면 null 이다(open-ask-cards 설계)
 * @param resume 아침 브리핑의 [이어 하기] 로 보낸 글이면 그 브리핑 답과 항목이다. 아니면 null 이다(resume-yesterday 설계)
 * @param judgment 답 중 글의 판단 상태. 판단하지 않은 글은 null 이다(mid-turn-message 설계 「대기 글의 판단 상태」)
 * @param judgedExecutionId 판단 표시를 붙일 때 돌던 turn 의 루트 실행 번호. 판단 결과는 이 turn 에만 반영한다. 판단 상태가 null 인데 이 번호가
 * 있으면 제출하지 않고 멈춘 그 질문의 후속 요청이다
 * @param judgedSince 판단을 시작했거나 멈추는 중으로 바꾼 시각. 판단 차례를 기다리는 글은 null 이다. 멈추지 못한 순수한 중지 글은 끼우는 중과
 * 「나중에」 에서도 이 값을 남긴다({@link #failedStopOf})
 * @param beforeRun 글을 받을 때 루트 run 이 없어 자동으로 끼워 넣지 않는다
 * @param directQuestion 앞 질문을 사용자가 직접 썼다. 카드나 인용 글을 후속 요청의 지시로 넘기지 않는다.
 * @param planEdit 이 글을 보낼 때 실행 입력에 붙일, 고칠 계획과 고르던 조건이다
 * @param source 이 글을 누가 만들었는가. 단추가 만든 글이면 저장한 질문 행의 조각에 그 표시를 남긴다
 * @param originExecutionId 카드 글이면 그 카드를 띄운 실행이다. 모르거나 카드 글이 아니면 null 이다
 * @param evaluation 품질 평가가 넣었거나 평가 실행의 카드에서 이어진 글이다
 * @param followed 이미 시작한 일을 잇는 글인지와 서버가 넣은 글인지
 */
public record PendingMessage(
    Long id, String content, Instant createdAt, Long messageId, boolean steering, Long replyMessageId, ResumeRef resume,
    PendingJudgment judgment, Long judgedExecutionId, Instant judgedSince, PlanEdit planEdit, boolean beforeRun, boolean directQuestion,
    TextSource source, Long originExecutionId, boolean evaluation, Followed followed) {

    public PendingMessage {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(followed, "followed");
        planEdit = planEdit == null ? PlanEdit.NONE : planEdit;
    }


    public PendingMessage(
        Long id, String content, Instant createdAt, Long messageId, boolean steering, Long replyMessageId, ResumeRef resume,
        PlanEdit planEdit) {
        this(id, content, createdAt, messageId, steering, replyMessageId, resume, null, null, null, planEdit, false, false, TextSource.PERSON, null, false, Followed.NONE);
    }


    public PendingMessage(
        Long id, String content, Instant createdAt, Long messageId, boolean steering, Long replyMessageId, ResumeRef resume) {
        this(id, content, createdAt, messageId, steering, replyMessageId, resume, PlanEdit.NONE);
    }


    public PendingMessage(Long id, String content, Instant createdAt, Long messageId, boolean steering, Long replyMessageId) {
        this(id, content, createdAt, messageId, steering, replyMessageId, null);
    }


    public PendingMessage(Long id, String content, Instant createdAt, Long messageId, boolean steering) {
        this(id, content, createdAt, messageId, steering, null, null);
    }


    public PendingMessage(Long id, String content, Instant createdAt) {
        this(id, content, createdAt, null, false, null, null);
    }


    /** 말풍선이 이미 있는 글이다. */
    public boolean carried() {
        return messageId != null;
    }


    public PendingMessage withSteering(boolean value) {
        return new PendingMessage(id, content, createdAt, messageId, value, replyMessageId, resume, judgment, judgedExecutionId, judgedSince,
            planEdit, beforeRun, directQuestion, source, originExecutionId, evaluation, followed);
    }


    /** 글을 누가 만들었는지와, 카드 글이면 그 카드를 띄운 실행을 표시한다. */
    public PendingMessage withSource(TextSource value, Long origin) {
        return new PendingMessage(id, content, createdAt, messageId, steering, replyMessageId, resume, judgment, judgedExecutionId, judgedSince,
            planEdit, beforeRun, directQuestion, value, origin, evaluation, followed);
    }


    /** 품질 평가의 글로 표시한다. */
    public PendingMessage asEvaluation() {
        return new PendingMessage(id, content, createdAt, messageId, steering, replyMessageId, resume, judgment, judgedExecutionId, judgedSince,
            planEdit, beforeRun, directQuestion, source, originExecutionId, true, followed);
    }


    public PendingMessage withFollowed(Followed value) {
        return new PendingMessage(id, content, createdAt, messageId, steering, replyMessageId, resume, judgment, judgedExecutionId, judgedSince,
            planEdit, beforeRun, directQuestion, source, originExecutionId, evaluation, value);
    }


    /** 판단 상태와 그 turn, 시각을 바꾼다. 상태가 null 이면 판단하지 않은 보통 글로 되돌린다. */
    public PendingMessage withJudgment(PendingJudgment value, Long executionId, Instant since) {
        return withJudgment(value, executionId, since, beforeRun);
    }


    public PendingMessage withJudgment(PendingJudgment value, Long executionId, Instant since, boolean receivedBeforeRun) {
        return new PendingMessage(id, content, createdAt, messageId, steering, replyMessageId, resume, value, executionId, since, planEdit,
            value == PendingJudgment.JUDGING && receivedBeforeRun, value == PendingJudgment.SEND_FIRST && directQuestion, source, originExecutionId, evaluation, followed);
    }


    /** 이번 글에 후속 요청이 있을 때만 멈추는 질문의 출처를 남긴다. */
    public PendingMessage stoppingThenSend(Long executionId, Instant since, boolean direct) {
        return new PendingMessage(id, content, createdAt, messageId, steering, replyMessageId, resume,
            PendingJudgment.STOPPING_THEN_SEND, executionId, since, planEdit, false, direct, source, originExecutionId, evaluation, followed);
    }


    /** 판단하는 동안만 들고 다닐 앞 질문의 출처를 적는다. 차례가 닫히면 출처를 알 수 없어 판단을 시작할 때 읽어 둔다. */
    public PendingMessage withDirectQuestion(boolean direct) {
        return new PendingMessage(id, content, createdAt, messageId, steering, replyMessageId, resume, judgment, judgedExecutionId, judgedSince,
            planEdit, beforeRun, direct, source, originExecutionId, evaluation, followed);
    }


    /** 보통 글로 두되, 보낼 때 앞에 붙일 제출하지 않은 질문을 남긴다. */
    public PendingMessage keepingStoppedQuestion(Long executionId, boolean direct) {
        return new PendingMessage(id, content, createdAt, messageId, steering, replyMessageId, resume, null, executionId, null, planEdit,
            false, direct, source, originExecutionId, evaluation, followed);
    }


    /** 이 글을 보낼 때 제출하지 않고 멈춘 앞 질문을 찾아 붙일 수 있다. 정말 제출하지 않았는지는 그 실행을 읽어 정한다. */
    public boolean followsStoppedQuestion() {
        return judgedExecutionId != null && (judgment == null || judgment == PendingJudgment.SEND_FIRST);
    }


    /** 서버가 열린 질문 카드의 답으로 확인한 글이면 그 카드가 든 답이다. 그런 글은 대기 줄에 넣을 때 그 답을 가리키게 한다. 아니면 null 이다. */
    public Long askMessageId() {
        return followed.executionId() == null || followed.serverAdded() ? null : replyMessageId;
    }


    /** 이 글로 도는 답을 멈추는 중이다. */
    public boolean stopping() {
        return judgment == PendingJudgment.STOPPING || judgment == PendingJudgment.STOPPING_THEN_SEND;
    }


    /**
     * {@code root} 의 답을 멈추지 못해 도는 답에 넣으려 한 순수한 중지 글이다. 그 답이 중지로 끝나면 비서에게 보내지 않는다(mid-turn-message 스펙
     * DECISION28). 다른 글은 멈추려던 시각({@code judgedSince})을 지우므로 그 시각이 남은 것으로 안다.
     */
    public boolean failedStopOf(Long root) {
        return judgedSince != null && judgedExecutionId != null && judgedExecutionId.equals(root)
            && (judgment == null || judgment == PendingJudgment.LATER);
    }


    /** 대기 글의 차례를 붙잡는 글이다. Hermes 의 steer 응답이나 판단, 멈춤을 기다린다. */
    public boolean holdsTurn() {
        return steering || judgment != null && judgment.holdsTurn();
    }


    /** 지금 여는 차례의 실행 번호를 기다린다. 번호가 생기면 그 차례의 질문을 멈출지 판단하므로 그 질문과 함께 보내지 않는다. */
    public boolean awaitsRun() {
        return judgment == PendingJudgment.JUDGING && beforeRun && judgedExecutionId == null;
    }
}
