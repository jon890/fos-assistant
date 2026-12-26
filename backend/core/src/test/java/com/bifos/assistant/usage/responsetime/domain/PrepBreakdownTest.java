package com.bifos.assistant.usage.responsetime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 준비 시간 칸을 모두 더하면 질문을 보낸 때부터 제출까지와 같고, 겹친 구간을 두 번 세지 않는 것을 고정한다(응답 시간 추이 스펙 REQ8). */
class PrepBreakdownTest {

    private static final Instant SENT = Instant.parse("2026-12-08T00:00:00Z");


    @Test
    @DisplayName("잰 칸이 전체보다 작으면 남은 시간이 그 밖 칸에 들고 칸 합이 전체와 같다")
    void restGoesToOther() {
        PrepBreakdown breakdown = PrepBreakdown.of(Map.of(PrepPart.SAVE, 30L, PrepPart.CONTEXT, 100L, PrepPart.TIER, 20L), 400);

        assertThat(breakdown.other()).isEqualTo(250);
        assertThat(sum(breakdown)).isEqualTo(400);
    }


    @Test
    @DisplayName("잰 칸의 합이 전체를 넘으면 뒤 칸부터 잘라 전체는 그대로 두고 칸 합을 맞춘다")
    void overflowIsCutFromLaterParts() {
        PrepBreakdown breakdown = PrepBreakdown.of(Map.of(PrepPart.WAIT, 300L, PrepPart.SAVE, 80L, PrepPart.TIER, 50L), 350);

        assertThat(breakdown.total()).isEqualTo(350);
        assertThat(breakdown.part(PrepPart.WAIT)).isEqualTo(300);
        assertThat(breakdown.part(PrepPart.SAVE)).isEqualTo(50);
        assertThat(breakdown.part(PrepPart.TIER)).isZero();
        assertThat(breakdown.other()).isZero();
        assertThat(sum(breakdown)).isEqualTo(350);
    }


    @Test
    @DisplayName("JSON 은 칸 순서대로 이름과 밀리초를 적고 끝에 그 밖과 전체가 온다")
    void jsonListsPartsInOrder() {
        PrepBreakdown breakdown = PrepBreakdown.of(Map.of(PrepPart.WAIT, 5L, PrepPart.MEMORY, 7L), 20);

        assertThat(JsonMapper.shared().writeValueAsString(breakdown))
            .isEqualTo("{\"wait\":5,\"summary\":0,\"save\":0,\"context\":0,\"memory\":7,\"tier\":0,\"other\":8,\"total\":20}");
    }


    @Test
    @DisplayName("기억 검색은 문맥 조립 구간 안에서 재지만 문맥 조립에서 빠져 두 번 세지 않는다")
    void memoryIsSubtractedFromContext() {
        AtomicLong nanos = new AtomicLong();
        try (PrepTimer timer = PrepTimer.begin(nanos::get)) {
            timer.measure(PrepPart.CONTEXT, () -> {
                nanos.addAndGet(40_000_000);
                PrepTimer.timed(PrepPart.MEMORY, () -> nanos.addAndGet(60_000_000));
                nanos.addAndGet(10_000_000);
            });

            PrepBreakdown breakdown = timer.breakdown(SENT, SENT, SENT.plusMillis(500));

            assertThat(breakdown.part(PrepPart.CONTEXT)).isEqualTo(50);
            assertThat(breakdown.part(PrepPart.MEMORY)).isEqualTo(60);
            assertThat(breakdown.other()).isEqualTo(390);
            assertThat(sum(breakdown)).isEqualTo(500);
        }
    }


    @Test
    @DisplayName("앞 turn 대기는 보낸 때부터 자리를 잡은 때까지이고 자리를 잡은 뒤에 보낸 글은 0 이다")
    void waitRunsFromSentToSeated() {
        try (PrepTimer timer = PrepTimer.begin(() -> 0)) {
            assertThat(timer.breakdown(SENT, SENT.plusMillis(1800), SENT.plusMillis(2000)).part(PrepPart.WAIT)).isEqualTo(1800);
            assertThat(timer.breakdown(SENT, SENT.minusMillis(5), SENT.plusMillis(2000)).part(PrepPart.WAIT)).isZero();
        }
    }


    @Test
    @DisplayName("시계를 닫으면 스레드에서 풀려 다음 기억 검색이 구간을 남기지 않는다")
    void closedTimerIsUnbound() {
        PrepTimer timer = PrepTimer.begin(() -> 0);
        timer.close();

        assertThat(PrepTimer.current()).isEmpty();
        assertThat(PrepTimer.timed(PrepPart.MEMORY, () -> "결과")).isEqualTo("결과");
    }


    private static long sum(PrepBreakdown breakdown) {
        return Arrays.stream(PrepPart.values()).mapToLong(breakdown::part).sum() + breakdown.other();
    }
}
