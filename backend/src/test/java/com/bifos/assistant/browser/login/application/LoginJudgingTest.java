package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 카드 상태를 판단으로 바꾸는 흐름 가운데 판단을 띄우지 못한 때를 본다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」). */
@DisplayName("카드 상태의 판단")
class LoginJudgingTest {

    private static final LoginScreenDigest SCREEN = new LoginScreenDigest("https://login.example.com/login", "로그인", 1, List.of(),
        List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")), List.of());


    @Test
    @DisplayName("판단을 뒤에서 띄우지 못하면 그 화면을 판단 실패로 끝내 진행 중으로 남기지 않고 큰 화면 단추 카드를 보인다")
    void launchFailureEndsTheSlot() {
        LoginElements elements = mock(LoginElements.class);
        when(elements.digest(7L, "T1")).thenReturn(Optional.of(SCREEN));
        BackgroundTasks refused = new BackgroundTasks() {
            @Override
            public Thread start(String name, Runnable task) {
                throw new IllegalStateException("refused");
            }


            @Override
            public Thread unstarted(String name, Runnable task) {
                throw new IllegalStateException("refused");
            }
        };
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> Optional.empty()), mock(LoginCards.class), refused,
            Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = new LoginEntry(7L, Instant.parse("2026-12-06T00:00:00Z"));
        entry.judgeOrigin = 11L;
        LoginCardState form = new LoginCardState("example.com", "example.com", LoginStep.CREDENTIALS, List.of("password"), null, "T1");

        LoginCardState card = judging.card(entry, "T1", form, true);

        assertThat(card.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(entry.judges.result(SCREEN.fingerprint())).isPresent();
    }


    @Test
    @DisplayName("한 진행 기록의 판단이 상한(20번)에 닿으면 새 화면은 판단하지 않고 큰 화면 단추의 UNKNOWN 카드다")
    void callLimitShowsUnknown() {
        LoginElements elements = mock(LoginElements.class);
        LoginCards cards = mock(LoginCards.class);
        // 선택지 붙이기는 이 검사의 대상이 아니라 받은 카드를 그대로 돌려준다
        when(cards.offer(anyLong(), anyString(), any(), anyString(), anyList(), anyBoolean())).thenAnswer(call -> call.getArgument(2));
        int[] calls = {0};
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            calls[0]++;
            return Optional.of("{\"login\": true, \"stage\": \"credentials\", \"password\": 1}");
        }), cards, JudgeDoubles.NOW, Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = new LoginEntry(7L, Instant.parse("2026-12-06T00:00:00Z"));
        entry.judgeOrigin = 11L;
        LoginCardState form = new LoginCardState("example.com", "example.com", LoginStep.CREDENTIALS, List.of("password"), null, "T1");

        for (int i = 0; i < JudgeSlot.MAX_CALLS; i++) {
            when(elements.digest(7L, "T1")).thenReturn(Optional.of(screen(i)));
            assertThat(judging.card(entry, "T1", form, true).step()).isEqualTo(LoginStep.CREDENTIALS);
        }
        when(elements.digest(7L, "T1")).thenReturn(Optional.of(screen(JudgeSlot.MAX_CALLS)));
        LoginCardState limited = judging.card(entry, "T1", form, true);

        assertThat(calls[0]).isEqualTo(JudgeSlot.MAX_CALLS);
        assertThat(limited.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(limited.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    private static LoginScreenDigest screen(int n) {
        return new LoginScreenDigest("https://login.example.com/step" + "abcdefghijklmnopqrstuvwxyz".charAt(n), "로그인", 1, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")), List.of());
    }
}
