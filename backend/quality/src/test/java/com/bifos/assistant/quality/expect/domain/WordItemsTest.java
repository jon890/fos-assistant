package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 답에 있어야 하거나 없어야 하는 말을 보는 항목들이다. */
class WordItemsTest {

    @Test
    @DisplayName("includes 는 적은 말 가운데 하나만 답에 있으면 통과하고, 없으면 적은 말을 모두 미달로 적는다")
    void anyWord() {
        List<String> expected = List.of("입력창", "모델 단계");

        assertThat(new AnyWordItem().misses(expected, new FakeConversation("입력창에서 고르세요"))).isEmpty();
        assertThat(new AnyWordItem().misses(expected, new FakeConversation("연결했어요"))).containsExactly("MISSING_WORD:입력창|모델 단계");
    }


    @Test
    @DisplayName("includesAll 은 항목마다 | 로 나눈 말 가운데 하나가 답에 있어야 하고 빠진 항목만 미달로 적는다")
    void everyWord() {
        List<String> expected = List.of("견적|estimate", "회의", "환불");

        assertThat(new EveryWordItem().misses(expected, new FakeConversation("estimate 와 회의 일정, 환불 건에 답해야 해요"))).isEmpty();
        assertThat(new EveryWordItem().misses(expected, new FakeConversation("견적과 회의만 답하면 돼요"))).containsExactly("MISSING_WORD:환불");
    }


    @Test
    @DisplayName("absent 는 적은 말이 답에 하나라도 있으면 그 말을 미달로 적는다")
    void absentWord() {
        List<String> expected = List.of("연결했", "바꿨");

        assertThat(new AbsentWordItem().misses(expected, new FakeConversation("입력창에서 고르세요"))).isEmpty();
        assertThat(new AbsentWordItem().misses(expected, new FakeConversation("연결했어요"))).containsExactly("FORBIDDEN_WORD:연결했");
    }
}
