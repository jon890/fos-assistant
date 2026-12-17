package com.bifos.assistant.connector.handoff.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;

/** 기동 뒤 점검이 열린 로그인 넘기기가 있는 사용자의 브라우저만 보고, 기동 전에 적힌 넘기기의 빠진 알림을 내는지 본다(in-chat-login 설계 「실패와 일관성」). */
class LeftLoginTabSweepTest {

    @Test
    @DisplayName("열린 로그인 넘기기가 있는 사용자마다 남은 로그인 탭을 닫는다")
    void sweepsUsersWithOpenLoginHandoffs() {
        ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(handoffs.findUsersWithOpen(HandoffNeed.LOGIN)).thenReturn(List.of(7L, 8L));
        when(handoffs.findOpenTabs(7L, List.of(HandoffNeed.PAYMENT, HandoffNeed.PAYMENT_AUTH))).thenReturn(Set.of("PAYMENT"));

        new LeftLoginTabSweep(handoffs, driver, mock(TaskScheduler.class), mock(ConnectorHandoffs.class)).sweep();

        verify(driver).closeLeftLoginTabs(7L, Set.of("PAYMENT"));
        verify(driver).closeLeftLoginTabs(8L, Set.of());
    }


    @Test
    @DisplayName("기동 전에 적혀 열린 로그인 넘기기마다 빠진 알림을 내고, 하나가 실패해도 다음 넘기기를 본다")
    void announcesMissedLoginHandoffs() {
        ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
        ConnectorHandoffs announcer = mock(ConnectorHandoffs.class);
        Instant started = Instant.parse("2026-12-02T00:00:00Z");
        ConnectorAction broken = mock(ConnectorAction.class);
        ConnectorAction missed = mock(ConnectorAction.class);
        when(handoffs.findOpenBefore(HandoffNeed.LOGIN, started)).thenReturn(List.of(broken, missed));
        when(announcer.announceMissed(broken)).thenThrow(new IllegalStateException("db"));

        new LeftLoginTabSweep(handoffs, mock(BrowserLoginDriver.class), mock(TaskScheduler.class), announcer).announceMissed(started);

        verify(announcer).announceMissed(broken);
        verify(announcer).announceMissed(missed);
    }


    @Test
    @DisplayName("넘기기를 읽지 못하면 알림 없이 끝나고 던지지 않는다")
    void readFailureDoesNotThrow() {
        ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
        ConnectorHandoffs announcer = mock(ConnectorHandoffs.class);
        when(handoffs.findOpenBefore(any(), any())).thenThrow(new IllegalStateException("db"));

        new LeftLoginTabSweep(handoffs, mock(BrowserLoginDriver.class), mock(TaskScheduler.class), announcer).announceMissed(Instant.now());

        verify(announcer, never()).announceMissed(any());
    }
}
