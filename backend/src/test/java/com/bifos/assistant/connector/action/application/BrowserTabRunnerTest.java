package com.bifos.assistant.connector.action.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.connector.action.application.dto.ControlPlaneActionOutcome;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 승인한 브라우저 동작의 실행 직전 판정과, 지난 탭 닫기 카드의 카드 값을 본다(docs/features/agent-browser/design.md). */
class BrowserTabRunnerTest {

    private static final CurrentUser USER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);

    private final BrowserAgentControl control = mock(BrowserAgentControl.class);


    @Test
    @DisplayName("스위치가 꺼졌으면 오류 코드 switched_off 의 실패 결과이고 켜져 있으면 막지 않는다")
    void refusesWhenSwitchedOff() {
        when(control.status(USER)).thenReturn(AgentControlStatus.ADMIN_OFF);
        assertThat(BrowserTabRunners.refused(control, USER)).hasValueSatisfying(outcome -> {
            assertThat(outcome.succeeded()).isFalse();
            assertThat(outcome.message()).isEqualTo(BrowserTabRunners.SWITCHED_OFF);
            assertThat(outcome.errorCode()).isEqualTo("switched_off");
        });

        when(control.status(USER)).thenReturn(AgentControlStatus.ALLOWED);
        assertThat(BrowserTabRunners.refused(control, USER)).isEmpty();
    }


    @Test
    @DisplayName("사람이 「직접 할게요」 로 쥐고 있으면 돌려준 뒤 다시 하라는 실패이고, 다른 오류는 그대로 던진다")
    void failsWhileHumanHolds() {
        ControlPlaneActionOutcome held = BrowserTabRunners.held(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));

        assertThat(held.succeeded()).isFalse();
        assertThat(held.message()).isEqualTo(BrowserTabRunners.HELD);
        assertThat(held.errorCode()).isEqualTo("human_held");
        assertThatThrownBy(() -> BrowserTabRunners.held(new ApiException(ErrorCode.BROWSER_CAPACITY, "full"))).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("배포 전에 뜬 탭 닫기 카드는 실행 칸을 빼고 그리고, 다른 동작의 인자는 그대로 둔다")
    void cardArgsHideTargets() {
        String args = "{\"tabs\":\"메일 · mail.example.com\",\"targets\":\"A1:h1\"}";

        assertThat(ControlPlaneActions.cardArgs(ControlPlaneActions.BROWSER_TAB_CLOSE, args))
            .contains("메일 · mail.example.com").doesNotContain("targets", "A1");
        assertThat(ControlPlaneActions.cardArgs(ControlPlaneActions.MEMORY_FORGET, args)).isEqualTo(args);
    }
}
