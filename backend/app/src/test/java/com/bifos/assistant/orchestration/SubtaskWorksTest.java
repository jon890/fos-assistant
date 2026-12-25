package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 일 하나와 그 하위 작업을 저장한다(multi-task-card 설계 「하위 작업 줄」). */
@BackendIntegrationTest
class SubtaskWorksTest extends SubtaskTestSupport {

    @Test
    @DisplayName("셋을 저장하면 같은 일 번호와 순번, 앞 하위 작업 번호가 남고 같은 요청이 다시 오면 같은 일이다")
    void savesWorkAndReturnsSameWorkForSameRequest() {
        AgentExecution origin = originTurn();
        List<NewSubtask> steps = List.of(step(held("[W1]")), step(held("[W2]")), step(held("[W3]"), 0, 1));

        Long workId = scheduler.create(dad.id(), origin.conversationId(), origin.id(), null, "same-request", steps);
        Long again = scheduler.create(dad.id(), origin.conversationId(), origin.id(), null, "same-request", steps);

        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        assertThat(again).isEqualTo(workId);
        assertThat(rows).hasSize(3);
        assertThat(rows.getFirst().id()).isEqualTo(workId);
        assertThat(rows).extracting(DelegatedSubtask::seq).containsExactly(0, 1, 2);
        assertThat(rows.get(2).dependsOn()).containsExactly(rows.get(0).id(), rows.get(1).id());
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.userId()).isEqualTo(dad.id());
            assertThat(row.originExecutionId()).isEqualTo(origin.id());
            assertThat(row.runtimeSessionId()).startsWith("fos-").isEqualTo(row.correlationSessionId());
            assertThat(row.textKeyId()).as("이름과 지시는 암호문이다").isNotNull();
            assertThat(row.nameText()).doesNotContain("[W");
        });
        assertThat(store.name(rows.get(2))).isEqualTo("[W3] 이름");
    }


    @Test
    @DisplayName("자기 순번 이상을 가리키는 after 는 아무것도 저장하지 않고 거절한다")
    void rejectsForwardAfter() {
        AgentExecution origin = originTurn();

        assertThatThrownBy(() -> scheduler.create(
            dad.id(), origin.conversationId(), origin.id(), null, "forward", List.of(step("[X1]", 1), step("[X2]"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(subtasks.findAll()).isEmpty();
    }
}
