package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskReplies;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.dto.AskClosedReason;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.DelegatedAskView;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.domain.AppUser;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 맡은 실행의 질문이 하위 작업을 멈추고, 답을 받아 같은 session 으로 이어 가는 것을 본다(docs/features/agent/delegated-ask/design.md 의 「멈춤과 이어
 * 가기」, 「답하기」, 「카드 응답」, 스펙 REQ4, REQ6).
 *
 * <p>질문을 올리는 도구는 아직 켜지 않았으므로 하위 작업 실행이 도는 동안 {@link DelegatedAskOpening#open} 으로 질문을 연다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=2"})
class DelegatedAskResumeTest extends SubtaskTestSupport {

    private static final AskContent CARD = AskContent.of(List.of(new AskContent.Question(
        "결제 카드", "어느 카드 결제만 넣을까요?", "결제 카드가 둘이에요. 가계부에 어느 쪽을 넣을지 정해야 해요", false,
        List.of(new AskContent.Option("국민카드", null, null, true), new AskContent.Option("현대카드", null, null, false)),
        "지난달 내역이 국민카드 위주예요")));

    @Autowired
    DelegatedAskOpening askOpening;
    @Autowired
    DelegatedAskReplies askReplies;
    @Autowired
    DelegatedAsks asks;

    @Autowired
    DelegatedAskAnswers answers;

    @Autowired
    DelegatedTaskCards cards;

    @Autowired
    WorkViews works;

    @Autowired
    TransactionTemplate transactions;


    @Test
    @DisplayName("질문을 연 실행이 끝나면 줄이 멈추고 30초 전에도 카드가 확인 필요이며, 답하면 같은 session 에 답 줄로 다시 돌고 대화 메시지는 그대로다")
    void pausesOnQuestionAndResumesWithAnswer() {
        AgentExecution origin = originTurn();
        String mark = held("가계부");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        assertThat(open(running.currentExecutionId())).isTrue();
        assertThat(open(running.currentExecutionId())).as("한 실행에 질문은 한 번이다").isFalse();
        assertThat(unreadNotifications()).isEqualTo(1);
        long messagesBefore = messages.count();

        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "질문을 남긴 하위 작업이 멈춘다");

        TaskCardView card = workCard(origin, workId);
        assertThat(card.state()).isEqualTo(TaskCardState.NEEDS_ACTION);
        assertThat(card.subtasks().getFirst().state()).isEqualTo(SubtaskLineState.NEEDS_ACTION);
        assertThat(card.asks()).singleElement().satisfies(ask -> {
            assertThat(ask.askId()).isEqualTo(running.currentExecutionId());
            assertThat(ask.state()).isEqualTo(AskState.OPEN);
            assertThat(ask.questions().getFirst().why()).contains("결제 카드가 둘이에요");
        });

        answer(origin, workId, running.currentExecutionId(), "국민카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "답을 받아 다시 실행해 끝난다");
        List<HermesRunCommand> runs = subtaskRuns(running);
        assertThat(runs).hasSize(2);
        assertThat(runs).extracting(HermesRunCommand::sessionId).containsOnly(running.runtimeSessionId());
        assertThat(runs.get(1).input()).contains("사람이 질문 카드에 답했다").contains("결제 카드: 국민카드");
        assertThat(messages.count()).isEqualTo(messagesBefore);
        assertThat(unreadNotifications()).as("답하면 질문 알림은 읽음이다").isZero();
        assertThat(view(origin, running.currentExecutionId())).satisfies(ask -> {
            assertThat(ask.state()).isEqualTo(AskState.ANSWERED);
            assertThat(ask.answers()).containsExactly(List.of("국민카드"));
        });
    }


    @ParameterizedTest(name = "구매 단추를 막음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("구매 단추를 막아 멈춘 일의 질문에 답했을 때만, 직접 하겠다는 답이면 화면을 넘기라는 안내를 답 뒤에 붙인다")
    void tellsTakeoverOnlyAfterAnswerOfBlockedWork(boolean blocked) {
        AgentExecution origin = originTurn();
        String mark = held("합계 확인");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        if (blocked) {
            blockPurchase(running.currentExecutionId());
        }
        open(running.currentExecutionId());
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "질문을 남긴 하위 작업이 멈춘다");

        answer(origin, workId, running.currentExecutionId(), "내가 직접 할게");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "답을 받아 다시 실행해 끝난다");
        List<HermesRunCommand> runs = subtaskRuns(running);
        assertThat(runs.get(0).input()).as("답하기 전").doesNotContain("user_asked");
        if (blocked) {
            assertThat(runs.get(1).input()).containsSubsequence("내가 직접 할게", "막은 그 구매 단추를 직접 하겠다는 뜻이 분명할 때만", "user_asked", "그 단추를 넘기거나 직접 누르기를 권하지 않는다",
                "승인한 구매의 결제는 받은 지시대로 하고, 사람 확인과 본인 인증은 정해진 대로 넘긴다");
        } else {
            assertThat(runs.get(1).input()).contains("내가 직접 할게").doesNotContain("user_asked");
        }
    }


    @Test
    @DisplayName("실행이 도는 동안 답하면 실행 끝에 멈추지 않고 바로 답으로 다시 돌고, 두 번 답하면 이미 답했다고 거절한다")
    void answerDuringRunResumesOnce() {
        AgentExecution origin = originTurn();
        String mark = held("도는중");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        open(running.currentExecutionId());

        answer(origin, workId, running.currentExecutionId(), "현대카드");
        assertThatThrownBy(() -> answer(origin, workId, running.currentExecutionId(), "국민카드"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ASK_ALREADY_ANSWERED));
        release(mark);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "답으로 다시 실행해 끝난다");
        List<HermesRunCommand> runs = subtaskRuns(running);
        assertThat(runs).hasSize(2);
        assertThat(runs.get(1).input()).contains("결제 카드: 현대카드");
    }


    @Test
    @DisplayName("질문을 기다리는 줄을 그만두면 질문이 그만둠으로 닫히고 답을 거절하며 알림은 읽음이다")
    void stoppingClosesQuestion() {
        AgentExecution origin = originTurn();
        String mark = held("그만둠");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        open(running.currentExecutionId());
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        assertThat(scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, running.id())).isEqualTo(SubtaskStopResult.STOPPED);

        assertThat(view(origin, running.currentExecutionId())).satisfies(ask -> {
            assertThat(ask.state()).isEqualTo(AskState.CLOSED);
            assertThat(ask.closedReason()).isEqualTo(AskClosedReason.STOPPED);
        });
        assertThatThrownBy(() -> answer(origin, workId, running.currentExecutionId(), "국민카드"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ASK_CLOSED));
        assertThat(unreadNotifications()).isZero();
    }


    @Test
    @DisplayName("답한 뒤 그만두면 질문은 답함으로 남고 그만두기가 이긴다")
    void answeredThenStopped() {
        AgentExecution origin = originTurn();
        String mark = held("답뒤그만");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        open(running.currentExecutionId());
        answer(origin, workId, running.currentExecutionId(), "국민카드");

        assertThat(scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, running.id())).isEqualTo(SubtaskStopResult.STOPPED);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.STOPPED, "그만둔다");
        assertThat(view(origin, running.currentExecutionId()).state()).isEqualTo(AskState.ANSWERED);
    }


    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("질문을 올리고 실패하면 먼저 받은 답만 다시 하는 시도에 넘기고 늦은 답은 거절하며 성공 뒤 미응답 질문은 숨긴다")
    void successfulRetryClosesFailedQuestion(boolean answered) {
        AgentExecution origin = originTurn();
        String mark = held("[질문 뒤 실패]");
        String retry = held("[다시 하는 시도]");
        AtomicBoolean first = new AtomicBoolean(true);
        stub().willAnswer(command -> {
            if (first.getAndSet(false)) {
                await(gates.get(mark));
                return result(command.sessionId(), "failed", "질문을 올리고 실패했다");
            }
            await(gates.get(retry));
            return result(command.sessionId(), "completed", "다른 방법으로 끝낸 답");
        });
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        Long askId = running.currentExecutionId();
        assertThat(open(askId)).isTrue();
        assertThat(unreadNotifications()).isEqualTo(1);
        var snapshot = asks.find(running.id(), askId).orElseThrow();
        if (answered) {
            answer(origin, workId, askId, "현대카드");
        }

        release(mark);

        eventually(() -> subtaskRuns(running).size() == 2, "다시 하는 시도가 시작한다");
        if (answered) {
            assertThat(subtaskRuns(running).getLast().input()).as("받은 답이 우선이라는 안내, 앞 까닭, 사용자의 답 순서")
                .containsSubsequence("사용자의 답이나 승인 결과가 있으면 그것대로 이어 간다", "앞 시도가 이 일을 끝내지 못해", "질문을 올리고 실패했다",
                    "사람이 질문 카드에 답했다", "결제 카드: 현대카드");
        } else {
            assertThatThrownBy(() -> askReplies.answer(dad.id(), snapshot, CARD.answered(List.of(List.of("현대카드"))), RunOrigin.INHERITED))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ASK_CLOSED));
            assertThat(asks.stateOf(askId)).contains(AskState.CLOSED);
        }
        assertThat(unreadNotifications()).isZero();
        release(retry);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "이전 질문을 기다리지 않고 끝난다");
        assertThat(subtaskRuns(running)).hasSize(2);
        if (answered) {
            assertThat(view(origin, askId).state()).isEqualTo(AskState.ANSWERED);
        } else {
            assertThat(asks.views(List.of(askId), works.of(dad.id(), origin.conversationId()))).isEmpty();
        }
        assertThat(unreadNotifications()).isZero();
        assertThat(asks.waiting(dad.id(), origin.conversationId())).isEmpty();
    }


    @Test
    @DisplayName("질문을 연 실행이 실패하면 질문은 끝나지 못한 일로 닫히고 알림은 읽음이다")
    void failedRunClosesQuestion() {
        AgentExecution origin = originTurn();
        String mark = held("실패");
        failing.add(mark);
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        open(running.currentExecutionId());
        release(mark);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.FAILED, "실패한다");
        assertThat(view(origin, running.currentExecutionId())).satisfies(ask -> {
            assertThat(ask.state()).isEqualTo(AskState.CLOSED);
            assertThat(ask.closedReason()).isEqualTo(AskClosedReason.ENDED);
        });
        assertThat(unreadNotifications()).isZero();
    }


    @Test
    @DisplayName("답의 모양이 틀리거나, 그 일의 질문이 아니거나, 다른 사용자가 답하면 거절하고 아무것도 적지 않는다")
    void rejectsMalformedOrForeignAnswer() {
        AgentExecution origin = originTurn();
        String mark = held("거절");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        open(running.currentExecutionId());
        Long askId = running.currentExecutionId();
        AppUser mom = users.save(AppUser.of("subtask-mom@example.com", "mom", dad.groupId(), UserRole.MEMBER));

        assertThatThrownBy(() -> answers.answer(mom.id(), origin.conversationId(), workId, askId, List.of(List.of("국민카드"))))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));

        assertThatThrownBy(() -> answers.answer(dad.id(), origin.conversationId(), workId, askId, List.of(List.of("국민카드", "현대카드"))))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> answers.answer(dad.id(), origin.conversationId(), workId + 1000, askId, List.of(List.of("국민카드"))))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThatThrownBy(() -> answers.answer(dad.id(), origin.conversationId(), workId, origin.id(), List.of(List.of("국민카드"))))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThat(view(origin, askId).state()).isEqualTo(AskState.OPEN);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "답이 없어 멈춘다");
        scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, running.id());
    }


    @Test
    @DisplayName("답이 적혔는데 다시 실행 요청을 놓친 멈춘 줄은 1분 훑기가 이어 간다")
    void sweepResumesAnsweredPause() {
        AgentExecution origin = originTurn();
        String mark = held("놓친답");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        open(running.currentExecutionId());
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘 뒤");

        // 답 API 가 커밋한 뒤 서버가 내려가 requestResume 을 부르지 못한 것처럼 답만 적는다
        jdbc.update("UPDATE agent_execution SET ask_answered_at = ? WHERE id = ?", Timestamp.from(Instant.now()),
            running.currentExecutionId());
        scheduler.sweepOnce();

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "훑기가 다시 실행해 끝난다");
    }


    @Test
    @DisplayName("고쳐 맡겨 다시 줄 선 줄은 그 앞 질문을 기다리지 않고 카드에도 보이지 않으며 그 질문의 답을 거절한다")
    void requeuedLineIgnoresEarlierQuestion() {
        AgentExecution origin = originTurn();
        String mark = held("고침");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        Long askId = running.currentExecutionId();
        open(askId);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        transactions.executeWithoutResult(status -> subtasks.requeueAsNew(running.id(), Instant.now()));
        askOpening.resolveClosed(dad.id(), running.id());
        scheduler.schedule(dad.id());

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "새 지시로 돈 실행이 끝나면 멈추지 않고 끝난다");
        assertThat(asks.views(List.of(askId), works.of(dad.id(), origin.conversationId()))).isEmpty();
        assertThatThrownBy(() -> answer(origin, workId, askId, "국민카드"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ASK_CLOSED));
        assertThat(unreadNotifications()).isZero();
    }


    private boolean open(Long executionId) {
        return Boolean.TRUE.equals(transactions.execute(status -> askOpening.open(executionId, CARD)));
    }


    private void answer(AgentExecution origin, Long workId, Long askId, String choice) {
        answers.answer(dad.id(), origin.conversationId(), workId, askId, List.of(List.of(choice)));
    }


    private DelegatedAskView view(AgentExecution origin, Long askId) {
        return asks.views(List.of(askId), works.of(dad.id(), origin.conversationId())).getFirst();
    }


    private TaskCardView workCard(AgentExecution origin, Long workId) {
        return cards.cards(dad, origin.conversationId()).cards().stream()
            .filter(card -> workId.equals(card.workId()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("일 카드가 없다"));
    }


    private long unreadNotifications() {
        Long count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = 'DELEGATED_QUESTION' AND read_at IS NULL", Long.class, dad.id());
        return count == null ? 0 : count;
    }


    /** 하위 작업이 시작해 실행 줄이 붙을 때까지 기다린 줄이다. */
    private DelegatedSubtask runningRow(Long workId) {
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        return row(workId, 0);
    }


    private List<HermesRunCommand> subtaskRuns(DelegatedSubtask subtask) {
        return stub().received().stream().filter(command -> subtask.runtimeSessionId().equals(command.sessionId())).toList();
    }

}
