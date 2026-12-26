package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CardStatusItemTest {

    private final CardStatusItem item = new CardStatusItem();


    @Test
    @DisplayName("승인 카드 결과는 마지막으로 누른 줄의 상태가 기대와 같아야 통과이고, 누른 줄이 없으면 미달이다")
    void needsSameStatus() {
        assertThat(item.misses("SUCCEEDED", new FakeConversation("지웠어요").cardStatus("SUCCEEDED"))).isEmpty();
        assertThat(item.misses("SUCCEEDED", new FakeConversation("지웠어요").cardStatus("REJECTED"))).containsExactly("CARD_STATUS:SUCCEEDED");
        assertThat(item.misses("SUCCEEDED", new FakeConversation("지웠어요"))).isNotEmpty();
    }


    @Test
    @DisplayName("승인 줄에 없는 상태 이름을 적으면 거절한다")
    void rejectsUnknownStatus() {
        assertThat(item.problem("NOPE")).isEqualTo("expects an unknown card status NOPE");
        assertThat(item.problem("SUCCEEDED")).isNull();
    }
}
