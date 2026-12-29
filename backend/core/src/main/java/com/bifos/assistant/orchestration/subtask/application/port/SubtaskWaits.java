package com.bifos.assistant.orchestration.subtask.application.port;

import com.bifos.assistant.orchestration.subtask.application.dto.SentPayment;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 하위 작업이 사람 손(넘기기, 승인)을 기다리는지 묻는다(docs/features/agent/multi-task-card/design.md 의 「멈춤과 조용한 이어 가기」).
 * {@code orchestration} 은 넘기기와 승인을 모르므로 {@code connector} 가 구현한다.
 *
 * <p>기다림은 그 하위 작업의 모든 실행(하위 작업 자신과 그 안에서 맡긴 실행)이 만든 넘기기와 승인 줄이다. 앞 실행이 남긴 승인을 다음 실행이 이어 가도
 * 그 결과를 놓치지 않는다.
 */
public interface SubtaskWaits {

    /**
     * 그 하위 작업의 기다림이다.
     *
     * @param since 기준 실행이 시작한 시각. 이 뒤에 끝난 기다림만 이어 갈 글이 된다. 앞 실행에 이미 넘긴 기다림은 다시 넘기지 않는다
     */
    SubtaskWaitState of(Long subtaskId, Instant since);


    /** 할 일로 내려간 그 결제를 "지금 하기" 로 이어 가면 되는 기다림이다. 누르기 전에 {@link #of} 와 같은 기준으로 바로 시작할 수 있는지 본다. */
    SubtaskWaitState ofResumedPayment(Long subtaskId, Instant since, Long paymentRootId);


    /**
     * 그 시각에 열려 있던 넘기기, 승인, 고르기 카드가 그 뒤에 끝났는가. 그 시각에 실패한 실행이 사람을 기다리느라 멈췄는지 본다. 그 뒤에 새로 뜬 카드는 그 실행이 기다린 것이
     * 아니라 뺀다.
     */
    boolean waitedAt(Long subtaskId, Instant at);


    /**
     * 그 하위 작업이 지금 사람에게 기다리는 것을 비서가 사용자에게 알릴 수 있게 글로 준다. 카드 제목과 맡은 에이전트가 그 카드에 쓴 글이다. 기다리는 것이 없으면 빈
     * 목록이다.
     */
    List<String> waitingOn(Long subtaskId);


    /**
     * 다시 실행할 때 맡은 에이전트에게 보낼 글이다. {@link #of} 의 글을 이어 붙이고, 넣은 승인 결과 줄에 전했다고 적어 자동 turn 이 다시 내지 않게 한다.
     *
     * @return 이어 갈 글이 없으면 빈 글
     */
    String resumeInput(Long subtaskId, Instant since);


    /**
     * 그 하위 작업의 승인 가운데 {@code since} 뒤에 사용자가 거절했거나 답이 없어 만료됐거나 이미 금융 동작을 실행한 경우의 안내다. 구매 고르기나 승인 카드 취소와 가격 변경 거절도 포함한다. 있으면 실패해도 다시 하지 않는다. 거절한 동작을 서버가
     * 다시 시키지 않는다(docs/features/agent/multi-task-card/design.md 의 DECISION6). 그만두기로 거절한 승인은 세지 않는다.
     */
    Optional<String> noRetryReason(Long subtaskId, Instant since);


    /**
     * 맡은 에이전트가 연결 없이도 맡은 일을 이어 갈 수 있다고 보고했을 때, 그 하위 작업의 실행이 띄운 열린 연결 넘기기만 닫는다. 로그인, 결제, 승인에 걸린 넘기기는
     * 바꾸지 않는다. 필요한지는 보고가 정하고 여기서 도구나 서비스로 짐작하지 않는다(docs/features/agent/multi-task-card/design.md 의 「필요 없는 연결 카드」).
     */
    void dropUnneededConnections(Long userId, Long subtaskId);


    /**
     * {@link #dropUnneededConnections} 과 같지만 맡긴 실행 하나가 직접 띄운 연결 넘기기만 닫는다. 그 실행이 하위 작업에 들었는지는 보지 않는다.
     *
     * @return 닫은 것이 있는지
     */
    boolean dropUnneededConnectionsOf(Long userId, Long executionId);


    /** 실패 결과를 전달할 때 덧붙이는 실행 사실이다. 재시도 금지 여부와는 별도로 읽는다. */
    Optional<String> failureResultReason(Long subtaskId, Instant since);


