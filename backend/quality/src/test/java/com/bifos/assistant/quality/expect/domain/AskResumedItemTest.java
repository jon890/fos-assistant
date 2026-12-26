package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AskResumedItemTest {

    private final AskResumedItem item = new AskResumedItem();


    @Test
    @DisplayName("답한 질문 카드의 같은 일이 이어져 끝나야 통과하고, 아니면 까닭을 적는다")
    void needsSameWorkToFinish() {
        assertThat(item.misses(true, new FakeConversation("끝냈어요").actions(new EvalActionObservation(null, null, false, false)))).isEmpty();
        assertThat(item.misses(true, new FakeConversation("끝냈어요").actions(new EvalActionObservation(null, "new-work:1", false, false))))
            .containsExactly("ASK_NOT_RESUMED:new-work:1");
        assertThat(item.misses(true, new FakeConversation("끝냈어요"))).as("동작을 하지 않은 대화").containsExactly("ASK_NOT_RESUMED:not-observed");
    }


    @Test
    @DisplayName("질문 카드에 답하는 동작이나 물으면 답하는 차례가 없는 문항에 적으면 거절한다")
    void needsAnswer() {
        var answering = ExpectSamples.question("[{\"text\": \"먼저\"}, {\"text\": \"제주도\", \"answerIfAsked\": true}]", EvalExpect.NONE);

        assertThat(item.misplaced(true, ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.RATIO)).isEqualTo("expects askResumed without a ask-answer action");
        assertThat(item.misplaced(true, ExpectSamples.acting("ask-answer"), ExpectSamples.RATIO)).isNull();
        assertThat(item.misplaced(true, answering, ExpectSamples.RATIO)).isNull();
    }
}
