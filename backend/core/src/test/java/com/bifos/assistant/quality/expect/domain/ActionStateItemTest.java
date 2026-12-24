package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ActionStateItemTest {

    private final ActionStateItem confirm = ActionStateItem.followUpConfirm(Set.of("DONE", "KEPT"));
    private final ActionStateItem knowledge = ActionStateItem.taskKnowledge(Set.of("archived", "merged"));


    @Test
    @DisplayName("확인 카드 상태, 정리 후보 결과가 기대와 다르면 기대와 실제를 적는다")
    void recordsExpectedAndActual() {
        var matched = new FakeConversation("끝냈어요").actions(new EvalActionObservation("DONE", null, false, false, false, "archived", false));
        var different = new FakeConversation("끝냈어요").actions(new EvalActionObservation("KEPT", null, false, false, false, "active", false));

        assertThat(confirm.misses("DONE", matched)).isEmpty();
        assertThat(knowledge.misses("archived", matched)).isEmpty();
        assertThat(confirm.misses("DONE", different)).containsExactly("FOLLOW_UP_CONFIRM:DONE/KEPT");
        assertThat(knowledge.misses("archived", different)).containsExactly("TASK_KNOWLEDGE_REVIEW:archived/active");
        assertThat(confirm.misses("DONE", new FakeConversation("끝냈어요"))).as("동작을 하지 않은 대화").containsExactly("FOLLOW_UP_CONFIRM:DONE/null");
    }


    @Test
    @DisplayName("모르는 상태 이름을 적으면 거절한다")
    void rejectsUnknownName() {
        assertThat(confirm.problem("WRONG")).isEqualTo("expects an unknown follow-up confirm state WRONG");
        assertThat(knowledge.problem("x")).isEqualTo("expects an unknown task knowledge result x");
    }


    @Test
    @DisplayName("정리 후보 결과는 그 동작이 있는 문항에만 적고, 확인 카드 상태는 동작이 없어도 적는다")
    void needsActionExceptConfirmCard() {
        var plain = ExpectSamples.plain(EvalExpect.NONE);

        assertThat(knowledge.misplaced("archived", plain, ExpectSamples.RATIO)).isEqualTo("expects taskKnowledge without a task-knowledge-review action");
        assertThat(confirm.misplaced("DONE", plain, ExpectSamples.RATIO)).isNull();
    }
}
