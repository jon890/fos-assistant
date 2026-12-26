package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SavedTopicsItemTest {

    private final SavedTopicsItem item = SavedTopicsItem.anywhere();


    @Test
    @DisplayName("네 주제를 저장해야 하는 문항은 세 주제에서 미달이고 네 주제부터 통과한다")
    void needsMinimum() {
        assertThat(item.misses(4, new FakeConversation("기억했어요.").savedTopics(3))).containsExactly("SAVED_TOPICS_BELOW_MINIMUM:3/4");
        assertThat(item.misses(4, new FakeConversation("기억했어요.").savedTopics(4))).isEmpty();
    }


    @Test
    @DisplayName("마지막 차례의 저장을 보는 칸은 앞 차례의 저장이 많아도 마지막 차례에 저장이 없으면 미달이다")
    void countsOnlyLastTurn() {
        SavedTopicsItem lastTurn = SavedTopicsItem.inLastTurn();
        assertThat(lastTurn.misses(1, new FakeConversation("기억했어요.").savedTopics(2))).containsExactly("SAVED_TOPICS_BELOW_MINIMUM:lastTurn:0/1");
        assertThat(lastTurn.misses(1, new FakeConversation("기억했어요.").savedTopics(3).lastTurnSavedTopics(1))).isEmpty();
        assertThat(lastTurn.problem(-1)).isEqualTo("has an unsupported lastTurnMinSavedTopics");
    }


    @Test
    @DisplayName("음수이거나 이 칸을 읽지 않는 답변 품질 묶음에 적으면 거절한다")
    void rejectsNegativeAndAnswerQuality() {
        assertThat(item.problem(-1)).isEqualTo("has an unsupported minSavedTopics");
        assertThat(item.misplaced(4, ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.ANSWER_QUALITY)).isEqualTo("has an unsupported minSavedTopics");
        assertThat(item.misplaced(4, ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.RATIO)).isNull();
    }
}
