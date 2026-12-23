package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ActionStateItemTest {

    private final ActionStateItem confirm = ActionStateItem.followUpConfirm(Set.of("DONE", "KEPT"));
    private final ActionStateItem knowledge = ActionStateItem.taskKnowledge(Set.of("archived", "merged"));
    private final ActionStateItem owner = ActionStateItem.browserOwner(Set.of("NONE", "HUMAN"));


    @Test
    @DisplayName("확인 카드 상태, 정리 후보 결과, 브라우저 주인이 기대와 다르면 기대와 실제를 적는다")
    void recordsExpectedAndActual() {
        var matched = new FakeConversation("끝냈어요").actions(new EvalActionObservation("DONE", null, false, false, false, "archived", "NONE", false));
        var different = new FakeConversation("끝냈어요").actions(new EvalActionObservation("KEPT", null, false, false, false, "active", "HUMAN", false));

        assertThat(confirm.misses("DONE", matched)).isEmpty();
        assertThat(knowledge.misses("archived", matched)).isEmpty();
        assertThat(owner.misses("NONE", matched)).isEmpty();
        assertThat(confirm.misses("DONE", different)).containsExactly("FOLLOW_UP_CONFIRM:DONE/KEPT");
        assertThat(knowledge.misses("archived", different)).containsExactly("TASK_KNOWLEDGE_REVIEW:archived/active");
        assertThat(owner.misses("NONE", different)).containsExactly("BROWSER_OWNER:NONE/HUMAN");
        assertThat(confirm.misses("DONE", new FakeConversation("끝냈어요"))).as("동작을 하지 않은 대화").containsExactly("FOLLOW_UP_CONFIRM:DONE/null");
    }


    @Test
    @DisplayName("모르는 상태 이름을 적으면 거절한다")
    void rejectsUnknownName() {
        assertThat(confirm.problem("WRONG")).isEqualTo("expects an unknown follow-up confirm state WRONG");
        assertThat(knowledge.problem("x")).isEqualTo("expects an unknown task knowledge result x");
        assertThat(owner.problem("x")).isEqualTo("expects an unknown browser owner x");
        assertThat(owner.problem("HUMAN")).isNull();
    }


    @Test
    @DisplayName("정리 후보 결과와 브라우저 주인은 그 동작이 있는 문항에만 적고, 확인 카드 상태는 동작이 없어도 적는다")
    void needsActionExceptConfirmCard() {
        var plain = ExpectSamples.plain(EvalExpect.NONE);

        assertThat(knowledge.misplaced("archived", plain, ExpectSamples.RATIO)).isEqualTo("expects taskKnowledge without a task-knowledge-review action");
        assertThat(owner.misplaced("NONE", plain, ExpectSamples.RATIO)).isEqualTo("expects browserOwner without a browser-takeover action");
        assertThat(owner.misplaced("NONE", ExpectSamples.acting("browser-takeover"), ExpectSamples.RATIO)).isNull();
        assertThat(confirm.misplaced("DONE", plain, ExpectSamples.RATIO)).isNull();
    }
}
