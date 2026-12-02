package com.bifos.assistant.connector.handoff.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;

/** 기동 뒤 점검이 열린 로그인 넘기기가 있는 사용자의 브라우저만 보는지 본다(in-chat-login 설계 「실패와 일관성」). */
class LeftLoginTabSweepTest {

    @Test
    @DisplayName("열린 로그인 넘기기가 있는 사용자마다 남은 로그인 탭을 닫는다")
    void sweepsUsersWithOpenLoginHandoffs() {
        ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(handoffs.findUsersWithOpen(HandoffNeed.LOGIN)).thenReturn(List.of(7L, 8L));
        when(driver.closeLeftLoginTabs(7L)).thenReturn(1);

        new LeftLoginTabSweep(handoffs, driver, mock(TaskScheduler.class)).sweep();

        verify(driver).closeLeftLoginTabs(7L);
        verify(driver).closeLeftLoginTabs(8L);
    }
}
