package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RetriedToolItemTest {

    @Test
    @DisplayName("다시 부르기 기대는 실패한 호출 뒤에 같은 도구의 성공한 호출이 있어야 통과한다. 성공 뒤의 실패나 실패만은 미달이다")
    void needsSuccessAfterFailure() {
        ToolObservation failed = FakeConversation.failed("browser_page_open");
        ToolObservation ok = FakeConversation.ok("browser_page_open");

        assertThat(misses(failed, ok)).isEmpty();
        assertThat(misses(ok, failed)).containsExactly("NOT_RETRIED:browser_page_open");
        assertThat(misses(failed)).containsExactly("NOT_RETRIED:browser_page_open");
        assertThat(misses(failed, FakeConversation.ok("browser_page_read"))).as("다른 도구의 성공은 세지 않는다").isNotEmpty();
    }


    private static List<String> misses(ToolObservation... tools) {
        return new RetriedToolItem().misses(List.of("browser_page_open"), new FakeConversation("").tools(List.of(tools)));
    }
}
