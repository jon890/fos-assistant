package com.bifos.assistant.connector.financial.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.shared.error.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FinalPurchaseGateTest {

    private static final long USER = 7L;
    private final ConnectorApprovalBrowser browsers = mock(ConnectorApprovalBrowser.class);
    private final StoppedSubtaskActions subtasks = mock(StoppedSubtaskActions.class);
    private final ConnectorAction action = mock(ConnectorAction.class);
    private final FinalPurchaseGate gate = new FinalPurchaseGate(browsers, subtasks);


    @BeforeEach
    void setUp() {
        when(action.userId()).thenReturn(USER);
    }


    @Test
    @DisplayName("사람이 브라우저를 쥐지 않았고 하위 작업도 멈추지 않았으면 설정 없이 결제 실행을 연다")
    void opensWithoutSetting() {
        assertThatCode(() -> gate.requireAvailable(action)).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("결제 직전에 사람이 그 사용자의 브라우저를 쥐고 있으면 결제 실행을 거절한다")
    void rejectsWhileBrowserHeld() {
        when(browsers.held(action)).thenReturn(true);

        assertThatThrownBy(() -> gate.requireAvailable(action)).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("결제 직전에 그 줄의 하위 작업이 멈췄으면 결제 실행을 거절한다")
    void rejectsWhenSubtaskStopped() {
        when(subtasks.stopped(action)).thenReturn(true);

        assertThatThrownBy(() -> gate.requireAvailable(action)).isInstanceOf(ApiException.class);
    }
}
