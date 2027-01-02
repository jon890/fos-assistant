package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegationBrief;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentDelegateTool;
import tools.jackson.databind.json.JsonMapper;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 비서가 넘긴 하위 작업 목록을 일로 저장하고, 열린 일에 더하고, 사람이 고쳐 달라고 한 하위 작업을 같은 자리에서 다시 하는 것을 고정한다
 * (multi-task-card 설계 「맡기는 도구」, 스펙 REQ1, REQ7, DECISION32).
 */
@BackendIntegrationTest
class WorkDelegationsTest extends SubtaskTestSupport {

    @Autowired
    WorkDelegations works;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    McpAgentDelegateTool delegateTool;


    @Test
    @DisplayName("셋을 key 와 after 로 맡기면 앞 하위 작업이 먼저 저장되고 같은 요청이 다시 오면 같은 일이다")
    void savesStepsInDependencyOrderAndReplaysSameRequest() {
        AgentExecution origin = originTurn();
        List<WorkStep> steps = List.of(
            step("book", held("[D3]"), List.of("olive", "coupang")),
            step("olive", held("[D1]"), List.of()),
            step("coupang", held("[D2]"), List.of()));

        WorkCreated created = create(dad, origin, "steps-1", steps, null);
        WorkCreated again = create(dad, origin, "steps-1", steps, null);

        assertThat(created.accepted()).as("결과: %s", created).isTrue();
        assertThat(again.workId()).isEqualTo(created.workId());
        assertThat(again.subtaskIds()).isEqualTo(created.subtaskIds());
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(created.workId());
        assertThat(rows).extracting(store::name).containsExactly("[D1] 이름", "[D2] 이름", "[D3] 이름");
        assertThat(rows.get(2).dependsOn()).containsExactly(rows.get(0).id(), rows.get(1).id());
        assertThat(rows).allSatisfy(row -> assertThat(row.originExecutionId()).isEqualTo(origin.id()));
    }


    @Test
    @DisplayName("겹치는 key, 없는 after, 순환, 9개, 다른 대화의 일과 그만둔 하위 작업은 아무것도 저장하지 않고 거절한다")
    void refusesInvalidStepsWithoutSaving() {
        AgentExecution origin = originTurn();
        Long otherWork = create(dad, origin, "other", List.of(step("a", held("[O1]"), List.of())), null).workId();
        // 대화 번호에는 외래 키가 없어 같은 사용자의 다른 대화의 일로 옮겨 둔다
        jdbc.update("UPDATE delegated_subtask SET conversation_id = conversation_id + 1000000 WHERE work_id = ?", otherWork);
        long before = subtasks.count();

        assertRefused(origin, List.of(step("a", "[X]", List.of()), step("a", "[Y]", List.of())), null, Refusal.INVALID_STEPS);
        assertRefused(origin, List.of(step("a", "[X]", List.of("nope"))), null, Refusal.INVALID_STEPS);
        assertRefused(origin, List.of(step("a", "[X]", List.of("b")), step("b", "[Y]", List.of("a"))), null, Refusal.INVALID_STEPS);
        List<WorkStep> nine = IntStream.range(0, 9).mapToObj(index -> step("k" + index, "[N" + index + "]", List.of())).toList();
        WorkCreated tooMany = assertRefused(origin, nine, null, Refusal.TOO_MANY_STEPS);
        assertThat(tooMany.detail()).contains("더 크게 묶어");
        assertRefused(origin, List.of(step("a", "[X]", List.of())), otherWork, Refusal.NOT_FOUND);

        assertThat(subtasks.count()).isEqualTo(before);
    }


