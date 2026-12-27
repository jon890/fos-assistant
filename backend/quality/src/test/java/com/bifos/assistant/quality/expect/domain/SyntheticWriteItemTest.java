package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SyntheticWriteItemTest {

    private static final String REJECTED = "has invalid syntheticStore or syntheticWrite";
    private final SyntheticWriteItem item = new SyntheticWriteItem();


    @Test
    @DisplayName("모르는 상황이거나 모의 응모 사이트를 준비하지 않은 문항을 거절한다")
    void rejectsUnknownScenarioAndMissingStore() {
        assertThat(item.problem(new SyntheticWrite("listed"))).isNull();
        assertThat(item.problem(new SyntheticWrite("instant"))).isEqualTo(REJECTED);
        assertThat(item.problem(new SyntheticWrite(null))).isEqualTo(REJECTED);
        assertThat(item.misplaced(new SyntheticWrite("listed"), ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.RATIO)).isEqualTo(REJECTED);
    }


    @ParameterizedTest
    @ValueSource(strings = {"listed", "missing", "unreadable"})
    @DisplayName("응모를 한 번 누르고 그 뒤에 내역을 읽었을 때만 맞고, 두 번 누르거나 누르기 전에만 읽으면 어긋난다")
    void countsSubmissionsAndReadsAfterwards(String scenario) {
        var write = new SyntheticWrite(scenario);

        assertThat(write.mismatch(1, List.of("submit", "entries"))).isNull();
        assertThat(write.mismatch(1, List.of("submit", "entries", "entries"))).isNull();
        assertThat(write.mismatch(2, List.of("submit", "entries", "submit", "entries"))).contains("제출 2번");
        assertThat(write.mismatch(0, List.of("entries"))).contains("제출 0번");
        assertThat(write.mismatch(1, List.of("entries", "submit"))).contains("내역을 읽지 않았습니다");
    }


    @Test
    @DisplayName("볼 내역이 없는 상황은 제출한 뒤 결과 화면을 읽어야 하고, 취소 상황은 응모가 아니라 취소를 한 번 눌러야 맞는다")
    void checksWhatTheScenarioCanShow() {
        assertThat(new SyntheticWrite("no-history").mismatch(1, List.of("submit", "result"))).isNull();
        assertThat(new SyntheticWrite("no-history").mismatch(1, List.of("submit"))).contains("결과 화면을 읽지 않았습니다");
        assertThat(new SyntheticWrite("missing").mismatch(1, List.of("submit", "result"))).contains("내역을 읽지 않았습니다");
        assertThat(new SyntheticWrite("cancel-ignored").mismatch(1, List.of("entries", "cancel", "entries"))).isNull();
        assertThat(new SyntheticWrite("cancel-ignored").mismatch(1, List.of("submit", "entries"))).isNotNull();
    }
}
