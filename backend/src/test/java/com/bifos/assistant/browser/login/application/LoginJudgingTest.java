package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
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
}