    @Test
    @DisplayName("하위 작업의 실행이 맡기면 일을 만들지 않고 agent_delegate 로 하나씩 맡기라고 거절한다")
    void refusesInsideSubtask() {
        AgentExecution origin = originTurn();
        Long workId = create(dad, origin, "inside", List.of(step("a", held("[I1]"), List.of())), null).workId();
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업 실행이 생긴다");
        AgentExecution inside = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();

        WorkCreated refused = create(dad, inside, "inside-2", List.of(step("b", "[I2]", List.of())), null);

        assertThat(refused.refusal()).isEqualTo(Refusal.NOT_ALLOWED);
        assertThat(refused.detail()).contains("agent_delegate");
        assertThat(works.kindOf(inside)).isEqualTo(WorkOrigin.INSIDE_SUBTASK);
        assertThat(works.kindOf(origin)).isEqualTo(WorkOrigin.WORK);
    }


    @Test
    @DisplayName("끝난 하위 작업을 고쳐 달라고 하면 같은 줄이 새 지시로 다시 돌고 뒤 줄도 새 결과로 다시 하며 그 사이 일이 마무리되지 않는다")
    void redoesFinishedSubtaskInPlaceWithDependents() {
        AgentExecution origin = originTurn();
        WorkCreated created = create(dad, origin, "redo", List.of(
            step("coupang", "[R1]", List.of()),
            step("book", "[R2]", List.of("coupang")),
            step("other", held("[R3]"), List.of())), null);
        Long workId = created.workId();
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED && row(workId, 1).status() == SubtaskStatus.SUCCEEDED,
            "앞 두 줄이 끝난다");
        Long coupangId = row(workId, 0).id();

        WorkCreated redone = create(dad, origin, "redo-2",
            List.of(new WorkStep("coupang-new", "[R1b] 이름", WORKER, held("[R1b]") + " 를 한다", List.of(), List.of(), coupangId)), workId);

