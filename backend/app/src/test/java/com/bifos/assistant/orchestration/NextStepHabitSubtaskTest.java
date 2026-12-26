package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.subtask.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
    DelegatedAskOpening askOpening;

    @Autowired
    DelegatedAskAnswers answers;

    @Autowired
    MemoryService memoryService;

    @Autowired
    WorkDelegations works;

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

        assertThat(askOpening.ask(dad.id(), grandchild.id(), cardQuestion())).isEqualTo(AskOutcome.OPENED);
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


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("사람이 맡긴 열린 일에 더한 하위 작업은, 예약 지시를 다시 시도한 답이 더했으면 습관 문서를 받지 않고 사람의 답이 더했으면 받는다")
    void addedSubtaskFollowsEditingExecution(boolean retriedSchedule) {
        AgentExecution human = origin(false);
        Long workId = create(human, step(held("장부일")));
        eventually(() -> submitted("장부일"), "사람이 맡긴 하위 작업이 돈다");

        assertThat(edit(editor(retriedSchedule), workStep("더한일", null, List.of()), workId)).isTrue();
        eventually(() -> submitted("더한일"), "더한 하위 작업이 돈다");
        release("장부일");
        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains(RESULT_ANSWER)), "맡긴 일의 결과를 전한다");

        assertThat(receivedHabit("장부일")).as("사람이 맡긴 하위 작업").containsOnly(true);
        assertThat(receivedHabit("더한일")).as("더한 하위 작업").containsOnly(!retriedSchedule);
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).as("결과 답")
            .allSatisfy(command -> assertThat(command.instructions().contains(HABIT)).isEqualTo(!retriedSchedule));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("사람이 맡긴 두 단계 가운데 첫 단계의 질문에, 예약 지시를 다시 시도한 답이 대신 답하면 그 결과를 받는 뒤 단계까지 습관 문서를 받지 않고, 사람의 답이면 모두 받는다")
    void dependentsFollowAnsweringTurn(boolean retriedSchedule) {
        AgentExecution human = origin(false);
        Long workId = create(human, step(held("고르기")), step("보관하기", 0), step(held("다른일")));
        eventually(() -> submitted("고르기") && row(workId, 0).currentExecutionId() != null, "첫 단계가 돈다");
        Long askId = row(workId, 0).currentExecutionId();
        assertThat(askOpening.ask(dad.id(), askId, cardQuestion())).isEqualTo(AskOutcome.OPENED);
        ChatMessage said = messages.save(ChatMessage.fromUser(human.conversationId(), dad.id(), "국민카드로 해 줘", Instant.now().plusSeconds(1)));

        assertThat(answers.reply(dad.id(), human.conversationId(), said.id(), new RunOrigin(retriedSchedule, false, false), workId, askId, List.of(List.of("국민카드")))).isTrue();
        release("고르기");
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "첫 단계가 답을 받아 끝나고 뒤 단계도 끝난다");

        assertThat(receivedHabit("보관하기")).as("첫 단계의 결과를 받는 뒤 단계").containsOnly(!retriedSchedule);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::unattendedEdit)
            .as("이어지지 않는 줄은 그대로다").containsExactly(retriedSchedule, retriedSchedule, false);
        release("다른일");
    }


    @Test
    @DisplayName("예약 지시를 다시 시도한 답이 다시 하게 한 줄을 시작하지 못해 사람이 맡긴 옛 실행만 남아도, 결과 답은 습관 문서를 받지 않는다")
    void resultFollowsEditorWhenRedoneSubtaskCannotStart() {
        Agent other = agents.save(Agent.of("habit-other", "다른 담당", "habit-other", "http://agent-runtime.test/p/other",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        AgentExecution human = origin(false);
        Long workId = create(human, new NewSubtask("첫일 이름", other.id(), "첫일 를 한다", List.of()), step(held("남은일")));
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED && submitted("남은일"), "첫 줄이 끝난다");
        DelegatedSubtask first = row(workId, 0);
        WorkStep redo = new WorkStep("고친일", "고친일 이름", other.code(), "고친일 를 한다", List.of(), List.of(row(workId, 1).id()), first.id());

        assertThat(edit(editor(true), redo, workId)).isTrue();
        jdbc.update("UPDATE agent SET enabled = FALSE WHERE id = ?", other.id());
        release("남은일");
        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains(RESULT_ANSWER)), "맡긴 일의 결과를 전한다");

        assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.FAILED);
        assertThat(row(workId, 0).currentExecutionId()).as("사람이 맡긴 옛 실행").isEqualTo(first.currentExecutionId());
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).as("결과 답")
            .allSatisfy(command -> assertThat(command.instructions()).doesNotContain(HABIT));
    }


    @Test
    @DisplayName("예약 작업에서 나온 일에 사람의 답이 하위 작업을 더하거나 다시 하게 해도, 처음 맡긴 쪽이 예약이라 습관 문서를 받지 않는다")
    void humanEditKeepsScheduledOrigin() {
        AgentExecution scheduled = origin(true);
        Long workId = create(scheduled, step("첫일"), step(held("장부일")));
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED && submitted("장부일"), "첫 줄이 끝나고 다음 줄이 돈다");
        AgentExecution human = editor(false);

        assertThat(edit(human, workStep("더한일", null, List.of()), workId)).isTrue();
        assertThat(edit(human, workStep("고친일", row(workId, 0).id(), List.of()), workId)).isTrue();
        eventually(() -> submitted("더한일") && submitted("고친일"), "더한 줄과 고친 줄이 돈다");
        release("장부일");
        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains(RESULT_ANSWER)), "맡긴 일의 결과를 전한다");

        assertThat(receivedHabit("더한일")).as("더한 하위 작업").containsOnly(false);
        assertThat(receivedHabit("고친일")).as("다시 하는 하위 작업").containsOnly(false);
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).as("결과 답")
            .allSatisfy(command -> assertThat(command.instructions()).doesNotContain(HABIT));
    }


    @Test
    @DisplayName("예약 지시를 다시 시도한 답이 사람의 하위 작업을 다시 하게 하면 그 줄과 뒤에 이어지는 줄은 습관 문서를 받지 않고, 고치지 않은 줄은 그대로 받는다")
    void redoneSubtasksFollowEditingExecution() {
        AgentExecution human = origin(false);
        Long workId = create(human, step("첫일"), step("뒷일", 0), step(held("남은일")), step("마지막일", 2));
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED && submitted("남은일"), "앞 두 줄이 끝난다");
        assertThat(receivedHabit("뒷일")).containsOnly(true);
        AgentExecution editor = editor(true);
        stub().reset();
        answerByMarks();

        assertThat(edit(editor, workStep("고친일", row(workId, 0).id(), List.of()), workId)).isTrue();
        eventually(() -> submitted("고친일") && submitted("뒷일"), "고친 줄과 뒤 줄이 다시 돈다");

        assertThat(receivedHabit("고친일")).as("고친 줄").containsOnly(false);
        assertThat(receivedHabit("뒷일")).as("뒤에 이어지는 줄").containsOnly(false);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::unattendedEdit).containsExactly(true, true, false, false);
        assertThat(receivedViewOnly("고친일")).as("사용자가 보는 답이 고친 줄은 보기만 하는 기준을 받지 않는다").containsOnly(false);
        release("남은일");
        eventually(() -> submitted("마지막일"), "고치지 않은 줄이 고친 뒤에 시작한다");
        assertThat(receivedHabit("마지막일")).as("고치지 않은 줄").containsOnly(true);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("보기만 하는 답이 사람의 하위 작업을 다시 하게 하면 그 줄과 뒤 줄, 결과 답이 보기만 하고, 단추로 연 살펴보기에서 이어 간 답이 고치면 모두 기준을 받지 않는다")
    void redoneSubtasksFollowViewOnlyEditor(boolean viewOnly) {
        AgentExecution human = origin(false);
        Long workId = create(human, step("첫일"), step("뒷일", 0), step(held("남은일")));
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED && submitted("남은일"), "앞 두 줄이 끝난다");
        AgentExecution editor = editor(true);
        jdbc.update("UPDATE agent_execution SET view_only = ? WHERE id = ?", viewOnly, editor.id());
        stub().reset();
        answerByMarks();

        assertThat(edit(editor, workStep("고친일", row(workId, 0).id(), List.of()), workId)).isTrue();
        eventually(() -> submitted("고친일") && submitted("뒷일"), "고친 줄과 뒤 줄이 다시 돈다");
        release("남은일");
        eventually(() -> stub().received().stream().anyMatch(command -> command.input().contains(RESULT_ANSWER)), "맡긴 일의 결과를 전한다");

        assertThat(receivedViewOnly("고친일")).as("고친 줄").containsOnly(viewOnly);
        assertThat(receivedViewOnly("뒷일")).as("뒤에 이어지는 줄").containsOnly(viewOnly);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::viewOnlyEdit).containsExactly(viewOnly, viewOnly, false);
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).as("결과 답")
            .allSatisfy(command -> assertThat(command.instructions().contains(UnattendedInstructions.SECTION)).isEqualTo(viewOnly));
    }


    /** 그 표지의 지시로 보낸 실행마다 보기만 하는 기준을 받았는지다. */
    private List<Boolean> receivedViewOnly(String mark) {
        return stub().received().stream()
            .filter(command -> !command.input().contains(RESULT_ANSWER) && instructionOf(command.input()).contains(mark))
            .map(command -> command.instructions().contains(UnattendedInstructions.SECTION)).toList();
    }


    /** 그 표지의 지시로 보낸 실행마다 습관 문서를 받았는지다. */
    private List<Boolean> receivedHabit(String mark) {
        return stub().received().stream()
            .filter(command -> !command.input().contains(RESULT_ANSWER) && instructionOf(command.input()).contains(mark))
            .map(command -> command.instructions().contains(HABIT)).toList();
    }


    /** 열린 일을 고칠 답의 실행이다. 예약 지시를 다시 시도한 답은 무인 표시가 없고 사람이 시작하지 않은 일의 표시만 있다. */
    private AgentExecution editor(boolean retriedSchedule) {
        AgentExecution editor = originTurn();
        jdbc.update("UPDATE agent_execution SET from_unattended_work = ? WHERE id = ?", retriedSchedule, editor.id());
        return executions.findById(editor.id()).orElseThrow();
    }


    private boolean edit(AgentExecution editor, WorkStep step, Long workId) {
        return works.create(dad, editor, "edit-" + UUID.randomUUID(), List.of(step), workId, null, Map.of()).accepted();
    }


    private static WorkStep workStep(String mark, Long replaces, List<Long> afterSubtasks) {
        return new WorkStep(mark, mark + " 이름", WORKER, mark + " 를 한다", List.of(), afterSubtasks, replaces);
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
        var delegated = delegations.delegate(dad, origin, key, target.code(), task, null);
        assertThat(delegated.accepted()).as("위임 결과: %s", delegated).isTrue();
        return executions.findById(delegated.executionId()).orElseThrow();
    }
}
