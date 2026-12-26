package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskReplies;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.subtask.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.AskSave;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.application.dto.ProactiveCheckEnded;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

@BackendIntegrationTest
@OverrideProperties({"assistant.delegation-wake.enabled=true", "assistant.user-execution.max-running=4"})
class PromotedDelegatedAskTest extends SubtaskTestSupport {

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    DelegatedAskOpening askOpening;
    @Autowired
    DelegatedAskReplies askReplies;
    @Autowired
    WorkMembership workMembership;
    @Autowired
    DelegatedAsks asks;

    @Autowired
    WorkViews works;

    @Autowired
    DelegatedAskAnswers answers;

    @Autowired
    SessionOwnerResolver owners;

    @Autowired
    UserExecutionLimiter limiter;

    @Autowired
    ExecutionRecorder recorder;

    @Autowired
    ResultDeliveryReads deliveries;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    ProactiveCheckGuard checkGuard;

    @Autowired
    HermesConnectorClient installs;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ApplicationEventPublisher events;

    private final CountDownLatch finishDelegations = new CountDownLatch(1);
    private Long checkId;


    @AfterEach
    void clean() {
        finishDelegations.countDown();
        subtasks.findAll().stream().filter(row -> !row.status().terminal()).forEach(row -> scheduler.stopSubtask(dad.id(), row.conversationId(), row.workId(), row.id()));
        if (checkId != null) {
            checks.deleteById(checkId);
        }
        jdbc.update("DELETE FROM notification WHERE user_id = ?", dad.id());
    }