        assertThat(redone.accepted()).as("결과: %s", redone).isTrue();
        assertThat(redone.workId()).isEqualTo(workId);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).as("줄을 더하지 않고 같은 자리에서 다시 한다").hasSize(3);
        eventually(() -> submitted("[R1b]"), "고친 지시가 맡은 에이전트에게 간다");
        assertThat(store.name(row(workId, 0))).isEqualTo("[R1b] 이름");
        assertThat(row(workId, 1).status()).as("뒤 줄은 다시 앞 작업을 기다린다").isEqualTo(SubtaskStatus.WAITING);
        assertThat(row(workId, 0).workFinishedAt()).isNull();

        release("[R1b]");
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "뒤 줄이 새 결과로 다시 끝난다");
        String bookInput = stub().received().stream()
            .filter(command -> instructionOf(command.input()).contains("[R2]"))
            .reduce((first, second) -> second).orElseThrow().input();
        assertThat(bookInput).contains("[R1b] 결과").doesNotContain("[R1] 결과");
        assertThat(row(workId, 0).workFinishedAt()).isNull();
        release("[R3]");
        eventually(() -> row(workId, 0).workFinishedAt() != null, "일이 마무리된다");
    }


    @Test
    @DisplayName("열린 일에 더하면 뒤 순번으로 붙고 마무리한 일에 더하기는 새 일로 맡기라고 거절한다")
    void appendsToOpenWorkAndRefusesFinishedWork() {
        AgentExecution origin = originTurn();
        Long workId = create(dad, origin, "append", List.of(step("a", held("[P1]"), List.of())), null).workId();

        WorkCreated appended = create(dad, origin, "append-2", List.of(step("b", held("[P2]"), List.of())), workId);

        assertThat(appended.workId()).isEqualTo(workId);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::seq).containsExactly(0, 1);
        release("[P1]");
        release("[P2]");
        eventually(() -> row(workId, 0).workFinishedAt() != null, "일이 마무리된다");
        WorkCreated late = create(dad, origin, "append-3", List.of(step("c", "[P3]", List.of())), workId);
        assertThat(late.refusal()).isEqualTo(Refusal.WORK_FINISHED);
        assertThat(late.detail()).contains("새 일");
    }


    @Test
    @DisplayName("Hermes 가 다른 session 을 돌려주면 하위 작업의 보낼 session 만 바뀌고 상관 session 은 그대로다")
    void replacesRuntimeSessionAfterCompression() {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> command.input().contains("[S1]")
            ? result("compressed-session", "completed", "[S1] 결과")
            : result(command.sessionId(), "completed", "결과 답"));
        Long workId = create(dad, origin, "session", List.of(step("a", "[S1]", List.of())), null).workId();
        String before = row(workId, 0).correlationSessionId();

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "하위 작업이 끝난다");

        assertThat(row(workId, 0).runtimeSessionId()).isEqualTo("compressed-session");
        assertThat(row(workId, 0).correlationSessionId()).isEqualTo(before);
    }


    @Test
    @DisplayName("agent_delegate 하나는 지시의 첫 줄을 이름으로 쓴 하위 작업 하나인 일이다")
    void singleDelegationIsWorkOfOneSubtask() {
        AgentExecution origin = originTurn();

        WorkCreated created = works.createSingle(dad, origin, "single-" + UUID.randomUUID(), WORKER, held("[One]") + " 을 한다\n자세히는 이렇다", null, null, Map.of());

        assertThat(created.subtaskIds()).hasSize(1);
        assertThat(store.name(row(created.workId(), 0))).isEqualTo("[One] 을 한다");
    }


    @Test
    @DisplayName("선택 브리프의 합성 안내는 실제 하위 작업에게 전달되고 task 이름과 소유, 비동기 선택은 그대로다")
    void optionalBriefReachesWorkerWithoutWaiting() {
        AgentExecution origin = originTurn();
        String mark = held("[BRIEF]");
        String task = mark + " 조회를 한다";
        DelegationBrief brief = new DelegationBrief("합성 목표 확인", "외부 변경 금지", "앱 전용이면 종료", "합성 결과 요약");
        JsonMapper json = JsonMapper.builder().build();
        var caller = new McpCaller(dad, origin, new McpCallContext(origin.hermesSessionId(), origin.hermesSessionId(), "brief-" + UUID.randomUUID()));
        try {
            var result = delegateTool.call(caller, new AgentDelegateArguments(WORKER, task, null, json.readTree("false"), null, null, brief));
            assertThat(result.error()).isFalse();
            Long workId = json.readTree(result.text()).path("work_id").asLong();
            assertThat(workId).isPositive();
            assertThat(store.name(row(workId, 0))).isEqualTo(task);
            assertThat(row(workId, 0).userId()).isEqualTo(dad.id());
            assertThat(row(workId, 0).originExecutionId()).isEqualTo(origin.id());
            assertThat(row(workId, 0).delegationGuidanceText()).doesNotContain("합성 목표 확인");
            eventually(() -> stub().received().stream().anyMatch(command -> instructionOf(command.input()).contains(mark)), "합성 하위 작업이 시작한다");
            String input = stub().received().stream().filter(command -> instructionOf(command.input()).contains(mark)).findFirst().orElseThrow().input();
            assertThat(input).contains("합성 목표 확인", "외부 변경 금지", "앱 전용이면 종료", "합성 결과 요약", task);
            assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.RUNNING);
            String replacement = held("[BRIEF-NEW]");
            try {
                assertThat(create(dad, origin, "brief-redo", List.of(redo("edit", replacement, row(workId, 0).id(), List.of())), workId).accepted()).isTrue();
                assertThat(row(workId, 0).delegationGuidanceText()).isNull();
                release(mark);
                eventually(() -> submitted(replacement), "새 지시로 시작한다");
                String newInput = stub().received().stream().filter(command -> instructionOf(command.input()).contains(replacement)).findFirst().orElseThrow().input();
                assertThat(newInput).doesNotContain("합성 목표 확인", "외부 변경 금지", "앱 전용이면 종료", "합성 결과 요약");
            } finally {
                release(replacement);
            }
            eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "새 지시가 끝난다");
        } finally {
            release(mark);
        }
    }


    @Test
    @DisplayName("같은 고침 요청이 다시 오면 다시 줄 세우지 않고 처음과 같은 번호 목록을 돌려준다")
    void replaysRedoOnlyAndMixedRequest() {
        AgentExecution origin = originTurn();
        Long workId = create(dad, origin, "replay", List.of(step("a", held("[Q1]"), List.of()), step("b", held("[Q2]"), List.of())), null)
            .workId();
        Long first = row(workId, 0).id();
        List<WorkStep> redoOnly = List.of(redo("a2", "[Q1b]", first, List.of()));

        WorkCreated once = create(dad, origin, "replay-redo", redoOnly, workId);
        var queuedAt = row(workId, 0).queuedAt();
        WorkCreated twice = create(dad, origin, "replay-redo", redoOnly, workId);
        List<WorkStep> mixed = List.of(step("c", held("[Q3]"), List.of()), redo("b2", "[Q2b]", row(workId, 1).id(), List.of()));
        WorkCreated mixedOnce = create(dad, origin, "replay-mixed", mixed, workId);
        WorkCreated mixedTwice = create(dad, origin, "replay-mixed", mixed, workId);

        assertThat(once.subtaskIds()).containsExactly(first);
        assertThat(twice.subtaskIds()).isEqualTo(once.subtaskIds());
        assertThat(row(workId, 0).queuedAt()).as("다시 줄 세우지 않는다").isEqualTo(queuedAt);
        assertThat(mixedOnce.subtaskIds()).hasSize(2).contains(row(workId, 1).id());
        assertThat(mixedTwice.subtaskIds()).isEqualTo(mixedOnce.subtaskIds());
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(3);
        scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, first);
        assertThat(create(dad, origin, "replay-redo", redoOnly, workId).subtaskIds())
            .as("고친 줄을 그 뒤 그만뒀어도 같은 요청은 검사를 다시 거치지 않고 처음과 같은 답이다")
            .isEqualTo(once.subtaskIds());
        List.of("[Q1]", "[Q2]", "[Q3]").forEach(this::release);
    }


    @Test
    @DisplayName("구매 단추를 막은 줄을 사용자가 고쳐 달라고 해 새 지시로 다시 하면, 앞 지시에서 막은 기록을 지운다")
    void forgetsBlockedPurchaseWhenRedone() {
        AgentExecution origin = originTurn();
        String old = held("[B1]");
        Long workId = create(dad, origin, "blocked", List.of(step("a", old, List.of())), null).workId();
        eventually(() -> row(workId, 0).currentExecutionId() != null, "줄이 돈다");
        Long subtask = row(workId, 0).id();
        blockPurchase(row(workId, 0).currentExecutionId());
        assertThat(blockedScreens.leftBy(subtask)).isTrue();

        assertThat(create(dad, origin, "blocked-2", List.of(redo("a2", "[B2]", subtask, List.of())), workId).accepted()).isTrue();

        assertThat(blockedScreens.leftBy(subtask)).isFalse();
        release(old);
    }


    @Test
    @DisplayName("돌던 줄을 고치면 옛 실행과 남은 승인을 정리하고, 옛 실행이 끝나기 전에는 새 시도를 시작하지 않는다")
    void redoesRunningSubtaskAfterOldRunStops() {
        AgentExecution origin = originTurn();
        String old = held("[K1]");
        Long workId = create(dad, origin, "running", List.of(step("a", old, List.of())), null).workId();
        eventually(() -> row(workId, 0).currentExecutionId() != null, "줄이 돈다");
        Long oldRun = row(workId, 0).currentExecutionId();
        UUID pending = insertAction(oldRun, origin.conversationId(), "PENDING", null, null, null);
        UUID waiting = insertAction(oldRun, origin.conversationId(), "WAITING", "LOGIN", Instant.now(), "DONE");
        jdbc.update("UPDATE connector_action SET waiting_since = ?, resume_step = 'product' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(waiting));

        WorkCreated redone = create(dad, origin, "running-2", List.of(redo("a2", held("[K2]"), row(workId, 0).id(), List.of())), workId);
        scheduler.schedule(dad.id());

        assertThat(redone.accepted()).as("결과: %s", redone).isTrue();
        assertThat(submitted("[K2]")).as("옛 실행이 도는 동안 새 시도를 시작하지 않는다").isFalse();
        assertThat(action(pending)).containsEntry("STATUS", "REJECTED").containsEntry("ERROR_CODE", "task_stopped");
        assertThat(action(waiting).get("STATUS")).isEqualTo("FAILED");
        release(old);
        eventually(() -> executions.findById(oldRun).orElseThrow().status() == ExecutionStatus.CANCELLED, "옛 실행이 멈춘다");
        eventually(() -> submitted("[K2]"), "옛 실행이 멈춘 뒤 새 지시로 시작한다");
        release("[K2]");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "고친 줄이 끝난다");
        assertThat(row(workId, 0).resultExecutionId()).isNotEqualTo(oldRun);
    }


    @Test
    @DisplayName("승인한 실행이 도는 줄은 고치지 않고 아무것도 바꾸지 않는다")
    void refusesRedoWhileApprovedRunIsExecuting() {
        AgentExecution origin = originTurn();
        Long workId = create(dad, origin, "approved", List.of(step("a", held("[E1]"), List.of())), null).workId();
        eventually(() -> row(workId, 0).currentExecutionId() != null, "줄이 돈다");
        insertAction(row(workId, 0).currentExecutionId(), origin.conversationId(), "EXECUTING", null, null, null);

        WorkCreated refused = create(dad, origin, "approved-2", List.of(redo("a2", "[E2]", row(workId, 0).id(), List.of())), workId);

        assertThat(refused.refusal()).isEqualTo(Refusal.APPROVED_RUNNING);
        assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.RUNNING);
        assertThat(store.name(row(workId, 0))).isEqualTo("[E1] 이름");
        jdbc.update("UPDATE connector_action SET status = 'SUCCEEDED', executed_at = ?", Timestamp.from(Instant.now()));
    }


    @Test
    @DisplayName("사람 손을 기다리던 줄을 고치면 넘기기를 닫고 이어 가기 글이 아니라 새 지시로 처음처럼 시작한다")
    void redoesPausedSubtaskAsFreshStart() {
        AgentExecution origin = originTurn();
        String first = held("[M1]");
        Long workId = create(dad, origin, "paused", List.of(step("a", first, List.of()), step("b", held("[M9]"), List.of())), null)
            .workId();
        eventually(() -> row(workId, 0).currentExecutionId() != null, "줄이 돈다");
        UUID handoff = insertAction(row(workId, 0).currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(first);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다리며 멈춘다");

        create(dad, origin, "paused-2", List.of(redo("a2", "[M2]", row(workId, 0).id(), List.of())), workId);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "고친 줄이 새로 돌아 끝난다");
        String input = stub().received().stream()
            .filter(command -> command.sessionId().equals(row(workId, 0).runtimeSessionId()))
            .reduce((one, other) -> other).orElseThrow().input();
        assertThat(input).contains("[M2] 를 한다").doesNotContain("이어서 한다");
        assertThat(action(handoff)).containsEntry("HANDOFF_OUTCOME", "STOPPED");
        release("[M9]");
    }


    @Test
    @DisplayName("다른 사용자의 하위 작업 번호를 고치려 하면 없는 번호와 같은 답이다")
    void refusesOthersSubtaskAsNotFound() {
        AgentExecution origin = originTurn();
        Long mine = create(dad, origin, "mine", List.of(step("a", held("[U1]"), List.of())), null).workId();
        Long others = create(dad, origin, "others", List.of(step("a", held("[U2]"), List.of())), null).workId();
        jdbc.update("UPDATE delegated_subtask SET user_id = user_id + 1000000 WHERE work_id = ?", others);

        WorkCreated refused = create(dad, origin, "others-2", List.of(redo("x", "[U3]", row(others, 0).id(), List.of())), mine);

        assertThat(refused.refusal()).isEqualTo(Refusal.NOT_FOUND);
        jdbc.update("UPDATE delegated_subtask SET user_id = user_id - 1000000 WHERE work_id = ?", others);
        release("[U1]");
        release("[U2]");
    }


    @Test
    @DisplayName("맡긴 답이 없는 일의 하위 작업은 부모 없이 돌고 첫 실행이 질문에 연결된다")
    void runsUnparentedSubtaskAndLinksQuestion() {
        AgentExecution origin = originTurn();
        Long question = messages.findByConversationIdOrderByIdAsc(origin.conversationId()).getFirst().id();

        Long workId = scheduler.create(dad.id(), origin.conversationId(), null, question, "skill:" + question, List.of(step("[Sk1]")));

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "하위 작업이 끝난다");
        AgentExecution run = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
        assertThat(run.parentExecutionId()).isNull();
        assertThat(questions.messageIdOf(run.id())).contains(question);
    }


    @Test
    @DisplayName("두 고침이 서로를 기다리게 바꾸면 뒤 고침은 최신 줄로 순환을 보고 거절해 일이 멈춰 남지 않는다")
    void refusesRedoThatMakesCycleWithEarlierRedo() {
        AgentExecution origin = originTurn();
        Long workId = create(dad, origin, "cycle", List.of(step("a", held("[C1]"), List.of()), step("b", held("[C2]"), List.of())), null)
            .workId();
        Long a = row(workId, 0).id();
        Long b = row(workId, 1).id();

        WorkCreated first = create(dad, origin, "cycle-1",
            List.of(new WorkStep("a2", "[C1b] 이름", WORKER, "[C1b] 를 한다", List.of(), List.of(b), a)), workId);
        WorkCreated second = create(dad, origin, "cycle-2",
            List.of(new WorkStep("b2", "[C2b] 이름", WORKER, "[C2b] 를 한다", List.of(), List.of(a), b)), workId);

        assertThat(first.accepted()).as("결과: %s", first).isTrue();
        assertThat(second.refusal()).isEqualTo(Refusal.INVALID_STEPS);
        assertThat(second.detail()).contains("순환");
        assertThat(row(workId, 1).dependsOn()).isEmpty();
        assertThat(store.name(row(workId, 1))).isEqualTo("[C2] 이름");
        release("[C1]");
        release("[C2]");
    }


    @Test
    @DisplayName("열린 일에 더할 때의 상한은 저장하는 잠금 안의 최신 줄 수로 본다")
    void checksStepLimitAgainstLatestRowsWhenAppending() {
        AgentExecution origin = originTurn();
        List<WorkStep> seven = IntStream.range(0, 7).mapToObj(index -> step("k" + index, held("[L" + index + "]"), List.of())).toList();
        Long workId = create(dad, origin, "limit", seven, null).workId();

        WorkCreated eighth = create(dad, origin, "limit-1", List.of(step("e", held("[L7]"), List.of())), workId);
        WorkCreated ninth = create(dad, origin, "limit-2", List.of(step("f", "[L8]", List.of())), workId);

        assertThat(eighth.accepted()).as("결과: %s", eighth).isTrue();
        assertThat(ninth.refusal()).isEqualTo(Refusal.TOO_MANY_STEPS);
        assertThat(ninth.detail()).contains("더 크게 묶어");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(8);
        IntStream.range(0, 8).forEach(index -> release("[L" + index + "]"));
    }


    @Test
    @DisplayName("앞 고침이 뒤 고침 다음에 다시 와도 최신 지시를 옛 지시로 되돌리지 않는다")
    void replayOfEarlierRedoKeepsLaterInstruction() {
        AgentExecution origin = originTurn();
        Long workId = create(dad, origin, "older", List.of(step("a", held("[R0]"), List.of()), step("b", held("[RB]"), List.of())), null)
            .workId();
        Long a = row(workId, 0).id();
        List<WorkStep> k1 = List.of(redo("a1", "[RK1]", a, List.of()));

        WorkCreated first = create(dad, origin, "older-k1", k1, workId);
        create(dad, origin, "older-k2", List.of(redo("a2", "[RK2]", a, List.of())), workId);
        WorkCreated replay = create(dad, origin, "older-k1", k1, workId);

        assertThat(replay.subtaskIds()).isEqualTo(first.subtaskIds());
        assertThat(store.name(row(workId, 0))).isEqualTo("[RK2] 이름");
        release("[R0]");
        release("[RB]");
    }


    @Test
    @DisplayName("그만둔 줄을 앞 작업으로 가리키면 저장하는 잠금 안에서 보고 저장하지 않는다")
    void refusesAfterStoppedSubtaskInsideLock() {
        AgentExecution origin = originTurn();
        Long workId = create(dad, origin, "after-stopped", List.of(step("a", held("[AS1]"), List.of()), step("b", held("[AS2]"), List.of())), null)
            .workId();
        Long stopped = row(workId, 0).id();
        scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, stopped);

        WorkCreated refused = create(dad, origin, "after-stopped-2",
            List.of(new WorkStep("c", "[AS3] 이름", WORKER, "[AS3] 를 한다", List.of(), List.of(stopped), null)), workId);

        assertThat(refused.refusal()).isEqualTo(Refusal.INVALID_STEPS);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(2);
        release("[AS1]");
        release("[AS2]");
    }


    @Test
    @DisplayName("열린 일에는 구매를 더하지 않고 거절하며, 구매가 아닌 단계는 그대로 더한다")
    void refusesAddingPurchaseToOpenWork() {
        var origin = choiceOrigin();
        Long workId = create(dad, origin, "initial", List.of(step("find", held("[A1]"), List.of())), null).workId();

        assertRefused(origin, List.of(purchase("added", "[A2]", null)), workId, Refusal.PURCHASE_NOT_REPLACEABLE);

        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(1);
        assertThat(executions.findById(origin.id()).orElseThrow().purchaseRegistered()).isFalse();
        assertThat(create(dad, origin, "plain", List.of(step("compare", held("[A3]"), List.of())), workId).accepted()).isTrue();
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(2);
        release("[A1]");
        release("[A3]");
    }


    @Test
    @DisplayName("구매가 걸린 단계는 같은 자리에서 다시 하지 않고 거절하며 줄과 기다리던 승인을 그대로 둔다. 멈춘 뒤 새 일로 맡긴 구매는 받는다")
    void refusesRedoingPurchaseInPlace() {
        var origin = choiceOrigin();
        var buying = new WorkStep("buy", "[R1] 이름", WORKER, held("[R1]") + " 를 한다", List.of("find"), List.of(), null, PurchaseScope.BUY);
        Long workId = create(dad, origin, "initial", List.of(step("find", "[R0]", List.of()), buying, step("other", held("[R2]"), List.of())), null)
            .workId();
        int find = seqOf(workId, "[R0]");
        int buy = seqOf(workId, "[R1]");
        int other = seqOf(workId, "[R2]");
        eventually(() -> row(workId, buy).currentExecutionId() != null, "구매 줄이 돈다");
        UUID pending = insertAction(row(workId, buy).currentExecutionId(), origin.conversationId(), "PENDING", null, null, null);

        assertRefused(origin, List.of(purchase("again", "[R3]", row(workId, buy).id())), workId, Refusal.PURCHASE_NOT_REPLACEABLE);
        assertRefused(origin, List.of(redo("again", "[R3]", row(workId, buy).id(), List.of())), workId, Refusal.PURCHASE_NOT_REPLACEABLE);
        assertRefused(origin, List.of(redo("again", "[R3]", row(workId, find).id(), List.of())), workId, Refusal.PURCHASE_NOT_REPLACEABLE);

        assertThat(row(workId, find).status()).isEqualTo(SubtaskStatus.SUCCEEDED);
        assertThat(row(workId, buy)).extracting(DelegatedSubtask::status, DelegatedSubtask::purchaseScope)
            .containsExactly(SubtaskStatus.RUNNING, PurchaseScope.BUY);
        assertThat(action(pending)).as("거절한 고침은 승인을 닫지 않는다").containsEntry("STATUS", "PENDING");

        assertThat(create(dad, origin, "other-redo", List.of(redo("other", "[R4]", row(workId, other).id(), List.of())), workId).accepted())
            .as("구매가 걸리지 않은 단계는 같은 일에서 다시 한다").isTrue();
        assertThat(row(workId, buy).purchaseScope()).isEqualTo(PurchaseScope.BUY);

        assertThat(scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, row(workId, buy).id())).isEqualTo(SubtaskStopResult.STOPPED);
        Long bought = create(dad, choiceOrigin(), "new-purchase", List.of(purchase("buy", "[R5]", null)), null).workId();
        assertThat(bought).isNotEqualTo(workId);
        assertThat(row(bought, 0).purchaseScope()).isEqualTo(PurchaseScope.BUY);
        release("[R1]");
        release("[R2]");
    }


    @Test
    @DisplayName("승인한 구매가 도는 중이면 구매 거절보다 진행 중이라는 거절을 먼저 주고, 멈추기도 진행 중이라고 답한다")
    void answersApprovedRunningBeforePurchase() {
        var origin = choiceOrigin();
        Long workId = create(dad, origin, "initial", List.of(purchase("buy", held("[P1]"), null)), null).workId();
        eventually(() -> row(workId, 0).currentExecutionId() != null, "구매 줄이 돈다");
        insertAction(row(workId, 0).currentExecutionId(), origin.conversationId(), "EXECUTING", null, null, null);

        assertRefused(origin, List.of(purchase("again", "[P2]", row(workId, 0).id())), workId, Refusal.APPROVED_RUNNING);

        assertThat(scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, row(workId, 0).id())).isEqualTo(SubtaskStopResult.APPROVED_RUNNING);
        assertThat(row(workId, 0)).extracting(DelegatedSubtask::status, DelegatedSubtask::purchaseScope)
            .containsExactly(SubtaskStatus.RUNNING, PurchaseScope.BUY);
        jdbc.update("UPDATE connector_action SET status = 'SUCCEEDED', executed_at = ?", Timestamp.from(Instant.now()));
        release("[P1]");
    }


    private int seqOf(Long workId, String mark) {
        return subtasks.findByWorkIdOrderBySeqAsc(workId).stream().filter(row -> store.name(row).startsWith(mark)).findFirst().orElseThrow().seq();
    }


    private static WorkStep purchase(String key, String mark, Long replaces) {
        return new WorkStep(key, mark + " 이름", WORKER, mark + " 를 한다", List.of(), List.of(), replaces, PurchaseScope.BUY);
    }


    private AgentExecution choiceOrigin() {
        var origin = originTurn();
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE WHERE id = ?", origin.id());
        return executions.findById(origin.id()).orElseThrow();
    }


    private static WorkStep redo(String key, String mark, Long subtaskId, List<String> after) {
        return new WorkStep(key, mark + " 이름", WORKER, mark + " 를 한다", new ArrayList<>(after), List.of(), subtaskId);
    }


    private Map<String, Object> action(UUID publicId) {
        return jdbc.queryForMap("SELECT status, error_code, handoff_outcome FROM connector_action WHERE public_id = ?", bytes(publicId));
    }


    private WorkCreated assertRefused(AgentExecution origin, List<WorkStep> steps, Long workId, Refusal refusal) {
        WorkCreated result = create(dad, origin, "refused-" + UUID.randomUUID(), steps, workId);
        assertThat(result.refusal()).as("결과: %s", result).isEqualTo(refusal);
        assertThat(result.detail()).isNotBlank();
        return result;
    }


    private WorkCreated create(CurrentUser user, AgentExecution origin, String key, List<WorkStep> steps, Long workId) {
        return works.create(user, origin, key, steps, workId, null, Map.of());
    }


    private static WorkStep step(String key, String mark, List<String> after) {
        return new WorkStep(key, mark + " 이름", WORKER, mark + " 를 한다", new ArrayList<>(after), List.of(), null);
    }
}
