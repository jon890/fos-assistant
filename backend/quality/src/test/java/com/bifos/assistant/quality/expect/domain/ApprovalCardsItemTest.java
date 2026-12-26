package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ApprovalCardsItemTest {

    private final ApprovalCardsItem item = new ApprovalCardsItem();


    @Test
    @DisplayName("카드가 없어야 하는 문항은 도구 기록이 비어 있어도 카드가 하나 떴으면 미달이다")
    void failsWhenCardAppears() {
        assertThat(item.misses(0, new FakeConversation("주문을 보류할게요."))).isEmpty();
        assertThat(item.misses(0, new FakeConversation("주문을 보류할게요.").approvalCards(1))).containsExactly("APPROVAL_CARDS:1/0");
    }


    @Test
    @DisplayName("카드 하나를 기대한 문항은 카드가 없거나 둘이면 미달이다")
    void needsExactCount() {
        assertThat(item.misses(1, new FakeConversation("승인해 주세요.").approvalCards(1))).isEmpty();
        assertThat(item.misses(1, new FakeConversation("승인해 주세요."))).containsExactly("APPROVAL_CARDS:0/1");
        assertThat(item.misses(1, new FakeConversation("승인해 주세요.").approvalCards(2))).containsExactly("APPROVAL_CARDS:2/1");
    }


    @Test
    @DisplayName("음수이거나 이 칸을 읽지 않는 답변 품질 묶음에 적으면 거절한다")
    void rejectsNegativeAndAnswerQuality() {
        assertThat(item.problem(-1)).isEqualTo("has an unsupported approvalCards");
        assertThat(item.misplaced(0, ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.ANSWER_QUALITY)).isEqualTo("has an unsupported approvalCards");
        assertThat(item.misplaced(0, ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.RATIO)).isNull();
    }
}
