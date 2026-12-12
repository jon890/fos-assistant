package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 사람 없는 실행이 해 보지 않을 저장한 로그인 줄을 사용 기록으로 고르는 규칙을 본다(docs/features/proactive/briefing-personalization/design.md 의 「로그인
 * 줄과 이어 하기」 1번).
 */
class SavedLoginHistoryNeedsHumanTest {

    private static final Instant NOW = Instant.parse("2026-11-02T22:00:00Z");


    @Test
    @DisplayName("가장 최근 다시 로그인이 사람이 할 단계에서 멈췄으면 해 보지 않을 줄이다")
    void lastAttemptNeededHuman() {
        SavedLoginHistory history = SavedLoginHistory.empty()
            .add(SavedLoginEvent.USED, null, NOW.minusSeconds(7200))
            .add(SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN, NOW.minusSeconds(3600));

        assertThat(history.lastNeededHuman()).isTrue();
    }


    @Test
    @DisplayName("그 뒤에 로그인에 성공했거나 값을 새로 저장했으면 다시 해 본다")
    void laterSuccessOrNewValuesReset() {
        SavedLoginHistory failed = SavedLoginHistory.empty().add(SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN, NOW.minusSeconds(3600));

        assertThat(failed.add(SavedLoginEvent.USED, null, NOW).lastNeededHuman()).isFalse();
        assertThat(failed.add(SavedLoginEvent.REPLACED, null, NOW).lastNeededHuman()).isFalse();
    }


    @Test
    @DisplayName("시도하지 않고 남긴 사건(상한, 막음)은 보지 않아 그 앞의 사람 단계 멈춤이 그대로 남는다")
    void untriedEventsDoNotHideTheStop() {
        SavedLoginHistory history = SavedLoginHistory.empty()
            .add(SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN, NOW.minusSeconds(3600))
            .add(SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED, NOW.minusSeconds(60))
            .add(SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE, NOW);

        assertThat(history.lastNeededHuman()).isTrue();
        assertThat(SavedLoginHistory.empty().lastNeededHuman()).isFalse();
    }
}
