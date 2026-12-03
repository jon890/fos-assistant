package com.bifos.assistant.connector.action.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 화면 조작 카드의 줄이 페이지 글로 위조되지 않고 실행 칸을 숨기는지 본다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). */
class BrowserTabRequesterTest {

    @Test
    @DisplayName("사람이 누를 단추 앞에서 멈춘 탭을 기존 넘기기 카드에 연결한다")
    void handsOffTheTab() {
        var user = new CurrentUser(1L, "dad@example.test", "아빠", 1L, UserRole.MEMBER);
        var approvals = mock(ControlPlaneApprovals.class);
        when(approvals.handOffBrowser(user, 3L, "T1")).thenReturn(true);

        assertThat(new BrowserTabRequester(approvals).handOff(user, 3L, "T1")).isTrue();
    }
}
