package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.orchestration.application.AgentDelegationService;
import com.bifos.assistant.orchestration.application.DelegatedAsks;
import com.bifos.assistant.orchestration.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.domain.AskContent;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 맡긴 일과 질문을 올려 따로 도는 일이 이어서 할 일 습관 문서를 원래 시작한 쪽대로 받는지 본다(docs/features/proactive/next-step-habit/design.md 의 「사람이 시작한 일인지
 * 판정하기」). 모든 값은 합성이다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.delegation-wake.enabled=true", "assistant.user-execution.max-running=4"})
class NextStepHabitSubtaskTest extends SubtaskTestSupport {

    private static final String HABIT = "이어서 할 일: 장부 적기";

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    DelegatedAsks asks;

    @Autowired
    DelegatedAskAnswers answers;

    @Autowired
    MemoryService memoryService;

    private final CountDownLatch finishDelegations = new CountDownLatch(1);


    @AfterEach
    void clean() {
        finishDelegations.countDown();
        subtasks.findAll().stream().filter(row -> !row.status().terminal())
            .forEach(row -> scheduler.stopSubtask(dad.id(), row.conversationId(), row.workId(), row.id()));
        jdbc.update("DELETE FROM notification WHERE user_id = ?", dad.id());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("맡은 손자가 질문을 올린 뒤 답을 받아 이어 가는 실행과 그 결과 답은, 예약 작업이 맡겼으면 습관 문서를 받지 않고 사람이 맡겼으면 받는다")
    void promotedWorkKeepsOrigin(boolean scheduled) {
        AgentExecution origin = origin(scheduled);
        Agent helper = agents.save(Agent.of("habit-helper", "도우미", "habit-helper", "http://agent-runtime.test/p/helper",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        stub().beforeAwait(() -> await(finishDelegations));
        AgentExecution parent = delegate(origin, worker, "가계부를 정리한다");
        AgentExecution grandchild = delegate(parent, helper, "카드 내역을 확인한다");

        assertThat(asks.ask(dad.id(), grandchild.id(), cardQuestion())).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask work = subtasks.findAll().getFirst();
        finishDelegations.countDown();
        eventually(() -> row(work.id(), 0).status() == SubtaskStatus.PAUSED, "답을 기다린다");
        answers.answer(dad.id(), work.conversationId(), work.id(), grandchild.id(), List.of(List.of("국민카드")));
        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains(RESULT_ANSWER)), "비서가 결과를 전한다");

        List<HermesRunCommand> sent = stub().received();
        assertThat(sent).as("맡긴 실행 둘, 답을 받아 이어 간 실행 둘, 결과 답").hasSizeGreaterThanOrEqualTo(5);
        assertThat(sent).allSatisfy(command -> assertThat(command.instructions().contains(HABIT)).as("입력: %s", command.input()).isEqualTo(!scheduled));
        assertThat(executions.findAll()).allSatisfy(
            execution -> assertThat(execution.startedFromUnattendedWork(executions::findById)).as("실행 %d", execution.id()).isEqualTo(scheduled));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("여러 일로 맡긴 하위 작업과 그 결과 답은, 예약 작업이 맡겼으면 습관 문서를 받지 않고 사람이 맡겼으면 받는다")
    void subtasksKeepOrigin(boolean scheduled) {
        create(origin(scheduled), step(held("장부일")));
        release("장부일");
        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains(RESULT_ANSWER)), "맡긴 일의 결과를 전한다");

        assertThat(stub().received()).hasSizeGreaterThanOrEqualTo(2)
            .allSatisfy(command -> assertThat(command.instructions().contains(HABIT)).as("입력: %s", command.input()).isEqualTo(!scheduled));
    }


    /** 맡긴 쪽이 될 실행을 만들고, 그 뒤에 보낸 것만 보게 대역의 기록을 비운다. */
    private AgentExecution origin(boolean scheduled) {
        memoryService.createDocument(dad, "core", "next-step-purchase", HABIT, "구매가 끝나면 장부에 적을지 제안한다");
        AgentExecution origin = originTurn();
        if (scheduled) {
            jdbc.update("UPDATE agent_execution SET unattended = TRUE, from_unattended_work = TRUE WHERE id = ?", origin.id());
        }
        stub().reset();
        answerByMarks();
        return executions.findById(origin.id()).orElseThrow();
    }


    private static AskContent cardQuestion() {
        return AskContent.of(List.of(new AskContent.Question(
            "결제 카드", "어느 카드를 쓸까요?", "결제 내역에 카드가 둘이에요", false, List.of(), null)));
    }


    private AgentExecution delegate(AgentExecution origin, Agent target, String task) {
        DelegationKey key = DelegationKey.of(origin.profileName(), origin.hermesSessionId(), origin.hermesSessionId(), UUID.randomUUID().toString());
        var delegated = delegations.delegate(dad, origin, key, target.code(), task);
        assertThat(delegated.accepted()).as("위임 결과: %s", delegated).isTrue();
        return executions.findById(delegated.executionId()).orElseThrow();
    }
}
