package com.bifos.assistant.browser.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결제 제출에서 비서의 조작 없이 이어진 화면을 가리는 기록을 본다. */
class LedActsTest {

    private static final LedActs.Origin SAME_TAB = new LedActs.Origin(0, "T1", "T1", Set.of("T1", "OLD"));


    @Test
    @DisplayName("결제를 보낸 누르기는 비서의 조작에서 빠지고, 같은 주문서에서 그 뒤에 또 누른 것은 남는다")
    void submittingPressIsNotCounted() {
        LedActs sent = LedActs.NONE.watch().with("T1", "주문서", Set.of("T1")).without("T1", "주문서");
        assertThat(sent.led(SAME_TAB, "T1", "결제 창", Map.of())).isFalse();
        assertThat(sent.with("T1", "주문서", Set.of("T1")).led(SAME_TAB, "T1", "주문 내역", Map.of())).isTrue();
        assertThat(sent.with("T1", "주문서", Set.of("T1")).led(SAME_TAB, "T1", "주문서", Map.of())).as("문서가 그대로다").isFalse();
    }


    @Test
    @DisplayName("제출하기 전에 한 조작은 세지 않고, 상한을 넘어 지운 조작이 제출 뒤의 것이면 비서가 옮긴 화면으로 본다")
    void countsOnlyActsAfterSubmission() {
        LedActs acts = LedActs.NONE.watch().with("T1", "상품", Set.of("T1"));
        assertThat(acts.led(new LedActs.Origin(acts.last(), "T1", "T1", Set.of("T1")), "T1", "결제 창", Map.of())).isFalse();
        for (int i = 0; i < 256; i++) {
            acts = acts.with("OTHER", null, Set.of("T1", "OTHER"));
        }
        assertThat(acts.led(new LedActs.Origin(1, "T1", "T1", Set.of("T1")), "T1", "결제 창", Map.of())).as("제출 전의 것만 지웠다").isFalse();
        assertThat(acts.with("OTHER", null, Set.of("T1")).led(new LedActs.Origin(1, "T1", "T1", Set.of("T1")), "T1", "결제 창", Map.of())).isTrue();
    }


    @Test
    @DisplayName("새 탭은 제출이 만든 탭에서 이어 열렸고 비서가 누르기 전부터 있던 것만 제출에서 이어진 것으로 본다")
    void followsOpenersToSubmission() {
        Map<String, String> openers = Map.of("NEXT", "PAY", "PAY", "T1", "AD", "OLD");
        LedActs none = LedActs.NONE.watch();
        assertThat(none.led(SAME_TAB, "NEXT", "", openers)).isFalse();
        assertThat(none.led(SAME_TAB, "UNKNOWN", "", openers)).as("비서가 아무것도 하지 않았다").isFalse();
        assertThat(none.led(SAME_TAB, "OLD", "", openers)).as("제출 전부터 있던 탭").isTrue();
        assertThat(none.led(SAME_TAB, "AD", "", openers)).as("제출과 무관한 탭이 연 탭").isTrue();
        assertThat(none.led(new LedActs.Origin(0, "T1", "T1", null), "NEXT", "", openers)).as("제출 전의 탭을 모른다").isTrue();

        LedActs pressed = none.with("T1", "주문서", Set.of("T1", "PAY"));
        assertThat(pressed.led(SAME_TAB, "NEXT", "", openers)).as("비서가 누른 탭이 연 것이 아니다").isFalse();
        assertThat(none.with("T1", "주문서", Set.of("T1")).led(SAME_TAB, "NEXT", "", openers)).as("비서가 누른 뒤에 열린 창에서 이어졌다").isTrue();
        assertThat(none.with("PAY", "결제 창", null).led(SAME_TAB, "NEXT", "", openers)).as("누르기 전의 탭을 모른다").isTrue();
        assertThat(pressed.led(SAME_TAB, "UNKNOWN", "", openers)).as("비서가 누른 뒤에 생겼을 수 있다").isTrue();
    }
}
