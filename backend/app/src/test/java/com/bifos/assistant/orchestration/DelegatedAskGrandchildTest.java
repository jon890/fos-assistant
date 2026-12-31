package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.payment.domain.ChoicePayment;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.DelegatedAskView;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.orchestration.subtask.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 하위 작업 안에서 맡긴 실행(손자)의 질문에 답하면 손자 session 부터 이어 가고, 그 결과를 받아 하위 작업 자신이 이어 가는 것을 본다
 * (docs/features/agent/delegated-ask/design.md 의 「손자의 질문」, 스펙 REQ3, REQ4).
 *
 * <p>질문을 올리는 도구는 아직 켜지 않았으므로 손자 실행이 도는 동안 {@link DelegatedAskOpening#open} 으로 질문을 연다. 하위 작업 자리를 2로 낮춰, 다른 일이
 * 자리를 쥐고 있어도 손자 이어 가기가 멈춘 하위 작업의 자리를 쓰는지 본다.
 */
@BackendIntegrationTest
@OverrideProperties("assistant.delegation.max-running-subtasks=2")
class DelegatedAskGrandchildTest extends SubtaskTestSupport {

    private static final String HELPER = "subtask-helper";
    private static final String RETRY_HEADER = "앞 시도가 이 일을 끝내지 못해 한 번 더 한다";
    private static final String UNCONFIRMED_PAYMENT = "아래는 결과를 모르는 결제다. 이 결제는 다시 결제하거나 구매하지 않는다.";
    private static final AskContent CARD = AskContent.of(List.of(new AskContent.Question(
        "결제 카드", "어느 카드 결제만 넣을까요?", "결제 카드가 둘이에요", false,
        List.of(new AskContent.Option("국민카드", null, null, true), new AskContent.Option("현대카드", null, null, false)),
        "지난달 내역이 국민카드 위주예요")));

    @Autowired
    DelegatedAskOpening askOpening;
    @Autowired
    DelegatedAsks asks;

    @Autowired
    DelegatedAskAnswers answers;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    WorkViews works;

    @Autowired
    DelegatedTaskCards cards;

    @Autowired
    SubtaskExecutionRepository subtaskExecutions;

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    BrowserTurnRequests browserTurns;

    private ExecutorService pool;
    private Agent helper;


    @BeforeEach
    void setUp() {
        pool = Executors.newVirtualThreadPerTaskExecutor();
        helper = agents.save(Agent.of(HELPER, "도우미", HELPER, "http://agent-runtime.test/p/" + HELPER, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, dad.id()));
    }


    @AfterEach
    void closePool() {
        gates.values().forEach(latch -> latch.countDown());
        pool.close();
    }


    @Test
    @DisplayName("손자가 물은 뒤 부모가 실패하면 부모부터 다시 돌고 열린 질문에 답하면 손자의 원래 세션에서 이어 간다")
    void retriesFailedParentBeforeWaitingForGrandchild() throws Exception {
        AgentExecution origin = originTurn();
        String mark = held("[실패한 부모]");
        failing.add(mark);
        Long workId = create(origin, step(mark));
        AgentExecution parent = parentRun(workId);
        AgentExecution asked = askingGrandchild(parent, "[질문한 손자]");
        stub().willAnswer(command -> result(command.sessionId(), "completed", "이어 간 결과"));

        release(mark);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "부모가 다시 돈 뒤 손자의 질문을 기다린다");
        assertThat(runsIn(parent.hermesSessionId())).hasSize(2);
        assertThat(runsIn(parent.hermesSessionId()).getLast().input()).contains("오류 코드 FAILED");
        assertThat(view(origin, asked.id()).state()).isEqualTo(AskState.OPEN);

        answer(origin, workId, asked.id(), "국민카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 이어 가 끝난다");
        assertThat(runsIn(asked.hermesSessionId())).hasSize(2);
        assertThat(runsIn(asked.hermesSessionId()).getLast().input()).contains("결제 카드: 국민카드");
        assertThat(runsIn(parent.hermesSessionId()).getLast().input()).contains("맡긴 실행(도우미)이 답을 받아 이어 간 결과");
    }


    @Test
    @DisplayName("손자가 묻고 부모가 끝나면 멈추고, 답하면 손자 session 이 답만 받아 이어 간 뒤 부모 session 이 그 결과를 받아 끝낸다")
    void resumesGrandchildThenParent() throws Exception {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step(held("[부모]")));
        AgentExecution parentRun = parentRun(workId);
        AgentExecution asked = askingGrandchild(parentRun, "[손자]");
        release("[부모]");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "손자의 열린 질문으로 멈춘다");

        assertThat(view(origin, asked.id())).satisfies(ask -> {
            assertThat(ask.agentId()).as("손자의 질문은 손자 에이전트의 이름표를 단다").isEqualTo(helper.id());
            assertThat(ask.state()).isEqualTo(AskState.OPEN);
        });
        assertThat(lineState(origin, workId)).as("손자의 열린 질문이 있는 부모 줄은 확인 필요다").isEqualTo(SubtaskLineState.NEEDS_ACTION);
        long messagesBefore = messages.count();

        answer(origin, workId, asked.id(), "국민카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 차례로 이어 가 끝난다");
        List<HermesRunCommand> grandchildRuns = runsIn(asked.hermesSessionId());
        assertThat(grandchildRuns).hasSize(2);
        assertThat(grandchildRuns.get(1).input())
            .contains("사람이 질문 카드에 답했다").contains("결제 카드: 국민카드").doesNotContain("[부모]");
        List<HermesRunCommand> parentRuns = runsIn(row(workId, 0).runtimeSessionId());
        assertThat(parentRuns).hasSize(2);
        assertThat(parentRuns.get(1).input()).contains("맡긴 실행(도우미)이 답을 받아 이어 간 결과").contains("다른 답")
            .doesNotContain("결제 카드: 국민카드");
        assertThat(stub().received().indexOf(grandchildRuns.get(1))).isLessThan(stub().received().indexOf(parentRuns.get(1)));

        AgentExecution resumed = executions.findAll().stream()
            .filter(e -> e.hermesSessionId().equals(asked.hermesSessionId()) && !e.id().equals(asked.id()))
            .findFirst().orElseThrow();
        assertThat(resumed.parentExecutionId()).as("손자 이어 가기의 부모는 물은 손자의 부모다").isEqualTo(parentRun.id());
        AgentExecution result = executions.findById(row(workId, 0).resultExecutionId()).orElseThrow();
        assertThat(result.parentExecutionId()).as("하위 작업은 자신의 실행으로 끝난다").isEqualTo(origin.id());
        assertThat(messages.count()).isEqualTo(messagesBefore);

        // 제출하기 전에 멈춘 시도는 답을 보지 못했으므로 이어 간 것으로 세지 않는다
        Instant answeredAt = jdbc.queryForObject("SELECT ask_answered_at FROM agent_execution WHERE id = ?", Timestamp.class, asked.id())
            .toInstant();
        Long subtaskId = row(workId, 0).id();
        assertThat(subtaskExecutions.countStartedInSessionSince(subtaskId, asked.hermesSessionId(), answeredAt)).isEqualTo(1);
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED', submitted_at = NULL WHERE id = ?", resumed.id());
        assertThat(subtaskExecutions.countStartedInSessionSince(subtaskId, asked.hermesSessionId(), answeredAt)).isZero();
    }


    @Test
    @DisplayName("두 손자가 물으면 하나만 답해서는 다시 돌지 않고, 둘 다 답하면 먼저 답한 손자부터 이어 간 뒤 부모가 둘의 결과를 받는다")
    void waitsForAllAnswersAndResumesInAnswerOrder() throws Exception {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step(held("[부모2]")));
        AgentExecution parentRun = parentRun(workId);
        AgentExecution first = askingGrandchild(parentRun, "[손자A]");
        AgentExecution second = askingGrandchild(parentRun, "[손자B]");
        release("[부모2]");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        answer(origin, workId, second.id(), "현대카드");
        scheduler.sweepOnce();
        assertThat(row(workId, 0).status()).as("열린 질문이 남으면 다시 줄 서지 않는다").isEqualTo(SubtaskStatus.PAUSED);
        answer(origin, workId, first.id(), "국민카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "두 손자와 부모가 이어 가 끝난다");
        HermesRunCommand secondResume = runsIn(second.hermesSessionId()).get(1);
        HermesRunCommand firstResume = runsIn(first.hermesSessionId()).get(1);
        HermesRunCommand parentResume = runsIn(row(workId, 0).runtimeSessionId()).get(1);
        assertThat(secondResume.input()).contains("결제 카드: 현대카드").doesNotContain("국민카드");
        assertThat(firstResume.input()).contains("결제 카드: 국민카드").doesNotContain("현대카드");
        List<HermesRunCommand> received = stub().received();
        assertThat(received.indexOf(secondResume)).as("먼저 답한 손자부터").isLessThan(received.indexOf(firstResume));
        assertThat(received.indexOf(firstResume)).isLessThan(received.indexOf(parentResume));
        assertThat(parentResume.input().split("맡긴 실행\\(도우미\\)이 답을 받아 이어 간 결과", -1)).hasSize(3);
    }


    @Test
    @DisplayName("손자 이어 가기의 첫 시도가 Hermes 바쁨이면 다음 시도도 같은 손자 session 에 답을 보낸다")
    void retriesGrandchildAfterHermesBusy() throws Exception {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step(held("[부모3]")));
        AgentExecution asked = askingGrandchild(parentRun(workId), "[손자3]");
        release("[부모3]");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        stub().willFail(new ApiException(ErrorCode.HERMES_BUSY, "busy"));
        answer(origin, workId, asked.id(), "국민카드");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.WAITING && runsIn(asked.hermesSessionId()).size() == 2,
            "바빠 다시 줄 선다");

        stub().reset();
        answerByMarks();
        scheduler.sweepOnce();

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "훑기 뒤 손자와 부모가 이어 가 끝난다");
        HermesRunCommand retried = stub().received().getFirst();
        assertThat(retried.sessionId()).as("바빠 받지 못한 답을 같은 손자 session 에 다시 보낸다").isEqualTo(asked.hermesSessionId());
        assertThat(retried.input()).contains("결제 카드: 국민카드");
    }


    @Test
    @DisplayName("답을 받은 손자가 브라우저를 기다리면 차례가 왔을 때 같은 session 으로 이어 가고 부모는 끝난 결과만 받는다")
    void resumesGrandchildAfterBrowserWait() throws Exception {
        AgentExecution origin = originTurn();
        String holder = held("[브라우저를 쓰는 일]");
        Long workId = create(origin, step(held("[부모]")));
        AgentExecution parent = parentRun(workId);
        AgentExecution asked = askingGrandchild(parent, "[손자]");
        release("[부모]");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "손자가 답을 기다린다");

        Long browserWorkId = create(origin, step(holder));
        eventually(() -> submitted(holder), "브라우저를 쓰는 일이 제출된다");
        assertThat(browserTurns.refusal(parentRun(browserWorkId))).isEmpty();
        String waitingOutput = "브라우저 차례를 기다리는 중";
        String finishedOutput = "브라우저에서 확인한 최종 결과";
        String session = asked.hermesSessionId();
        stub().willAnswer(command -> {
            if (session.equals(command.sessionId()) && runsIn(session).size() == 2) {
                AgentExecution resuming = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
                assertThat(browserTurns.refusal(resuming)).contains(BrowserTurnRequests.SUBTASK_BLOCKED);
                return result(command.sessionId(), "completed", waitingOutput);
            }
            return result(command.sessionId(), "completed", session.equals(command.sessionId()) ? finishedOutput : "부모의 답");
        });
        try {
            answer(origin, workId, asked.id(), "국민카드");
            eventually(() -> row(workId, 0).status() == SubtaskStatus.BROWSER_WAIT, "답을 받은 손자가 브라우저 차례를 기다린다");
            assertThat(runsIn(parent.hermesSessionId())).hasSize(1);
            Instant answeredAt = jdbc.queryForObject("SELECT ask_answered_at FROM agent_execution WHERE id = ?", Timestamp.class, asked.id())
                .toInstant();
            assertThat(subtaskExecutions.countStartedInSessionSince(row(workId, 0).id(), session, answeredAt)).isZero();
        } finally {
            release(holder);
        }

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "차례를 받은 손자와 부모가 차례로 끝난다");
        List<HermesRunCommand> grandchildRuns = runsIn(session);
        assertThat(grandchildRuns).hasSize(3);
        assertThat(grandchildRuns.getLast().input()).contains("브라우저 차례가 왔다", "결제 카드: 국민카드");
        List<HermesRunCommand> parentRuns = runsIn(parent.hermesSessionId());
        assertThat(parentRuns).hasSize(2);
        assertThat(parentRuns.getLast().input())
            .containsOnlyOnce("맡긴 실행(도우미)이 답을 받아 이어 간 결과")
            .contains(finishedOutput)
            .doesNotContain(waitingOutput);
        List<HermesRunCommand> received = stub().received();
        assertThat(received.indexOf(grandchildRuns.getLast())).isLessThan(received.indexOf(parentRuns.getLast()));
    }


    @Test
    @DisplayName("손자 이어 가기가 실패하면 하위 작업은 실패하지 않고 부모가 실패 글을 받아 이어 간다")
    void parentReceivesGrandchildFailure() throws Exception {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step(held("[부모4]")));
        AgentExecution asked = askingGrandchild(parentRun(workId), "[손자4]");
        release("[부모4]");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        String grandchildSession = asked.hermesSessionId();
        stub().willAnswer(command -> result(
            command.sessionId(), command.sessionId().equals(grandchildSession) ? "failed" : "completed", "답"));
        answer(origin, workId, asked.id(), "국민카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "부모가 이어 가 끝난다");
        assertThat(executions.findAll().stream()
            .filter(e -> grandchildSession.equals(e.hermesSessionId()) && !e.id().equals(asked.id())))
                .singleElement().extracting(AgentExecution::status).isEqualTo(ExecutionStatus.FAILED);
        assertThat(runsIn(row(workId, 0).runtimeSessionId()).get(1).input()).contains("맡긴 실행(도우미)이 이어 가다 실패했다");
    }


    @Test
    @DisplayName("부모가 도는 동안 손자 질문에 답하면 부모가 끝날 때 멈추지 않고 손자, 부모 순으로 이어 간다")
    void answerDuringParentRunResumesGrandchild() throws Exception {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step(held("[부모5]")));
        AgentExecution asked = askingGrandchild(parentRun(workId), "[손자5]");
        answer(origin, workId, asked.id(), "국민카드");
        release("[부모5]");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 이어 가 끝난다");
        assertThat(runsIn(asked.hermesSessionId())).hasSize(2).last().extracting(HermesRunCommand::input).asString()
            .contains("결제 카드: 국민카드");
        assertThat(runsIn(row(workId, 0).runtimeSessionId())).hasSize(2).last().extracting(HermesRunCommand::input).asString()
            .contains("맡긴 실행(도우미)이 답을 받아 이어 간 결과");
    }


    @ParameterizedTest(name = "부모가 멈춘 뒤 답함 = {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("주문서 재준비 지시를 이미 받은 부모가 실행 중이든 멈췄든 손자의 새 답을 한 번만 이어 간다")
    void reopeningResumesGrandchildOnce(boolean afterPause) throws Exception {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step(held("[재준비]")));
        AgentExecution parent = parentRun(workId);
        Long subtaskId = row(workId, 0).id();
        AgentExecution asked = askingGrandchild(parent, "[도우미]");
        // 앞선 상품 카드 입력은 이미 소비했고, 결제 묶음에 주문서 재준비만 남았다.
        UUID payment = insertAction(parent.id(), origin.conversationId(), "SUCCEEDED", null, null, null);
        var attempt = new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 4, parent.startedAt().minusSeconds(1),
            "컵", "가게", List.of(), 1, 0, "카드", "집", 18900, 18900);
        var flow = PaymentFlow.submitting(new PaymentFlow.Scope(subtaskId, null), attempt).unpaid(true).withPhase(PaymentPhase.REOPENING);
        jdbc.update("UPDATE connector_action SET payment_root_id = id, payment_flow = ? WHERE public_id = ?", flow.write(), bytes(payment));
        try {
            if (afterPause) {
                release("[재준비]");
                eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "손자의 답을 기다린다");
            }
            answer(origin, workId, asked.id(), "국민카드");
            if (!afterPause) {
                release("[재준비]");
            }
            eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED && runsIn(parent.hermesSessionId()).size() == 2,
                "손자의 답을 받아 부모가 한 번 이어 간 뒤 주문서 재준비를 기다린다");
            scheduler.requestResume(dad.id(), subtaskId);
            scheduler.sweepOnce();
            assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.PAUSED);
            assertThat(runsIn(asked.hermesSessionId())).hasSize(2).last().extracting(HermesRunCommand::input).asString()
                .contains("결제 카드: 국민카드");
            assertThat(runsIn(parent.hermesSessionId())).hasSize(2).last().extracting(HermesRunCommand::input).asString()
                .contains("맡긴 실행(도우미)이 답을 받아 이어 간 결과").doesNotContain("결제 카드: 국민카드", RETRY_HEADER);
        } finally {
            scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, subtaskId);
        }
    }


    @Test
    @DisplayName("다른 일이 하위 작업 자리를 쥐어 자리가 모두 찼어도 손자 이어 가기는 멈춘 하위 작업의 자리로 돈다")
    void grandchildResumeUsesSubtaskSlot() throws Exception {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step(held("[부모6]")));
        AgentExecution asked = askingGrandchild(parentRun(workId), "[손자6]");
        release("[부모6]");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");
        Long other = create(origin, step(held("[다른일]")));
        eventually(() -> submitted("[다른일]"), "다른 일이 자리 하나를 쥔다");

        answer(origin, workId, asked.id(), "국민카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 이어 가 끝난다");
        assertThat(runsIn(asked.hermesSessionId())).hasSize(2);
        assertThat(row(other, 0).status()).isEqualTo(SubtaskStatus.RUNNING);
        release("[다른일]");
    }


    @Test
    @DisplayName("하위 작업 아래 도는 실행이 있으면 그 안의 새 실행은 지금처럼 하위 작업 자리를 하나 더 쓴다")
    void runningSubtaskStillCountsNewDescendant() {
        AgentExecution origin = originTurn();
        Long first = create(origin, step(held("[자리1]")));
        Long second = create(origin, step(held("[자리2]")));
        eventually(() -> submitted("[자리1]") && submitted("[자리2]"), "둘이 자리 둘을 쥔다");

        assertThat(store.full(dad.id(), row(first, 0).id())).as("도는 실행이 있는 하위 작업 안의 새 실행은 거절된다").isTrue();
        release("[자리1]");
        release("[자리2]");
        eventually(() -> row(first, 0).status() == SubtaskStatus.SUCCEEDED && row(second, 0).status() == SubtaskStatus.SUCCEEDED,
            "둘이 끝난다");
    }


    @Test
    @DisplayName("이어 간 손자가 다시 물으면 다시 멈추고, 그 답으로 같은 손자 session 이 한 번 더 이어 간 뒤 부모는 마지막 결과만 받는다")
    void grandchildAsksAgain() throws Exception {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step(held("[부모7]")));
        AgentExecution asked = askingGrandchild(parentRun(workId), "[손자7]");
        release("[부모7]");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        String grandchildSession = asked.hermesSessionId();
        stub().willAnswer(command -> {
            if (grandchildSession.equals(command.sessionId()) && command.input().contains("결제 카드: 국민카드")) {
                AgentExecution resuming = executions.findAll().stream()
                    .filter(e -> grandchildSession.equals(e.hermesSessionId()) && e.status() == ExecutionStatus.RUNNING)
                    .findFirst().orElseThrow();
                transactions.execute(status -> askOpening.open(resuming.id(), CARD));
                return result(command.sessionId(), "completed", "다시 물었다");
            }
            return result(command.sessionId(), "completed", "마지막 답");
        });
        answer(origin, workId, asked.id(), "국민카드");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED && runsIn(grandchildSession).size() == 2, "다시 물어 멈춘다");

        AgentExecution again = executions.findAll().stream()
            .filter(e -> grandchildSession.equals(e.hermesSessionId()) && !e.id().equals(asked.id()))
            .findFirst().orElseThrow();
        assertThat(view(origin, again.id()).state()).isEqualTo(AskState.OPEN);
        assertThat(lineState(origin, workId)).isEqualTo(SubtaskLineState.NEEDS_ACTION);
        answer(origin, workId, again.id(), "현대카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 이어 가 끝난다");
        assertThat(runsIn(grandchildSession)).hasSize(3).last().extracting(HermesRunCommand::input).asString().contains("결제 카드: 현대카드");
        String parentInput = runsIn(row(workId, 0).runtimeSessionId()).get(1).input();
        assertThat(parentInput).contains("마지막 답").doesNotContain("다시 물었다");
    }


    @ParameterizedTest(name = "부모가 멈춘 뒤 답함={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("한 번 실패해 다시 한 부모가 목표를 이루지 못했다고 보고하고 끝나도, 손자의 질문에 답해 이어 갈 때는 다시 하기 안내 없이 손자의 결과만 받는다")
    void resumesRetriedParentWithoutRetryNote(boolean paused) throws Exception {
        AgentExecution origin = originTurn();
        String mark = held("[다시 한 부모]");
        failFirstRun(mark);
        Long workId = create(origin, step(mark));
        AgentExecution parent = retriedRun(workId);
        AgentExecution asked = askingGrandchild(parent, "[손자9]");
        assertThat(works.recordReport(dad.id(), parent.id(), unachieved()).kind()).isEqualTo(ReportOutcome.Kind.SAVED);

        if (paused) {
            release(mark);
            eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "손자의 답을 기다린다");
            answer(origin, workId, asked.id(), "국민카드");
        } else {
            answer(origin, workId, asked.id(), "국민카드");
            release(mark);
        }

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 이어 가 끝난다");
        List<HermesRunCommand> parentRuns = runsIn(parent.hermesSessionId());
        assertThat(parentRuns).hasSize(3);
        assertThat(parentRuns.get(1).input()).as("실패해 다시 하는 시도").contains(RETRY_HEADER, "오류 코드 FAILED");
        assertThat(parentRuns.get(2).input()).as("손자의 결과를 받아 이어 가는 시도").contains("맡긴 실행(도우미)이 답을 받아 이어 간 결과")
            .doesNotContain(RETRY_HEADER, "다른 방법으로", "손자의 답을 기다린다고 보고했다", UNCONFIRMED_PAYMENT);
    }


    @ParameterizedTest(name = "앞서 한 번 실패함={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("결과를 모르는 결제가 있는 채 손자의 질문에 답해 이어 가면, 다시 한 횟수와 상관없이 손자와 부모가 다시 결제하거나 구매하지 말라는 안내를 받는다")
    void tellsUnconfirmedPaymentToResumedRuns(boolean retried) throws Exception {
        AgentExecution origin = originTurn();
        String mark = held("[결제한 부모]");
        if (retried) {
            failFirstRun(mark);
        }
        Long workId = create(origin, step(mark));
        AgentExecution parent = retried ? retriedRun(workId) : parentRun(workId);
        AgentExecution asked = askingGrandchild(parent, "[손자10]");
        UUID payment = insertAction(parent.id(), origin.conversationId(), "UNKNOWN", null, null, null);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("UPDATE connector_action SET risk = 'FINANCIAL', executed_at = ?, acknowledged_at = ? WHERE public_id = ?", now, now, bytes(payment));
        assertThat(works.recordReport(dad.id(), parent.id(), unachieved()).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "손자의 답을 기다린다");

        answer(origin, workId, asked.id(), "국민카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 이어 가 끝난다");
        assertThat(runsIn(parent.hermesSessionId()).getFirst().input()).as("처음 시작하는 시도").doesNotContain(UNCONFIRMED_PAYMENT);
        assertThat(runsIn(asked.hermesSessionId()).getLast().input()).as("이어 가는 손자")
            .containsSubsequence(UNCONFIRMED_PAYMENT, "구매나 결제 결과를 모른다", "결제 카드: 국민카드");
        assertThat(runsIn(parent.hermesSessionId()).getLast().input()).as("이어 가는 부모")
            .containsSubsequence(UNCONFIRMED_PAYMENT, "구매나 결제 결과를 모른다", "맡긴 실행(도우미)이 답을 받아 이어 간 결과").doesNotContain(RETRY_HEADER);
    }


    @Test
    @DisplayName("손자의 결과를 받아 이어 간 부모가 오류로 끝나 다시 하면, 앞서 손자가 이어 갔어도 다시 하기 안내를 받는다")
    void retriesParentFailedAfterGrandchildResume() throws Exception {
        AgentExecution origin = originTurn();
        String mark = held("[뒤에 실패할 부모]");
        Long workId = create(origin, step(mark));
        AgentExecution parent = parentRun(workId);
        AgentExecution asked = askingGrandchild(parent, "[손자11]");
        String session = parent.hermesSessionId();
        stub().willAnswer(command -> result(
            command.sessionId(), session.equals(command.sessionId()) && runsIn(session).size() == 2 ? "failed" : "completed", "답"));
        // 도는 동안 답하면 멈추지 않아, 손자가 이어 간 뒤의 실패도 멈춘 시각으로 가릴 수 없다
        answer(origin, workId, asked.id(), "국민카드");
        release(mark);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "실패한 부모가 다시 해 끝난다");
        List<HermesRunCommand> parentRuns = runsIn(session);
        assertThat(parentRuns).hasSize(3);
        assertThat(parentRuns.get(1).input()).contains("맡긴 실행(도우미)이 답을 받아 이어 간 결과").doesNotContain(RETRY_HEADER);
        assertThat(parentRuns.get(2).input()).contains(RETRY_HEADER, "오류 코드 FAILED");
    }


    @ParameterizedTest(name = "다시 물음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("부모가 오류로 끝난 뒤 먼저 이어 간 손자가 다시 묻거나 브라우저 차례를 기다려 멈춰도, 다시 하는 부모는 못 한 까닭을 받는다")
    void retriesFailedParentAfterGrandchildPauses(boolean asksAgain) throws Exception {
        AgentExecution origin = originTurn();
        String mark = held("[도는 중 실패할 부모]");
        stub().willAnswer(command -> {
            String input = instructionOf(command.input());
            gates.entrySet().stream().filter(gate -> input.contains(gate.getKey())).forEach(gate -> await(gate.getValue()));
            return result(command.sessionId(), input.contains(mark) ? "failed" : "completed", "절반까지 한 답");
        });
        Long workId = create(origin, step(mark));
        AgentExecution parent = parentRun(workId);
        AgentExecution asked = askingGrandchild(parent, "[손자12]");
        String holder = held("[차례를 쥔 일]");
        if (!asksAgain) {
            Long holding = create(origin, step(holder));
            eventually(() -> submitted(holder), "브라우저를 쓰는 일이 제출된다");
            assertThat(browserTurns.refusal(parentRun(holding))).isEmpty();
        }
        String session = asked.hermesSessionId();
        stub().willAnswer(command -> {
            if (session.equals(command.sessionId()) && runsIn(session).size() == 2) {
                AgentExecution resuming = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
                if (asksAgain) {
                    transactions.execute(status -> askOpening.open(resuming.id(), CARD));
                } else {
                    assertThat(browserTurns.refusal(resuming)).contains(BrowserTurnRequests.SUBTASK_BLOCKED);
                }
                return result(command.sessionId(), "completed", "멈춘 답");
            }
            return result(command.sessionId(), "completed", "마지막 답");
        });

        answer(origin, workId, asked.id(), "국민카드");
        release(mark);
        SubtaskStatus stopped = asksAgain ? SubtaskStatus.PAUSED : SubtaskStatus.BROWSER_WAIT;
        eventually(() -> row(workId, 0).status() == stopped, "실패한 부모보다 먼저 이어 간 손자가 멈춘다");
        assertThat(runsIn(parent.hermesSessionId())).as("부모는 아직 다시 하지 않았다").hasSize(1);
        if (asksAgain) {
            answer(origin, workId, row(workId, 0).currentExecutionId(), "현대카드");
        }
        release(holder);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자가 끝나고 부모가 다시 해 끝난다");
        List<HermesRunCommand> parentRuns = runsIn(parent.hermesSessionId());
        assertThat(parentRuns).hasSize(2);
        assertThat(parentRuns.getLast().input()).contains(RETRY_HEADER, "오류 코드 FAILED");
    }


    @Test
    @DisplayName("첫 실행이 오류로 끝난 부모를 다시 할 때, 그 사이 답을 받아 이어 간 손자의 결과를 처음 지시와 못 한 까닭과 함께 받는다")
    void retriedFirstRunReceivesGrandchildResult() throws Exception {
        AgentExecution origin = originTurn();
        String mark = held("[첫 실행이 실패할 부모]");
        failing.add(mark);
        Long workId = create(origin, step(mark));
        AgentExecution parent = parentRun(workId);
        AgentExecution asked = askingGrandchild(parent, "[손자13]");
        stub().willAnswer(command -> result(command.sessionId(), "completed",
            asked.hermesSessionId().equals(command.sessionId()) ? "국민카드 내역만 골랐다" : "마지막 답"));

        answer(origin, workId, asked.id(), "국민카드");
        release(mark);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자가 먼저 이어 가고 부모가 다시 해 끝난다");
        assertThat(runsIn(asked.hermesSessionId())).as("손자는 한 번만 이어 간다").hasSize(2);
        List<HermesRunCommand> parentRuns = runsIn(parent.hermesSessionId());
        assertThat(parentRuns).hasSize(2);
        assertThat(parentRuns.getLast().input()).contains(mark, RETRY_HEADER, "오류 코드 FAILED")
            .containsSubsequence("맡긴 실행(도우미)이 답을 받아 이어 간 결과", "국민카드 내역만 골랐다");
    }


    @ParameterizedTest(name = "실패한 뒤 카드를 다시 펼침 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("한 번 다시 한 부모가 로그인 카드와 손자의 질문을 남기고 실패한 뒤, 이어 간 손자가 다시 물어 또 멈춰도, 로그인을 마치고 이어 가는 부모는 다시 하기 안내를 받지 않는다. 그 사이 카드를 다시 펼쳐 넘긴 시각이 바뀌어도 같다")
    void resumesParentAfterLoginWithoutRetryNoteWhenGrandchildPausesAgain(boolean reopened) throws Exception {
        AgentExecution origin = originTurn();
        String mark = held("[로그인을 기다릴 부모]");
        stub().willAnswer(command -> {
            String input = instructionOf(command.input());
            gates.entrySet().stream().filter(gate -> input.contains(gate.getKey()) && (!gate.getKey().equals(mark) || input.contains(RETRY_HEADER)))
                .forEach(gate -> await(gate.getValue()));
            return result(command.sessionId(), input.contains(mark) && !command.input().contains(RESULT_ANSWER) ? "failed" : "completed", "절반까지 한 답");
        });
        Long workId = create(origin, step(mark));
        AgentExecution parent = retriedRun(workId);
        AgentExecution asked = askingGrandchild(parent, "[손자14]");
        UUID login = insertAction(parent.id(), origin.conversationId(), null, "LOGIN", null, null);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인과 손자의 답을 기다린다");
        String session = asked.hermesSessionId();
        stub().willAnswer(command -> {
            if (session.equals(command.sessionId()) && runsIn(session).size() == 2) {
                Long resuming = row(workId, 0).currentExecutionId();
                transactions.execute(status -> askOpening.open(resuming, CARD));
            }
            return result(command.sessionId(), "completed", "이어 간 답");
        });

        if (reopened) {
            transactions.execute(status -> actions.touchHandoff(actions.findByPublicId(login).orElseThrow().id(), Instant.now()));
        }
        loggedIn(login);
        buttons.close(dad, origin.conversationId(), login, HandoffCloseOutcome.DONE);
        answer(origin, workId, asked.id(), "국민카드");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED && runsIn(session).size() == 2, "이어 간 손자가 다시 묻는다");
        answer(origin, workId, row(workId, 0).currentExecutionId(), "현대카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자가 끝나고 부모가 이어 가 끝난다");
        List<HermesRunCommand> parentRuns = runsIn(parent.hermesSessionId());
        assertThat(parentRuns).hasSize(3);
        assertThat(parentRuns.getLast().input()).contains(HandoffNeed.LOGIN.done(), "맡긴 실행(도우미)이 답을 받아 이어 간 결과")
            .doesNotContain(RETRY_HEADER, "오류 코드 FAILED");
    }


    /** 부모의 첫 시도만 실패로 끝난다. 다시 하는 시도와 손자는 표지의 문이 열리면 답한다. */
    private void failFirstRun(String mark) {
        stub().willAnswer(command -> {
            String input = instructionOf(command.input());
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            if (input.contains(mark) && !input.contains(RETRY_HEADER)) {
                return result(command.sessionId(), "failed", "절반까지 한 답");
            }
            gates.entrySet().stream().filter(gate -> input.contains(gate.getKey())).forEach(gate -> await(gate.getValue()));
            return result(command.sessionId(), "completed", "다른 답");
        });
    }


    /** 실패한 첫 시도 뒤에 다시 도는 부모의 실행이다. */
    private AgentExecution retriedRun(Long workId) {
        eventually(() -> runsIn(row(workId, 0).runtimeSessionId()).size() == 2, "실패한 부모가 다시 돈다");
        return parentRun(workId);
    }


    private static SubtaskReport unachieved() {
        return new SubtaskReport(null, null, "손자의 답을 기다린다고 보고했다", List.of(), null, null, null, null, false, false);
    }


    /** 하위 작업이 시작해 붙은 자신의 실행이다. */
    private AgentExecution parentRun(Long workId) {
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        return executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
    }


    @Test
    @DisplayName("답을 받아 이어 가는 손자가 연결이 필요 없다고 보고하면 자기 카드만 닫고, 하위 작업이 남긴 앞 보고를 덮지 않는다")
    void resumedGrandchildReportDoesNotReplaceParentReport() throws Exception {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step(held("[부모8]")));
        AgentExecution parentRun = parentRun(workId);
        AgentExecution asked = askingGrandchild(parentRun, "[손자8]");
        assertThat(works.recordReport(dad.id(), parentRun.id(), report("하위 작업의 보고")).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
        String before = row(workId, 0).reportText();
        release("[부모8]");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "손자의 질문으로 멈춘다");

        String session = asked.hermesSessionId();
        List<ReportOutcome.Kind> kinds = new CopyOnWriteArrayList<>();
        AtomicReference<UUID> card = new AtomicReference<>();
        AtomicReference<String> during = new AtomicReference<>();
        stub().willAnswer(command -> {
            if (session.equals(command.sessionId())) {
                AgentExecution resumed = executions.findAll().stream()
                    .filter(e -> session.equals(e.hermesSessionId()) && e.status() == ExecutionStatus.RUNNING)
                    .findFirst().orElseThrow();
                kinds.add(works.recordReport(dad.id(), resumed.id(), report("이어 간 손자의 보고")).kind());
                card.set(insertAction(resumed.id(), origin.conversationId(), null, "CONNECTION", null, null));
                kinds.add(works.recordReport(dad.id(), resumed.id(), report("이어 간 손자의 보고"), true).kind());
                during.set(row(workId, 0).reportText());
            }
            return result(command.sessionId(), "completed", "이어 간 답");
        });
        answer(origin, workId, asked.id(), "국민카드");

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 이어 가 끝난다");
        assertThat(kinds).containsExactly(ReportOutcome.Kind.NOT_SUBTASK, ReportOutcome.Kind.CONNECTION_CLOSED);
        assertThat(during.get()).as("하위 작업의 앞 보고가 그대로다").isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card.get())))
            .isEqualTo("NOT_NEEDED");
    }


    private static SubtaskReport report(String summary) {
        return new SubtaskReport(null, null, summary, List.of(), null, null, null, null);
    }


    @Test
    @DisplayName("다른 에이전트에게 맡기면 하위 작업 안이든 밖이든 필요 없는 연결 카드를 스스로 닫으라는 안내가 맡기는 글 끝에 붙고, 하위 작업 자신에게는 붙지 않는다")
    void delegationCarriesConnectionNote() throws Exception {
        String note = "agent_report 를 summary 와 connection_not_needed true 로 한 번 부른다";
        AgentExecution origin = originTurn();
        String mark = held("[안내부모]");
        Long workId = create(origin, step(mark));
        eventually(() -> submitted(mark), "하위 작업이 제출된다");
        AgentExecution parent = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
        String outside = "fos-" + UUID.randomUUID();

        delegations.delegate(dad, parent, DelegationKey.of(parent.profileName(), outside, outside, "call_in"), HELPER, "[안쪽] 을 한다", null);
        delegations.delegate(dad, origin, DelegationKey.of(origin.profileName(), outside, outside, "call_out"), HELPER, "[바깥쪽] 을 한다", null);

        eventually(() -> submitted("[안쪽]") && submitted("[바깥쪽]"), "둘 다 제출된다");
        assertThat(inputWith("[안쪽]")).startsWith("[안쪽] 을 한다").contains(note);
        assertThat(inputWith("[바깥쪽]")).startsWith("[바깥쪽] 을 한다").contains(note);
        assertThat(inputWith(mark)).doesNotContain(note);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "하위 작업이 끝난다");
    }


    private String inputWith(String mark) {
        return stub().received().stream().map(HermesRunCommand::input).filter(input -> input.contains(mark)).findFirst().orElseThrow();
    }


    /** 부모 실행이 도우미에게 맡긴 손자가 질문을 열고 끝날 때까지 돌린다. */
    private AgentExecution askingGrandchild(AgentExecution parent, String mark) throws Exception {
        held(mark);
        String session = "fos-" + UUID.randomUUID();
        DelegationKey key = DelegationKey.of(parent.profileName(), session, session, "call_" + UUID.randomUUID());
        Future<DelegationResult> grandchild = pool.submit(() -> delegations.delegate(dad, parent, key, HELPER, mark + " 를 한다", null));
        eventually(() -> submitted(mark), "손자가 제출된다");
        AgentExecution asked = executions.findAll().stream()
            .filter(e -> parent.id().equals(e.parentExecutionId()) && helper.id().equals(e.agentId()) && e.status() == ExecutionStatus.RUNNING)
            .filter(e -> stub().received().stream().anyMatch(c -> c.sessionId().equals(e.hermesSessionId()) && c.input().contains(mark)))
            .findFirst().orElseThrow();
        assertThat(Boolean.TRUE.equals(transactions.execute(status -> askOpening.open(asked.id(), CARD)))).isTrue();
        release(mark);
        assertThat(grandchild.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS).accepted()).isTrue();
        return executions.findById(asked.id()).orElseThrow();
    }


    private void answer(AgentExecution origin, Long workId, Long askId, String choice) {
        answers.answer(dad.id(), origin.conversationId(), workId, askId, List.of(List.of(choice)));
    }


    private DelegatedAskView view(AgentExecution origin, Long askId) {
        return asks.views(List.of(askId), works.of(dad.id(), origin.conversationId())).getFirst();
    }


    private SubtaskLineState lineState(AgentExecution origin, Long workId) {
        return cards.cards(dad, origin.conversationId()).cards().stream()
            .filter(card -> workId.equals(card.workId()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("일 카드가 없다"))
            .subtasks().getFirst().state();
    }


    private List<HermesRunCommand> runsIn(String sessionId) {
        return stub().received().stream().filter(command -> sessionId.equals(command.sessionId())).toList();
    }
}