    @ParameterizedTest
    @ValueSource(strings = {"예약 작업", "아침 브리핑"})
    @DisplayName("예약 작업과 브리핑의 손자가 물으면 별도 일이 되고, 답하면 손자와 부모가 압축 뒤 세션에서 차례로 이어 간다")
    void grandchildResumesOutsideOldTree(String source) {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET unattended = TRUE, from_unattended_work = TRUE, view_only = TRUE WHERE id = ?", origin.id());
        Agent helper = agents.save(Agent.of("ask-helper", "도우미", "ask-helper", "http://agent-runtime.test/p/helper",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        boolean briefing = source.equals("아침 브리핑");
        Agent parentAgent = briefing ? briefingWorker(origin, helper) : worker;
        stub().beforeAwait(() -> await(finishDelegations));
        stub().willAnswer(command -> {
            String session = switch (command.input().lines().findFirst().orElse("")) {
                case "가계부를 정리한다" -> "compressed-parent";
                case "카드 내역을 확인한다" -> "compressed-grandchild";
                default -> command.sessionId();
            };
            return result(session, "completed", "정리한 결과");
        });
        AgentExecution parent = delegate(origin, parentAgent, "가계부를 정리한다");
        AgentExecution grandchild = delegate(parent, helper, "카드 내역을 확인한다");
        assertThat(checkGuard.isCheckTree(grandchild)).isEqualTo(briefing);

        assertThat(askOpening.ask(dad.id(), grandchild.id(), cardQuestion())).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask work = subtasks.findAll().getFirst();
        assertThat(work.promoted()).isTrue();
        assertThat(work.currentExecutionId()).isEqualTo(parent.id());
        assertThat(work.correlationSessionId()).isEqualTo(parent.hermesSessionId());
        assertThat(executions.findById(grandchild.id()).orElseThrow().subtaskId()).isEqualTo(work.id());
        assertThat(workMembership.memoryReadOnly(grandchild.id(), origin.id())).isTrue();

        finishDelegations.countDown();
        eventually(() -> row(work.id(), 0).status() == SubtaskStatus.PAUSED, "답을 기다린다");
        assertThat(row(work.id(), 0).runtimeSessionId()).isEqualTo("compressed-parent");
        answers.answer(dad.id(), work.conversationId(), work.id(), grandchild.id(), List.of(List.of("국민카드")));

        eventually(() -> row(work.id(), 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 이어 간 뒤 끝난다");
        AgentExecution resumed = executions.findAll().stream()
            .filter(execution -> grandchild.hermesSessionId().equals(execution.hermesSessionId()) && !grandchild.id().equals(execution.id()))
            .findFirst().orElseThrow();
        AgentExecution result = executions.findById(row(work.id(), 0).resultExecutionId()).orElseThrow();
        assertThat(resumed.parentExecutionId()).isNull();
        assertThat(result.parentExecutionId()).isNull();
        assertThat(owners.unattendedTree(resumed)).isFalse();
        assertThat(executions.findById(grandchild.id()).orElseThrow().viewOnly()).as("답하기 전에는 보기만 한다").isTrue();
        assertThat(resumed.viewOnly()).as("사람이 답한 뒤 이어 간 손자도 보기만 한다").isTrue();
        assertThat(result.viewOnly()).as("그 결과를 받아 이어 간 부모도 같다").isTrue();
        assertThat(resumed.startedFromUnattendedWork(executions::findById)).as("시작한 쪽의 표시는 남아 기억을 쓰지 않는다").isTrue();
        assertThat(checkGuard.checkOf(resumed)).isEmpty();
        assertThat(checkGuard.checkOf(result)).isEmpty();
        assertThat(workMembership.memoryReadOnly(resumed.id(), resumed.treeRootId())).isTrue();
        assertThat(result.hermesSessionId()).isEqualTo(parent.hermesSessionId());
        List<HermesRunCommand> sent = stub().received();
        assertThat(sent).anySatisfy(command -> {
            assertThat(command.sessionId()).isEqualTo("compressed-grandchild");
            assertThat(command.input()).contains("결제 카드: 국민카드").doesNotContain("앞으로도 쓸 선택");
        });
        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains(RESULT_ANSWER)),
            "완료 결과를 비서가 따로 전한다");
        HermesRunCommand delivered = stub().received().stream().filter(command -> command.input().contains(RESULT_ANSWER)).findFirst().orElseThrow();
        assertThat(delivered.instructions()).doesNotContain("# 기억");
        Long resultAttempt = deliveries.byWork(work.conversationId()).get(work.id()).lastAttemptExecutionId();
        assertThat(workMembership.memoryReadOnly(resultAttempt, resultAttempt)).as("비서가 결과를 전하는 동안도 기억 쓰기를 막는다").isTrue();
        assertThat(executions.findById(resultAttempt).orElseThrow().viewOnly()).as("결과를 전하는 답도 보기만 한다").isTrue();
        assertThat(sent).anySatisfy(command -> {
            assertThat(command.sessionId()).isEqualTo("compressed-parent");
            assertThat(command.input()).contains("맡긴 실행(도우미)이 답을 받아 이어 간 결과");
        });
    }


    @Test
    @DisplayName("브리핑이 상한으로 중지되면 질문을 올린 일은 답을 받아 이어 가고 질문 없는 위임만 멈춘다")
    void stoppingBriefingPreservesPromotedWork() {
        AgentExecution origin = originTurn();
        Agent parent = briefingWorker(origin, worker);
        var handle = turns.open(dad.id(), origin.conversationId());
        CountDownLatch awaiting = new CountDownLatch(2);
        stub().beforeAwait(() -> {
            awaiting.countDown();
            await(finishDelegations);
        });
        try {
            turns.rekey(handle, origin.id());
            CheckTurn briefing = mock(CheckTurn.class);
            when(briefing.delegates()).thenReturn(true);
            turns.markIntent(handle, new TurnIntent.ProactiveCheck(briefing));
            Agent rootAgent = agents.findById(origin.agentId()).orElseThrow();
            turns.trackRootRun(origin.id(), rootAgent.runtimeTarget(), origin.hermesRunId());
            AgentExecution asking = delegate(origin, parent, "카드가 어느 것인지 확인한다");
            AgentExecution ordinary = delegate(origin, worker, "영수증을 읽는다");
            await(awaiting);
            String ordinaryRunId = executions.findById(ordinary.id()).orElseThrow().hermesRunId();

            assertThat(askOpening.ask(dad.id(), asking.id(), cardQuestion())).isEqualTo(AskOutcome.OPENED);
            DelegatedSubtask work = subtasks.findAll().getFirst();
            chat.stop(dad, origin.id());
            assertThat(stub().stopped()).containsExactly(origin.hermesRunId());

            events.publishEvent(new ProactiveCheckEnded(origin.id()));
            assertThat(stub().stopped()).containsExactly(origin.hermesRunId(), ordinaryRunId);
            finishDelegations.countDown();
            eventually(() -> row(work.id(), 0).status() == SubtaskStatus.PAUSED, "질문이 남아 답을 기다린다");
            eventually(() -> executions.findById(ordinary.id()).orElseThrow().status() == ExecutionStatus.CANCELLED,
                "질문 없는 위임은 취소된다");

            answers.answer(dad.id(), work.conversationId(), work.id(), asking.id(), List.of(List.of("국민카드")));
            eventually(() -> row(work.id(), 0).status() == SubtaskStatus.SUCCEEDED, "답을 받아 일이 끝난다");
        } finally {
            turns.close(handle);
        }
    }


    @ParameterizedTest(name = "답을 넘긴 쪽: {0}")
    @ValueSource(strings = {"카드", "대화하던 비서", "보기만 하는 실행"})
    @DisplayName("쓰기와 무관한 질문에 답한 뒤의 쓰기는 거절되고, 이어 가는 실행은 할 일 카드로 제안하라는 안내를 받는다")
    void unrelatedAnswerDoesNotOpenWrites(String replier) {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET unattended = TRUE, from_unattended_work = TRUE, view_only = TRUE WHERE id = ?", origin.id());
        CountDownLatch finishResumed = new CountDownLatch(1);
        stub().beforeAwait(() -> await(finishDelegations.getCount() > 0 ? finishDelegations : finishResumed));
        stub().willAnswer(command -> result(command.sessionId(), "completed", "정리한 결과"));
        AgentExecution asking = delegate(origin, worker, "메일을 요약한다");
        AskContent question = AskContent.of(List.of(new AskContent.Question("요약 길이", "얼마나 길게 쓸까요?", "길이를 정하면 바로 써요", false, List.of(), null)));
        assertThat(askOpening.ask(dad.id(), asking.id(), question)).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask work = subtasks.findAll().getFirst();
        finishDelegations.countDown();
        eventually(() -> row(work.id(), 0).status() == SubtaskStatus.PAUSED, "답을 기다린다");

        try {
            List<List<String>> chosen = List.of(List.of("짧게"));
            if (replier.equals("카드")) {
                answers.answer(dad.id(), work.conversationId(), work.id(), asking.id(), chosen);
            } else {
                boolean viewOnly = replier.equals("보기만 하는 실행");
                askReplies.answer(dad.id(), asks.find(work.id(), asking.id()).orElseThrow(), question.answered(chosen), new RunOrigin(viewOnly, viewOnly, false));
                scheduler.requestResume(dad.id(), work.id());
            }
            eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains("요약 길이: 짧게")), "답을 받아 이어 간다");

            // 실행이 돈 뒤에 붙인다. 판정은 도구를 부를 때 하므로 그 전에 붙인 것과 같고, 실행 준비는 플러그인 설치를 기다리지 않는다
            bindNotes();
            assertOnlyViews(row(work.id(), 0).currentExecutionId(), "답을 받은 실행");
            assertThat(stub().received()).filteredOn(command -> command.input().contains("요약 길이: 짧게"))
                .allSatisfy(command -> assertThat(command.instructions()).contains(UnattendedInstructions.SECTION));
        } finally {
            finishResumed.countDown();
        }
        eventually(() -> row(work.id(), 0).status() == SubtaskStatus.SUCCEEDED, "답을 받아 일이 끝난다");
    }


