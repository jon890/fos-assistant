package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.MidTurnJudgment;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MidTurnIntentItemTest {

    private final MidTurnIntentItem item = new MidTurnIntentItem();


    @Test
    @DisplayName("기대한 의도를 실패 없이 고른 판단이 하나라도 있으면 통과하고, judged 는 의도와 상관없이 판단이 끝났는지만 본다")
    void needsSucceededJudgment() {
        MidTurnJudgment stop = new MidTurnJudgment("stop", null);
        MidTurnJudgment timeout = new MidTurnJudgment(null, "TIMEOUT");

        assertThat(misses("stop", timeout, stop)).isEmpty();
        assertThat(misses("judged", stop)).isEmpty();
        assertThat(misses("steer", stop, timeout)).containsExactly("MID_TURN_INTENT:steer/stop,failure=TIMEOUT");
        assertThat(misses("judged", timeout)).containsExactly("MID_TURN_INTENT:judged/failure=TIMEOUT");
        assertThat(misses("judged")).as("판단 기록이 없으면 판단이 불리지 않은 것이다").containsExactly("MID_TURN_INTENT:judged/-");
    }


    @Test
    @DisplayName("모르는 의도를 적거나 답 중에 보내는 차례가 없는 문항에 적으면 거절한다")
    void rejectsUnknownIntentAndMissingTurn() {
        String rejected = "expects an unknown mid-turn intent or has no whileRunning turn";
        var running = ExpectSamples.question("[{\"text\": \"먼저\"}, {\"text\": \"멈춰\", \"whileRunning\": true}]", EvalExpect.NONE);

        assertThat(item.problem("x")).isEqualTo(rejected);
        assertThat(item.misplaced("stop", ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.RATIO)).isEqualTo(rejected);
        assertThat(item.misplaced("stop", running, ExpectSamples.RATIO)).isNull();
    }


    private List<String> misses(String expected, MidTurnJudgment... judged) {
        return item.misses(expected, new FakeConversation("답").midTurnJudgments(List.of(judged)));
    }
}
