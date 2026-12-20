package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 판단 자리의 호출 수 규칙을 본다(in-chat-login 설계 「PR8 판단 호출」 의 호출 수, 설계 DECISION36). */
@DisplayName("판단 자리")
class JudgeSlotTest {

    private static final Instant T0 = Instant.parse("2026-12-05T00:00:00Z");


    private static JudgeSlot.Result failed() {
        return new JudgeSlot.Result(null, null, T0);
    }


    @Test
    @DisplayName("처음 본 지 1초 안이면 기다리고, 그 뒤에 한 번만 시작한다")
    void startsOnceAfterSteady() {
        JudgeSlot slot = new JudgeSlot();

        assertThat(slot.begin("a", T0, true)).isEqualTo(JudgeSlot.Start.UNSTEADY);
        assertThat(slot.begin("a", T0.plusMillis(1000), true)).isEqualTo(JudgeSlot.Start.STARTED);
        assertThat(slot.begin("a", T0.plusMillis(1100), true)).isEqualTo(JudgeSlot.Start.RUNNING);
        slot.end("a", failed());
        assertThat(slot.begin("a", T0.plusMillis(1200), true)).isEqualTo(JudgeSlot.Start.DONE);
        assertThat(slot.result("a")).isPresent();
    }


    @Test
    @DisplayName("지문이 바뀌면 1초를 다시 세고, 바로 판단하는 길은 기다리지 않는다")
    void restartsSteadyOnChange() {
        JudgeSlot slot = new JudgeSlot();

        slot.begin("a", T0, true);
        assertThat(slot.begin("b", T0.plusMillis(900), true)).isEqualTo(JudgeSlot.Start.UNSTEADY);
        assertThat(slot.begin("b", T0.plusMillis(1500), true)).isEqualTo(JudgeSlot.Start.UNSTEADY);
        assertThat(slot.begin("c", T0.plusMillis(1500), false)).isEqualTo(JudgeSlot.Start.STARTED);
    }


    @Test
    @DisplayName("다른 지문을 여럿 판단한 뒤 첫 지문으로 돌아와도 다시 판단하지 않는다")
    void keepsEveryResult() {
        JudgeSlot slot = new JudgeSlot();
        for (int i = 0; i < 6; i++) {
            assertThat(slot.begin("f" + i, T0, false)).isEqualTo(JudgeSlot.Start.STARTED);
            slot.end("f" + i, failed());
        }

        assertThat(slot.begin("f0", T0, false)).isEqualTo(JudgeSlot.Start.DONE);
        assertThat(slot.result("f0")).isPresent();
    }


    @Test
    @DisplayName("실패한 지문은 다시 읽을 때마다 새로 판단하되 세 번 실패하면 그 실패로 끝내고, 성공한 지문은 다시 판단하지 않는다")
    void retriesFailureUpToLimit() {
        JudgeSlot slot = new JudgeSlot();
        for (int i = 0; i < JudgeSlot.MAX_FAILURES; i++) {
            slot.retry("a");
            assertThat(slot.begin("a", T0, false)).isEqualTo(JudgeSlot.Start.STARTED);
            slot.end("a", failed());
        }
        slot.retry("a");
        assertThat(slot.begin("a", T0, false)).as("세 번 실패한 화면").isEqualTo(JudgeSlot.Start.DONE);
        assertThat(slot.failedBefore("a")).isTrue();

        slot.begin("b", T0, false);
        slot.end("b", new JudgeSlot.Result(LoginJudgment.notLogin(), null, T0));
        slot.retry("b");
        assertThat(slot.begin("b", T0, false)).as("성공한 화면").isEqualTo(JudgeSlot.Start.DONE);
        assertThat(slot.failedBefore("b")).isFalse();
    }


    @Test
    @DisplayName("다시 판단하는 호출도 전체 상한 20번에 세고, 상한에 닿으면 실패를 지우지 않는다")
    void retriesCountTowardCalls() {
        JudgeSlot slot = new JudgeSlot();
        for (int call = 0; call < JudgeSlot.MAX_CALLS; call++) {
            String print = "p" + call / 2;
            slot.retry(print);
            assertThat(slot.begin(print, T0, false)).isEqualTo(JudgeSlot.Start.STARTED);
            slot.end(print, failed());
        }

        slot.retry("p0");

        assertThat(slot.limited()).isTrue();
        assertThat(slot.result("p0")).isPresent();
    }


    @Test
    @DisplayName("한 번에 하나만 돌고, 20번 뒤에는 시작하지 않는다")
    void limitsCalls() {
        JudgeSlot slot = new JudgeSlot();

        assertThat(slot.begin("x", T0, false)).isEqualTo(JudgeSlot.Start.STARTED);
        assertThat(slot.begin("y", T0, false)).isEqualTo(JudgeSlot.Start.RUNNING);
        slot.end("x", failed());
        for (int call = 1; call < JudgeSlot.MAX_CALLS; call++) {
            assertThat(slot.begin("p" + call, T0, false)).isEqualTo(JudgeSlot.Start.STARTED);
            slot.end("p" + call, failed());
        }
        assertThat(slot.begin("last", T0, false)).isEqualTo(JudgeSlot.Start.LIMIT);
        assertThat(slot.limited()).isTrue();
    }


    @Test
    @DisplayName("기다림은 결과가 생기면 바로 끝나고, 도는 판단이 없으면 기다리지 않는다")
    void awaitsResult() throws InterruptedException {
        JudgeSlot slot = new JudgeSlot();
        assertThat(slot.await("a", Duration.ofSeconds(5))).isEmpty();

        slot.begin("a", T0, false);
        Thread ender = Thread.ofVirtual().start(() -> slot.end("a", failed()));
        assertThat(slot.await("a", Duration.ofSeconds(5))).isPresent();
        ender.join();
    }


    @Test
    @DisplayName("넘어가는 중이라 다시 볼 판단은 상한에서 되돌리지만, 되돌리기도 상한만큼만 해 호출이 끝없이 늘지 않는다")
    void movingJudgmentsAreReturned() {
        JudgeSlot slot = new JudgeSlot();
        int calls = 0;
        while (slot.begin("moving", T0, false) == JudgeSlot.Start.STARTED) {
            calls++;
            slot.end("moving", new JudgeSlot.Result(null, null, T0));
            slot.again("moving");
        }

        assertThat(calls).isEqualTo(JudgeSlot.MAX_CALLS * 2);
        assertThat(slot.limited()).isTrue();
    }
}