    /** 그 하위 작업이 결제할 주문서를 사람에게 넘긴 적이 있는가. 결과를 받은 비서에게 남은 결제를 이어 맡기는 방법을 알릴지 정한다. */
    boolean handedPayment(Long subtaskId);


    /**
     * {@code since} 뒤에 사용자가 끝냄이나 그만둠으로 닫은 결제의 사실이다. 끝난 하위 작업의 결과를 전하는 답에도 넣는다. 화면에 남은 주문서만 보고 결제를 다시 시키지 않게
     * 한다.
     */
    Optional<String> endedPayment(Long subtaskId, Instant since);


    /**
     * {@code since} 뒤의 결제마다 지금 정해진 결과다. 완료를 확인했거나, 결과를 모른 채 닫혔거나, 사용자가 닫은 결제다. 맡은 에이전트의 마지막 답에는 이 사실이 빠지거나 다르게
     * 적힐 수 있어 끝난 하위 작업의 결과에 서버가 따로 넣는다.
     */
    Optional<String> paymentFacts(Long subtaskId, Instant since);


    /**
     * {@code since} 뒤의 결제 가운데 됐을 수 있지만 결과를 확인하지 못한 것의 사실이다. 확인하는 중인 것도 든다. 결제되지 않은 것을 확인한 결제는 빠진다. 이어 가는 실행이 같은
     * 결제를 또 하지 않게 매번 넘긴다.
     */
    Optional<String> unconfirmedPayment(Long subtaskId, Instant since);


    /**
     * 그만두기의 트랜잭션 안에서 사용자 행과 그 하위 작업들의 승인 줄을 잠그고, 승인한 실행({@code EXECUTING})이 있으면 아무것도 바꾸지 않고 참을 준다. 없으면
     * {@code PENDING} 승인을 {@code task_stopped} 로 거절한다. 승인과 이어 가기가 같은 순서(사용자 행, 승인 줄)로 잠그므로 확인과 그만두기 사이에 결제가
     * 시작하지 않는다(rule-68).
     */
    boolean lockForStop(Long userId, Collection<Long> subtaskIds);


    /** 지금 트랜잭션이 사용자 행을 잠근다. 결제를 보내는 쪽도 이 행을 잠그므로, 먼저 잠그면 그 뒤에 읽는 결제 상태가 커밋된 최신이다(rule-68). */
    void lockUser(Long userId);


    /**
     * 그 하위 작업들에 결제를 보냈고 결과가 정해지지 않은 것이 있는지와 그 상태다. 있으면 비서는 그 하위 작업을 멈추거나 고치지 않고 결과가
     * 정해지기를 기다린다. 사용자의 그만두기는 보지 않는다. 멈추거나 고치기 전에는 {@link #lockUser} 뒤에 부른다(rule-68).
     */
    SentPayment sentPayment(Collection<Long> subtaskIds);


    /**
     * 실행이 실패한 하위 작업에 결제 할 일의 "지금 하기" 로 이어 가던 결제가 있으면 할 일로 돌린다. 사람이 넘기기나 승인을 쥐고 있으면 돌리지 않는다. 그것을 마치면 확인을 이어
     * 가기 때문이다. 어느 쪽이든 부르는 쪽은 하위 작업을 끝내거나 다시 하지 않고 멈춘다. {@link #lockUser} 뒤에 부른다(rule-68).
     *
     * @param errorCode 실패한 실행의 오류 코드. 실행을 시작하지 못했으면 null 이다
     * @return 이어 가던 결제가 있어 하위 작업을 멈춰야 한다
     */
    boolean settleResumedPayment(Long userId, Long subtaskId, String errorCode);


    /**
     * 그만둔 하위 작업의 남은 기다림을 정리한다. 열린 넘기기를 그만둠으로 닫고, {@code PENDING} 승인을 {@code task_stopped} 로 거절하고, 사람 화면에서 멈춘
     * {@code WAITING} 승인을 끝낸다. 그 하위 작업이 띄운 열린 고르기 카드, 시간이 지난 카드, 결제 승인 전에 고른 카드도 끝낸다. 그만둔 일의 외부 동작이 나중에
     * 승인이나 {@code approval_resume} 으로 실행되지 않게 한다. 트랜잭션 밖에서 부른다.
     */
    void close(Long userId, Long subtaskId);
}
