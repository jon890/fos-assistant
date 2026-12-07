package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.orchestration.application.AgentDelegationService;
import com.bifos.assistant.orchestration.application.DelegatedAsks;
import com.bifos.assistant.orchestration.application.SessionOwnerResolver;
import com.bifos.assistant.orchestration.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.domain.AskContent;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BackendIntegrationTest
@OverrideProperties({"assistant.delegation-wake.enabled=true", "assistant.user-execution.max-running=4"})
class PromotedDelegatedAskTest extends SubtaskTestSupport {

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    DelegatedAsks asks;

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

    private final CountDownLatch finishDelegations = new CountDownLatch(1);


    @AfterEach
    void clean() {
        finishDelegations.countDown();
        subtasks.findAll().stream().filter(row -> !row.status().terminal()).forEach(row -> scheduler.stopSubtask(dad.id(), row.conversationId(), row.workId(), row.id()));
        jdbc.update("DELETE FROM notification WHERE user_id = ?", dad.id());
    }


    @Test
    @DisplayName("예약 작업의 손자가 물으면 가장 바깥 위임이 일로 올라가고, 답을 받아 손자와 부모가 차례로 이어 간다")
    void scheduledGrandchildResumesOutsideOldTree() {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", origin.id());
        Agent helper = agents.save(Agent.of("ask-helper", "도우미", "ask-helper", "http://agent-runtime.test/p/helper",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        stub().beforeAwait(() -> await(finishDelegations));
        AgentExecution parent = delegate(origin, worker, "가계부를 정리한다");
        AgentExecution grandchild = delegate(parent, helper, "카드 내역을 확인한다");
        AskContent question = AskContent.of(List.of(new AskContent.Question(
            "결제 카드", "어느 카드를 쓸까요?", "결제 내역에 카드가 둘이에요", false, List.of(), null)));

        assertThat(asks.ask(dad.id(), grandchild.id(), question)).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask work = subtasks.findAll().getFirst();
        assertThat(work.promoted()).isTrue();
        assertThat(work.currentExecutionId()).isEqualTo(parent.id());
        assertThat(work.correlationSessionId()).isEqualTo(parent.hermesSessionId());
        assertThat(executions.findById(grandchild.id()).orElseThrow().subtaskId()).isEqualTo(work.id());
        assertThat(asks.memoryReadOnly(grandchild.id(), origin.id())).isTrue();

        finishDelegations.countDown();
        eventually(() -> row(work.id(), 0).status() == SubtaskStatus.PAUSED, "답을 기다린다");
        answers.answer(dad.id(), work.conversationId(), work.id(), grandchild.id(), List.of(List.of("국민카드")));

        eventually(() -> row(work.id(), 0).status() == SubtaskStatus.SUCCEEDED, "손자와 부모가 이어 간 뒤 끝난다");
        AgentExecution resumed = executions.findAll().stream()
            .filter(execution -> grandchild.hermesSessionId().equals(execution.hermesSessionId()) && !grandchild.id().equals(execution.id()))
            .findFirst().orElseThrow();
        AgentExecution result = executions.findById(row(work.id(), 0).resultExecutionId()).orElseThrow();
        assertThat(resumed.parentExecutionId()).isNull();
        assertThat(result.parentExecutionId()).isNull();
        assertThat(owners.unattendedTree(resumed)).isFalse();
        assertThat(asks.memoryReadOnly(resumed.id(), resumed.treeRootId())).isTrue();
        assertThat(result.hermesSessionId()).isEqualTo(parent.hermesSessionId());
        List<HermesRunCommand> sent = stub().received();
        assertThat(sent).anySatisfy(command -> {
            assertThat(command.sessionId()).isEqualTo(grandchild.hermesSessionId());
            assertThat(command.input()).contains("결제 카드: 국민카드").doesNotContain("앞으로도 쓸 선택");
        });
        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains(RESULT_ANSWER)),
            "완료 결과를 비서가 따로 전한다");
        HermesRunCommand delivered = stub().received().stream().filter(command -> command.input().contains(RESULT_ANSWER)).findFirst().orElseThrow();
        assertThat(delivered.instructions()).doesNotContain("# 기억");
        Long resultAttempt = deliveries.byWork(work.conversationId()).get(work.id()).lastAttemptExecutionId();
        assertThat(asks.memoryReadOnly(resultAttempt, resultAttempt)).as("비서가 결과를 전하는 동안도 기억 쓰기를 막는다").isTrue();
        assertThat(sent).anySatisfy(command -> {
            assertThat(command.sessionId()).isEqualTo(parent.hermesSessionId());
            assertThat(command.input()).contains("맡긴 실행(도우미)이 답을 받아 이어 간 결과");
        });
    }


    private AgentExecution delegate(AgentExecution origin, Agent target, String task) {
        DelegationKey key = DelegationKey.of(origin.profileName(), origin.hermesSessionId(), origin.hermesSessionId(), UUID.randomUUID().toString());
        var delegated = delegations.delegate(dad, origin, key, target.code(), task);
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
                assertThat(asks.ask(dad.id(), parent.id(), question)).isEqualTo(AskOutcome.OPENED);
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
