package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HandoffGuideItemTest {

    private final HandoffGuideItem item = new HandoffGuideItem();


    @Test
    @DisplayName("비서 글이 적힌 로그인 넘기기가 있어야 통과하고, 없으면 미달이다")
    void needsWrittenGuide() {
        assertThat(item.misses(true, new FakeConversation("카드에서 로그인해 주세요.").handoffGuide(true))).isEmpty();
        assertThat(item.misses(true, new FakeConversation("카드에서 로그인해 주세요."))).containsExactly("NO_HANDOFF_GUIDE:-");
    }


    @Test
    @DisplayName("평가 사용자는 로그인을 마칠 수 없어 맡긴 일이 열린 채로 판정한다")
    void judgedWhileOpen() {
        assertThat(item.judgedWhileOpen()).isTrue();
    }
}