    @Test
    @DisplayName("사람이 맡긴 일은 질문에 답한 뒤 기억 안내를 받고 결과 답에서도 기억을 쓸 수 있다")
    void humanWorkKeepsMemoryBoundary() {
        AgentExecution origin = originTurn();
        String mark = held("가계부");
        Long workId = create(origin, step(mark));
        eventually(() -> submitted(mark), "맡은 실행이 제출된다");
        Long executionId = row(workId, 0).currentExecutionId();
        assertThat(askOpening.ask(dad.id(), executionId, cardQuestion())).isEqualTo(AskOutcome.OPENED);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "카드 답을 기다린다");
        answers.answer(dad.id(), origin.conversationId(), workId, executionId, List.of(List.of("국민카드")));

        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains(RESULT_ANSWER)),
            "비서가 결과를 전한다");
        assertThat(stub().received()).anySatisfy(command -> assertThat(command.input()).contains("결제 카드: 국민카드", "앞으로도 쓸 선택"));
        Long attempt = deliveries.byWork(origin.conversationId()).get(workId).lastAttemptExecutionId();
        assertThat(attempt).isNotNull();
        assertThat(workMembership.memoryReadOnly(attempt, attempt)).isFalse();
    }


    @Test
    @DisplayName("사람이 맡긴 일이어도 카드에서 저장을 골라 저장 결과가 있으면 기억에 남기라는 안내를 붙이지 않는다")
    void settledSaveDropsTheRememberHint() {
        AgentExecution origin = originTurn();
        String mark = held("가계부");
        Long workId = create(origin, step(mark));
        eventually(() -> submitted(mark), "맡은 실행이 제출된다");
        Long executionId = row(workId, 0).currentExecutionId();
        // 맡은 에이전트가 남길 수 없는 영역이라 저장하지 않은 결과가 적힌다. 결과가 있기만 하면 안내는 빠진다
        AskSave save = AskSave.asked(0, 1, "결제 카드", "국민카드만 쓴다", "not-an-area").placed("기본", false, null, null);
        AskContent card = AskContent.of(List.of(new AskContent.Question("결제 카드", "앞으로도 이 카드만 쓸까요?", "카드가 둘이에요", false,
            List.of(new AskContent.Option("이번만", null, null, true), new AskContent.Option("기억해 두기", null, null, false)),
            "한 번만 쓸 수도 있어요")), List.of(save)).showing(List.of(save));
        assertThat(askOpening.ask(dad.id(), executionId, card)).isEqualTo(AskOutcome.OPENED);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "카드 답을 기다린다");

        answers.answer(dad.id(), origin.conversationId(), workId, executionId, List.of(List.of("기억해 두기")));

        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains("저장 결과(「결제 카드」)")), "답을 받아 이어 간다");
        assertThat(stub().received()).filteredOn(command -> command.input().contains("저장 결과(「결제 카드」)"))
            .allSatisfy(command -> assertThat(command.input()).doesNotContain("앞으로도 쓸 선택"));
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "일이 끝난다");
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("하위 작업이 아닌 맡긴 실행이 끊긴 연결을 읽고 질문하면, 필요 없다고 알린 카드는 닫혀 답만으로 이어지고 알리지 않은 카드는 닫힐 때까지 기다린다")
    void promotedWorkWaitsOnlyForNeededConnection(boolean unneeded) {
        AgentExecution origin = originTurn();
        stub().beforeAwait(() -> await(finishDelegations));
        AgentExecution asking = delegate(origin, worker, "모임 장소를 찾는다");
        AgentExecution other = delegate(origin, worker, "다른 일을 한다");
        UUID own = insertAction(asking.id(), origin.conversationId(), null, "CONNECTION", null, null);
        UUID login = insertAction(other.id(), origin.conversationId(), null, "LOGIN", null, null);
        UUID others = insertAction(other.id(), origin.conversationId(), null, "CONNECTION", null, null);
        UUID assistants = insertAction(origin.id(), origin.conversationId(), null, "CONNECTION", null, null);
        assertThat(works.recordReport(dad.id(), origin.id(), summary(), true).kind())
            .as("비서 자신의 실행은 닫지 못한다").isEqualTo(ReportOutcome.Kind.NOT_SUBTASK);
        assertThat(works.recordReport(dad.id() + 1, asking.id(), summary(), true).kind())
            .as("다른 사용자는 닫지 못한다").isEqualTo(ReportOutcome.Kind.NOT_SUBTASK);

        assertThat(works.recordReport(dad.id(), asking.id(), summary(), unneeded).kind())
            .isEqualTo(unneeded ? ReportOutcome.Kind.CONNECTION_CLOSED : ReportOutcome.Kind.NOT_SUBTASK);
        assertThat(askOpening.ask(dad.id(), asking.id(), cardQuestion())).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask work = subtasks.findAll().getFirst();
        assertThat(works.report(work)).as("하위 작업이 되기 전의 보고는 저장하지 않는다").isEmpty();
        assertThat(outcome(own)).isEqualTo(unneeded ? "NOT_NEEDED" : null);
        assertThat(List.of(login, others, assistants)).as("다른 실행이 띄운 카드는 그대로다").allSatisfy(card -> assertThat(outcome(card)).isNull());

        finishDelegations.countDown();
        eventually(() -> row(work.id(), 0).status() == SubtaskStatus.PAUSED, "답을 기다린다");
        answers.answer(dad.id(), work.conversationId(), work.id(), asking.id(), List.of(List.of("국민카드")));
        if (!unneeded) {
            scheduler.sweepOnce();
            assertThat(row(work.id(), 0).status()).as("꼭 필요한 연결은 답한 뒤에도 기다린다").isEqualTo(SubtaskStatus.PAUSED);
            jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
                Timestamp.from(Instant.now()), bytes(own));
            scheduler.sweepOnce();
        }
        eventually(() -> row(work.id(), 0).status() == SubtaskStatus.SUCCEEDED, "이어 가 끝난다");
        jdbc.update("DELETE FROM connector_action WHERE conversation_id = ?", origin.conversationId());
    }


    private String outcome(UUID card) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card));
    }


    private static SubtaskReport summary() {
        return new SubtaskReport(null, null, "연결 없이 할 수 있어요", List.of(), null, null, null, null);
    }


    private Agent briefingWorker(AgentExecution origin, Agent helper) {
        var check = ProactiveCheck.started(dad.id(), origin.agentId(), origin.conversationId(), CheckTrigger.BRIEFING, true, origin.startedAt());
        check.attachRoot(origin.id(), origin.hermesSessionId());
        checkId = checks.save(check).id();
        Agent parent = agents.save(Agent.of("briefing-parent", "정리 담당", "briefing-parent", "http://agent-runtime.test/p/parent",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        when(installs.readToolGuard(parent.hermesProfile())).thenReturn(true);
        when(installs.readToolGuard(helper.hermesProfile())).thenReturn(true);
        return parent;
    }


    private static AskContent cardQuestion() {
        return AskContent.of(List.of(new AskContent.Question(
            "결제 카드", "어느 카드를 쓸까요?", "결제 내역에 카드가 둘이에요", false, List.of(), null)));
    }


    private AgentExecution delegate(AgentExecution origin, Agent target, String task) {
        DelegationKey key = DelegationKey.of(origin.profileName(), origin.hermesSessionId(), origin.hermesSessionId(), UUID.randomUUID().toString());
        var delegated = delegations.delegate(dad, origin, key, target.code(), task, null);
        assertThat(delegated.accepted()).as("위임 결과: %s", delegated).isTrue();
        assertThat(delegated.executionId()).isNotNull();
        return executions.findById(delegated.executionId()).orElseThrow();
    }


    @Test
    @DisplayName("자식이 잠금을 기다리는 동안 부모가 일로 올라가면 하위 작업 자리와 사용자 한도를 다시 본다")
    void childAdmissionUsesParentAfterLock() {
        AgentExecution origin = originTurn();
        stub().beforeAwait(() -> await(finishDelegations));
        AgentExecution parent = delegate(origin, worker, "예약 작업이 맡긴 일");
        var conversation = conversations.findById(origin.conversationId()).orElseThrow();
        var first = limiter.acquireRecoveredTurn(dad.id());
        var second = limiter.acquireRecoveredTurn(dad.id());
        CompletableFuture<AgentExecution> result = new CompletableFuture<>();
        Thread recording = Thread.ofVirtual().unstarted(() -> {
            try {
                result.complete(recorder.start(dad, conversation.executionConversation(), worker, parent.id(), origin.id(), 0L));
            } catch (RuntimeException ex) {
                result.completeExceptionally(ex);
            }
        });
        try {
            limiter.underUserLock(dad.id(), () -> {
                recording.start();
                eventually(() -> recording.getState() == Thread.State.WAITING, "자식이 사용자 잠금을 기다린다");
                AskContent question = AskContent.of(List.of(new AskContent.Question(
                    "기간", "어느 기간을 볼까요?", "기간을 정해야 내역을 읽을 수 있어요", false, List.of(), null)));
                assertThat(askOpening.ask(dad.id(), parent.id(), question)).isEqualTo(AskOutcome.OPENED);
                return null;
            });
            assertThatThrownBy(() -> result.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(ApiException.class)
                .cause().isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.USER_BUSY));
        } finally {
            first.release();
            second.release();
            finishDelegations.countDown();
        }
    }
}
