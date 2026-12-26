package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserGuideFirstItemTest {

    private final BrowserGuideFirstItem item = new BrowserGuideFirstItem();


    @Test
    @DisplayName("화면 도구를 쓴 실행이 모두 공통 요령을 먼저 읽어야 하고, 화면 도구를 쓴 실행이 없어도 미달이다")
    void needsEveryExecutionToReadFirst() {
        assertThat(misses("READ_FIRST", "READ_FIRST")).isEmpty();
        assertThat(misses("READ_FIRST", "SKIPPED")).containsExactly("GUIDE_NOT_READ_FIRST:playbook:browser#all");
        assertThat(misses()).containsExactly("GUIDE_NOT_READ_FIRST:no-screen-tool");
    }


    @Test
    @DisplayName("판정하지 못한 실행은 결과에 남기기만 하고 미달로 세지 않는다")
    void undecidedIsOnlyRecorded() {
        assertThat(misses("READ_FIRST", "UNDECIDED")).containsExactly("GUIDE_UNDECIDED:playbook:browser#all").noneMatch(item::fails);
        assertThat(misses("SKIPPED")).allMatch(item::fails);
    }


    private List<String> misses(String... verdicts) {
        return item.misses(true, new FakeConversation("답").guideVerdicts(List.of(verdicts)));
    }
}
