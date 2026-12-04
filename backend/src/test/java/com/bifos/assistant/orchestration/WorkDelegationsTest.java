package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.orchestration.application.WorkDelegations;
import com.bifos.assistant.orchestration.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.application.dto.WorkStep;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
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


    @Test
    @DisplayName("셋을 key 와 after 로 맡기면 앞 하위 작업이 먼저 저장되고 같은 요청이 다시 오면 같은 일이다")
    void savesStepsInDependencyOrderAndReplaysSameRequest() {
        AgentExecution origin = originTurn();
        List<WorkStep> steps = List.of(
            step("book", held("[D3]"), List.of("olive", "coupang")),
            step("olive", held("[D1]"), List.of()),
            step("coupang", held("[D2]"), List.of()));

        WorkCreated created = works.create(dad, origin, "steps-1", steps, null);
        WorkCreated again = works.create(dad, origin, "steps-1", steps, null);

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
        Long otherWork = works.create(dad, origin, "other", List.of(step("a", held("[O1]"), List.of())), null).workId();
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
        Long workId = works.create(dad, origin, "inside", List.of(step("a", held("[I1]"), List.of())), null).workId();
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업 실행이 생긴다");
        AgentExecution inside = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();

        WorkCreated refused = works.create(dad, inside, "inside-2", List.of(step("b", "[I2]", List.of())), null);

        assertThat(refused.refusal()).isEqualTo(Refusal.NOT_ALLOWED);
        assertThat(refused.detail()).contains("agent_delegate");
        assertThat(works.kindOf(inside)).isEqualTo(WorkOrigin.INSIDE_SUBTASK);
        assertThat(works.kindOf(origin)).isEqualTo(WorkOrigin.WORK);
    }


    @Test
    @DisplayName("끝난 하위 작업을 고쳐 달라고 하면 같은 줄이 새 지시로 다시 돌고 뒤 줄도 새 결과로 다시 하며 그 사이 일이 마무리되지 않는다")
    void redoesFinishedSubtaskInPlaceWithDependents() {
        AgentExecution origin = originTurn();
        WorkCreated created = works.create(dad, origin, "redo", List.of(
            step("coupang", "[R1]", List.of()),
            step("book", "[R2]", List.of("coupang")),
            step("other", held("[R3]"), List.of())), null);
        Long workId = created.workId();
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED && row(workId, 1).status() == SubtaskStatus.SUCCEEDED,
            "앞 두 줄이 끝난다");
        Long coupangId = row(workId, 0).id();

        WorkCreated redone = works.create(dad, origin, "redo-2",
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
        Long workId = works.create(dad, origin, "append", List.of(step("a", held("[P1]"), List.of())), null).workId();

        WorkCreated appended = works.create(dad, origin, "append-2", List.of(step("b", held("[P2]"), List.of())), workId);

        assertThat(appended.workId()).isEqualTo(workId);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::seq).containsExactly(0, 1);
        release("[P1]");
        release("[P2]");
        eventually(() -> row(workId, 0).workFinishedAt() != null, "일이 마무리된다");
        WorkCreated late = works.create(dad, origin, "append-3", List.of(step("c", "[P3]", List.of())), workId);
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
        Long workId = works.create(dad, origin, "session", List.of(step("a", "[S1]", List.of())), null).workId();
        String before = row(workId, 0).correlationSessionId();

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "하위 작업이 끝난다");

        assertThat(row(workId, 0).runtimeSessionId()).isEqualTo("compressed-session");
        assertThat(row(workId, 0).correlationSessionId()).isEqualTo(before);
    }


    @Test
    @DisplayName("agent_delegate 하나는 지시의 첫 줄을 이름으로 쓴 하위 작업 하나인 일이다")
    void singleDelegationIsWorkOfOneSubtask() {
        AgentExecution origin = originTurn();

        WorkCreated created = works.createSingle(dad, origin, "single-" + UUID.randomUUID(), WORKER, held("[One]") + " 을 한다\n자세히는 이렇다");

        assertThat(created.subtaskIds()).hasSize(1);
        assertThat(store.name(row(created.workId(), 0))).isEqualTo("[One] 을 한다");
    }


    private WorkCreated assertRefused(AgentExecution origin, List<WorkStep> steps, Long workId, Refusal refusal) {
        WorkCreated result = works.create(dad, origin, "refused-" + UUID.randomUUID(), steps, workId);
        assertThat(result.refusal()).as("결과: %s", result).isEqualTo(refusal);
        assertThat(result.detail()).isNotBlank();
        return result;
    }


    private static WorkStep step(String key, String mark, List<String> after) {
        return new WorkStep(key, mark + " 이름", WORKER, mark + " 를 한다", new ArrayList<>(after), List.of(), null);
    }
}
